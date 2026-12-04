param(
    [string]$Device = "",
    [string]$Destination = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
if ([string]::IsNullOrWhiteSpace($Destination)) {
    $Destination = Join-Path (Split-Path -Parent $root) "dataset_pull"
}
New-Item -ItemType Directory -Force -Path $Destination | Out-Null

$remote = "/sdcard/Android/data/com.ttcar.fsd.collector/files/ttcar_datasets"
if ([string]::IsNullOrWhiteSpace($Device)) {
    adb pull "$remote/." "$Destination"
} else {
    adb -s $Device pull "$remote/." "$Destination"
}
if ($LASTEXITCODE -ne 0) {
    throw "ADB pull failed with exit code $LASTEXITCODE"
}
Write-Host "Data pulled to: $Destination"
