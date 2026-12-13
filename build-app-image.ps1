# Windows PowerShell 5.1 requires a UTF-8 BOM for the Japanese messages.
$ErrorActionPreference = 'Stop'

function Invoke-JdkTool {
    param([string]$Tool, [string[]]$Arguments)

    & $jdkTools[$Tool] @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$Tool failed (exit $LASTEXITCODE). / $Tool の実行に失敗しました（終了コード $LASTEXITCODE）。"
    }
}

$stage = $null
try {
    if ($env:OS -ne 'Windows_NT') {
        throw 'Run this script on Windows. / Windows で実行してください。'
    }

    $jdkTools = @{}
    foreach ($tool in 'java', 'javac', 'jar', 'jpackage') {
        $command = Get-Command "$tool.exe" -CommandType Application -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if (!$command) {
            throw "$tool.exe is missing. Add a full JDK 21 or later to PATH. / $tool.exe が見つかりません。JDK 21 以降の bin を PATH に追加してください。"
        }
        $jdkTools[$tool] = $command.Source
    }

    foreach ($tool in 'java', 'javac', 'jpackage') {
        $versionOutput = (Invoke-JdkTool $tool @('--version')) -join "`n"
        if ($versionOutput -notmatch '^(?:\S+\s+)?(\d+)(?:[.\s+\-]|$)' -or [int]$Matches[1] -lt 21) {
            throw "$tool must be from JDK 21 or later. Check PATH. / $tool は JDK 21 以降のものが必要です。PATH を確認してください。"
        }
    }

    [xml]$pom = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'pom.xml') -Raw -Encoding UTF8
    $project = $pom.project
    $appName = [string]$project.name
    $appVersion = [string]$project.version
    $jarPlugin = $project.build.plugins.plugin | Where-Object { $_.artifactId -eq 'maven-jar-plugin' }
    $mainClass = [string]$jarPlugin.configuration.archive.manifest.mainClass
    if ($appName -notmatch '^[A-Za-z][A-Za-z0-9-]*$' -or
        [string]::IsNullOrWhiteSpace($appVersion) -or [string]::IsNullOrWhiteSpace($mainClass)) {
        throw 'Check the application name, version and Main-Class in pom.xml. / pom.xml のアプリ名、バージョン、Main-Class を確認してください。'
    }

    $dependencies = @($project.dependencies.dependency | Where-Object { $_ -and $_.scope -ne 'test' })
    if ($dependencies.Count -gt 0) {
        $coordinates = ($dependencies | ForEach-Object { "$($_.groupId):$($_.artifactId)" }) -join ', '
        throw "Non-test dependencies cannot be bundled by this script ($coordinates). / このスクリプトではテスト以外の依存関係を同梱できません（$coordinates）。"
    }
    Write-Host 'No third-party runtime dependencies. / サードパーティの実行時依存関係はありません。'

    $sourceDir = Join-Path $PSScriptRoot 'src/main/java'
    $sources = @(Get-ChildItem -LiteralPath $sourceDir -Filter '*.java' -File -Recurse)
    if ($sources.Count -eq 0) {
        throw 'No Java sources found in src/main/java. / src/main/java に Java ソースがありません。'
    }

    $destination = Join-Path $PSScriptRoot 'dist-app'
    $existingDestination = Get-Item -LiteralPath $destination -Force -ErrorAction SilentlyContinue
    if ($existingDestination -and ($existingDestination.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'dist-app must be a local directory, not a link. / dist-app にはリンクではなくローカルディレクトリを使用してください。'
    }
    $stage = Join-Path $destination ('.build-' + [guid]::NewGuid())
    $classes = Join-Path $stage 'classes'
    $inputDir = Join-Path $stage 'input'
    $imageDir = Join-Path $stage 'image'
    New-Item -ItemType Directory -Path $classes, $inputDir -Force | Out-Null

    # A javac argument file avoids the Windows command-line length limit.
    $sourceList = Join-Path $stage 'sources.txt'
    $sourcePaths = [string[]]($sources | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' })
    [IO.File]::WriteAllLines($sourceList, $sourcePaths, [Text.UTF8Encoding]::new($false))
    Invoke-JdkTool javac @('--release', '21', '-encoding', 'UTF-8', '-d', $classes, "@$sourceList")

    $jarName = "$appName-$appVersion.jar"
    $jarArguments = @('--create', '--file', (Join-Path $inputDir $jarName), '--main-class', $mainClass, '-C', $classes, '.')
    $resources = Join-Path $PSScriptRoot 'src/main/resources'
    if (Test-Path -LiteralPath $resources -PathType Container) {
        $jarArguments += @('-C', $resources, '.')
    }
    Invoke-JdkTool jar $jarArguments
    Invoke-JdkTool jpackage @(
        '--type', 'app-image', '--name', $appName, '--app-version', $appVersion,
        '--icon', (Join-Path $PSScriptRoot 'config/hexcel.ico'),
        '--input', $inputDir, '--main-jar', $jarName, '--main-class', $mainClass,
        '--add-modules', 'java.desktop,jdk.charsets', '--dest', $imageDir
    )

    $builtApp = Join-Path $imageDir $appName
    if (!(Test-Path -LiteralPath (Join-Path $builtApp "$appName.exe") -PathType Leaf)) {
        throw "$appName.exe is missing from the app image. / app-image に $appName.exe がありません。"
    }

    $appDir = Join-Path $destination $appName
    $existingApp = Get-Item -LiteralPath $appDir -Force -ErrorAction SilentlyContinue
    if ($existingApp -and (!$existingApp.PSIsContainer -or
            ($existingApp.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
        throw "Move the existing item before building ($appDir). / 既存の項目を移動してからビルドしてください（$appDir）。"
    }

    # Directory.Move requires an exact destination and cannot merge images.
    $previous = $null
    if ($existingApp) {
        $previous = Join-Path $stage 'previous'
        [IO.Directory]::Move($appDir, $previous)
    }
    try {
        [IO.Directory]::Move($builtApp, $appDir)
    } catch {
        if ($previous) {
            try {
                [IO.Directory]::Move($previous, $appDir)
            } catch {
                $stage = $null
                throw "Could not restore the previous image. It is still at $previous. / 旧イメージを復元できませんでした。保存先は $previous です。"
            }
        }
        throw
    }
    Write-Host "Built / 作成しました  $(Join-Path $appDir "$appName.exe")"
} catch {
    [Console]::Error.WriteLine("Build failed / ビルドに失敗しました")
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
} finally {
    if ($stage -and (Test-Path -LiteralPath $stage)) {
        Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction Continue
    }
}
