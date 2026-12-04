$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
& (Join-Path $root "build.ps1")

$versionMatch = Select-String -LiteralPath (Join-Path $root "app\build.gradle") -Pattern 'versionName\s+"([^"]+)"'
if (-not $versionMatch) {
    throw "Unable to read versionName from app\build.gradle"
}
$version = $versionMatch.Matches[0].Groups[1].Value
$apk = Join-Path (Split-Path -Parent $root) "dist\TT-Car-DataCollector-$version.apk"
adb install -r $apk
if ($LASTEXITCODE -ne 0) {
    throw "APK install failed with exit code $LASTEXITCODE"
}
adb shell pm grant com.ttcar.fsd.collector android.permission.CAMERA
adb shell pm grant com.ttcar.fsd.collector android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.ttcar.fsd.collector android.permission.ACCESS_COARSE_LOCATION
adb shell am force-stop com.ttcar.fsd.collector
adb shell monkey -p com.ttcar.fsd.collector -c android.intent.category.LAUNCHER 1
Write-Host "TT-Car Data Collector installed and launched."
