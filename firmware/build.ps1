param(
    [switch]$Flash,
    [switch]$NoCcache,
    [string]$Port = "",
    [string]$Ssid = $env:TTCAR_WIFI_SSID,
    [string]$Password = $env:TTCAR_WIFI_PASSWORD
)

$ErrorActionPreference = "Stop"

$idfPython = $null
$idfPy = $null

if (-not [string]::IsNullOrWhiteSpace($env:IDF_PATH)) {
    $candidateIdfPy = Join-Path $env:IDF_PATH "tools\idf.py"
    if (Test-Path -LiteralPath $candidateIdfPy) {
        $idfPy = $candidateIdfPy
    }
}

if (-not [string]::IsNullOrWhiteSpace($env:IDF_PYTHON_ENV_PATH)) {
    $pythonCandidates = @(
        (Join-Path $env:IDF_PYTHON_ENV_PATH "Scripts\python.exe"),
        (Join-Path $env:IDF_PYTHON_ENV_PATH "python.exe")
    )
    foreach ($candidate in $pythonCandidates) {
        if (Test-Path -LiteralPath $candidate) {
            $idfPython = $candidate
            break
        }
    }
}

$idfCommand = Get-Command idf.py -ErrorAction SilentlyContinue
if ($null -eq $idfPy -and $null -eq $idfCommand) {
    throw "ESP-IDF was not found. Open an ESP-IDF PowerShell/terminal, run the ESP-IDF export script, then retry."
}

function Invoke-Idf {
    param([string[]]$Arguments)
    if ($null -ne $idfPython -and $null -ne $idfPy) {
        & $idfPython $idfPy @Arguments
    } else {
        & idf.py @Arguments
    }
    if ($LASTEXITCODE -ne 0) {
        throw "idf.py $($Arguments -join ' ') failed with exit code $LASTEXITCODE"
    }
}

function Set-SdkConfigString {
    param(
        [string]$Path,
        [string]$Key,
        [string]$Value
    )
    $escaped = $Value.Replace("\", "\\").Replace('"', '\"')
    $entry = "CONFIG_$Key=`"$escaped`""
    $prefix = "CONFIG_$Key="
    $lines = [Collections.Generic.List[string]]::new(
            [IO.File]::ReadAllLines($Path))
    $updated = $false
    for ($index = 0; $index -lt $lines.Count; $index++) {
        if ($lines[$index].StartsWith($prefix)) {
            $lines[$index] = $entry
            $updated = $true
            break
        }
    }
    if (-not $updated) {
        $lines.Add($entry)
    }
    [IO.File]::WriteAllLines(
            $Path,
            $lines,
            [Text.UTF8Encoding]::new($false))
}

$projectDir = Join-Path $PSScriptRoot "esp32s3_servo"
$sdkconfigPath = Join-Path $projectDir "sdkconfig"

Push-Location $projectDir
try {
    if (-not (Test-Path "sdkconfig")) {
        Invoke-Idf -Arguments @("set-target", "esp32s3")
    }

    if ($Ssid -or $Password) {
        if ([string]::IsNullOrWhiteSpace($Ssid) -or [string]::IsNullOrWhiteSpace($Password)) {
            throw "Pass both -Ssid and -Password, or set TTCAR_WIFI_SSID and TTCAR_WIFI_PASSWORD."
        }
        if ($Password.Length -lt 8) {
            throw "WPA2 password must contain at least 8 characters."
        }
        Set-SdkConfigString $sdkconfigPath "TTCAR_WIFI_SSID" $Ssid
        Set-SdkConfigString $sdkconfigPath "TTCAR_WIFI_PASSWORD" $Password
        Write-Host "Configured Wi-Fi SSID: $Ssid" -ForegroundColor Cyan
    }

    if ($NoCcache) {
        $env:CCACHE_DISABLE = "1"
        Invoke-Idf -Arguments @("-DCCACHE_ENABLE=0", "build")
    } else {
        Invoke-Idf -Arguments @("build")
    }

    if ($Flash) {
        if ([string]::IsNullOrWhiteSpace($Port)) {
            Invoke-Idf -Arguments @("flash")
        } else {
            Invoke-Idf -Arguments @("-p", $Port, "flash")
        }
        if ([string]::IsNullOrWhiteSpace($Port)) {
            Write-Host "Firmware flashed to the auto-detected port." -ForegroundColor Green
        } else {
            Write-Host "Firmware flashed to $Port." -ForegroundColor Green
        }
    }
}
finally {
    Pop-Location
}
