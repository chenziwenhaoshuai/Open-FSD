param(
    [string]$PhoneIp = $env:TTCAR_PHONE_IP,
    [string]$Destination = ""
)

$ErrorActionPreference = "Stop"
if ([string]::IsNullOrWhiteSpace($PhoneIp)) {
    throw "Pass -PhoneIp <phone-ip> or set TTCAR_PHONE_IP."
}
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
if ([string]::IsNullOrWhiteSpace($Destination)) {
    $dir = Join-Path (Split-Path -Parent $root) "dataset_download"
} else {
    $dir = $Destination
}
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$target = Join-Path $dir "TT-Car-Data-latest.zip"
Invoke-WebRequest "http://$PhoneIp`:8766/api/data/latest.zip" -OutFile $target
Write-Host "Downloaded: $target"
