# Build and install with Maven, then launch Hexcel.
$ErrorActionPreference = 'Stop'

function Show-Usage {
    @'
Usage: scripts/install-and-run.ps1 [options] [--] [file...]

Runs `mvn install` at the repository root and launches the packaged JAR.

Options:
  -o, --offline     Pass -o (offline mode) to Maven
  --skip-tests      Pass -DskipTests to Maven
  -h, --help        Show this help message
'@ | Write-Host
}

$mvnArgs = New-Object System.Collections.Generic.List[string]
$appArgs = New-Object System.Collections.Generic.List[string]
$parsingOpts = $true

foreach ($arg in $args) {
    if ($parsingOpts) {
        if ($arg -ceq '-h' -or $arg -ceq '--help' -or $arg -ceq '-Help') {
            Show-Usage
            exit 0
        } elseif ($arg -ceq '-o' -or $arg -ceq '--offline' -or $arg -ceq '-Offline') {
            $mvnArgs.Add('-o')
            continue
        } elseif ($arg -ceq '--skip-tests' -or $arg -ceq '-SkipTests') {
            $mvnArgs.Add('-DskipTests')
            continue
        } elseif ($arg -ceq '--') {
            $parsingOpts = $false
            continue
        }
    }
    $appArgs.Add([string]$arg)
}

if (-not (Get-Command 'mvn' -ErrorAction SilentlyContinue)) {
    [Console]::Error.WriteLine('Error: mvn command not found. Install Maven 3.9+ and ensure it is on PATH.')
    exit 1
}

if (-not (Get-Command 'java' -ErrorAction SilentlyContinue)) {
    [Console]::Error.WriteLine('Error: java command not found. Install Java 21+ and ensure it is on PATH.')
    exit 1
}

$root = Split-Path -Parent $PSScriptRoot

Push-Location -LiteralPath $root
try {
    & mvn @($mvnArgs.ToArray()) install
    $mvnStatus = $LASTEXITCODE
    if ($null -eq $mvnStatus) { $mvnStatus = 1 }
    if ($mvnStatus -ne 0) {
        exit $mvnStatus
    }
} finally {
    Pop-Location
}

[xml]$pom = Get-Content -LiteralPath (Join-Path $root 'pom.xml') -Raw -Encoding UTF8
$artifactId = [string]$pom.project.artifactId
$version = [string]$pom.project.version
if ([string]::IsNullOrWhiteSpace($artifactId) -or [string]::IsNullOrWhiteSpace($version)) {
    [Console]::Error.WriteLine('Error: Failed to read artifactId/version from pom.xml.')
    exit 1
}

$jarPath = Join-Path $root "target/$artifactId-$version.jar"
if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) {
    [Console]::Error.WriteLine("Error: Packaged JAR not found at $jarPath.")
    exit 1
}

& java -jar $jarPath @($appArgs.ToArray())
$javaStatus = $LASTEXITCODE
if ($null -eq $javaStatus) { $javaStatus = 0 }
exit $javaStatus
