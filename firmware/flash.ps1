param(
    [string]$Port = "",
    [string]$Ssid = $env:TTCAR_WIFI_SSID,
    [string]$Password = $env:TTCAR_WIFI_PASSWORD
)

$ErrorActionPreference = "Stop"
& "$PSScriptRoot\build.ps1" -Flash -Port $Port -Ssid $Ssid -Password $Password
