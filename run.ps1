param(
    [string]$ValuationDate = "2026-06-15",
    [string]$TermSheets    = "tests/resources/sample/termsheets.csv",
    [string]$MarketData    = "tests/resources/sample/marketdata.csv",
    [string]$Elasticity    = "tests/resources/sample/elasticity.csv",
    [string]$Out           = "out"
)
$ErrorActionPreference = "Stop"

Write-Host "==> building (tests are run separately via mvn test)"
mvn -B -ntp -q package -DskipTests
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$extra = @()
if (Test-Path $Elasticity) { $extra = @("--elasticity", $Elasticity) }

Write-Host "==> pricing"
java -jar target/bond-engine-1.0.0.jar `
    --termsheets $TermSheets `
    --marketdata $MarketData `
    --valuation-date $ValuationDate `
    --out $Out `
    @extra
exit $LASTEXITCODE
