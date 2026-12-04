$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$gradle = Join-Path $root "gradlew.bat"

if (-not (Test-Path -LiteralPath $gradle)) {
    throw "gradlew.bat is missing. Use the committed Gradle wrapper."
}

if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
    $java = Get-Command java -ErrorAction SilentlyContinue
    if ($null -ne $java) {
        $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.Source)
    }
}
if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
    throw "JAVA_HOME is not set and java was not found on PATH. Install JDK 17 first."
}

if ([string]::IsNullOrWhiteSpace($env:ANDROID_HOME) -and
        [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT) -and
        -not (Test-Path -LiteralPath (Join-Path $root "local.properties"))) {
    $sdkCandidates = @(
        (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
        (Join-Path $HOME "Android\Sdk")
    )
    foreach ($candidate in $sdkCandidates) {
        if (Test-Path -LiteralPath $candidate) {
            $env:ANDROID_HOME = $candidate
            break
        }
    }
}

& $gradle -p $root assembleDebug
if ($LASTEXITCODE -ne 0) {
    throw "Gradle build failed with exit code $LASTEXITCODE"
}

$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
$versionMatch = Select-String -LiteralPath (Join-Path $root "app\build.gradle") -Pattern 'versionName\s+"([^"]+)"'
if (-not $versionMatch) {
    throw "Unable to read versionName from app\build.gradle"
}
$version = $versionMatch.Matches[0].Groups[1].Value
$artifactDir = Join-Path (Split-Path -Parent $root) "dist"
$artifact = Join-Path $artifactDir "TT-Car-DataCollector-$version.apk"
New-Item -ItemType Directory -Force -Path $artifactDir | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $artifact) | Out-Null
Copy-Item -LiteralPath $apk -Destination $artifact -Force
Write-Host "APK: $artifact"
