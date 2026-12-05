<#
.SYNOPSIS
Links the phone's game server to this computer and opens the TV and player pages in the browser.
.EXAMPLE
./scripts/debug-pages.ps1
.EXAMPLE
./scripts/debug-pages.ps1 -Page tv
#>
param(
    [ValidateSet('both', 'tv', 'play')][string]$Page = 'both',
    # Port on this computer; the app always listens on 8080 on the phone.
    [int]$Port = 18080,
    # Set up the link and check it without opening a browser.
    [switch]$NoOpen,
    [string]$Serial
)
. (Join-Path $PSScriptRoot 'android-common.ps1')

$Serial = & (Join-Path $PSScriptRoot 'phone-connect.ps1') -Serial $Serial
$result = Invoke-Adb -s $Serial forward "tcp:$Port" tcp:8080
if (($result -join ' ') -match 'error') { throw "Port forwarding failed: $result" }

$base = "http://127.0.0.1:$Port"
try {
    Invoke-WebRequest "$base/tv" -TimeoutSec 5 -UseBasicParsing | Out-Null
} catch {
    throw "The link is set up, but the app's server does not answer. Open Trivia Party on the phone and start hosting a game, then run this again."
}

$pages = if ($Page -eq 'both') { 'tv', 'play' } else { , $Page }
foreach ($name in $pages) {
    $url = "$base/$name"
    Write-Host $url
    if (-not $NoOpen) { Start-Process $url }
}
