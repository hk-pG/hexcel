# Manual code health check. Exit status follows Maven:
# 0 when the build and tests pass, even if PMD or CPD report findings.
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root

& mvn -B -Pmetrics clean test pmd:pmd pmd:cpd
$status = $LASTEXITCODE
if ($null -eq $status) { $status = 1 }

& java scripts/HealthSummary.java "$root"
if ($LASTEXITCODE -ne 0 -and $status -eq 0) {
    $status = $LASTEXITCODE
}
exit $status
