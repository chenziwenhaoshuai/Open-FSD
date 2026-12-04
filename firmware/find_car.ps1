param(
    [switch]$NoBrowser
)

$ErrorActionPreference = "Stop"
$client = [System.Net.Sockets.UdpClient]::new()
$client.EnableBroadcast = $true
$client.Client.ReceiveTimeout = 3000
try {
    $query = [Text.Encoding]::ASCII.GetBytes("TTCAR_DISCOVER")
    $broadcast = [System.Net.IPEndPoint]::new(
            [System.Net.IPAddress]::Broadcast,
            3333)
    [void]$client.Send($query, $query.Length, $broadcast)

    $remote = [System.Net.IPEndPoint]::new([System.Net.IPAddress]::Any, 0)
    $reply = $client.Receive([ref]$remote)
    $json = [Text.Encoding]::UTF8.GetString($reply) | ConvertFrom-Json
    if ($json.service -ne "ttcar") {
        throw "Unexpected discovery response"
    }
    $url = "http://$($remote.Address):$($json.port)/"
    Write-Host "TT-Car firmware: $($json.firmware)"
    Write-Host "TT-Car address:  $url" -ForegroundColor Green
    if (-not $NoBrowser) {
        Start-Process $url
    }
} catch {
    Write-Host "TT-Car not found: $($_.Exception.Message)" -ForegroundColor Yellow
    Write-Host "Check that the car is powered, on the same 2.4 GHz WPA2 network, and wait a few seconds."
    exit 1
} finally {
    $client.Dispose()
}
