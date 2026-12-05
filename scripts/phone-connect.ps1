<#
.SYNOPSIS
Connects to the phone over USB or wireless debugging and outputs its adb serial.
.EXAMPLE
./scripts/phone-connect.ps1
.EXAMPLE
./scripts/phone-connect.ps1 -PairCode 123456
Pairs first, while "Pair device with pairing code" is open on the phone.
#>
param(
    [string]$PairCode,
    # ip:port shown on the pairing screen, if discovery does not find it.
    [string]$PairAddress,
    # Which device to use when several are connected.
    [string]$Serial
)
. (Join-Path $PSScriptRoot 'android-common.ps1')

function Connect-Discovered {
    foreach ($attempt in 1..4) {
        $found = Get-PhoneSerials
        if ($found.Count) { return $found }
        foreach ($address in (Get-MdnsAddresses '_adb-tls-connect')) { Invoke-Adb connect $address | Write-Host }
        Start-Sleep -Seconds 2
    }
    Get-PhoneSerials
}

if ($PairCode) {
    if (-not $PairAddress) {
        foreach ($attempt in 1..5) {
            $PairAddress = Get-MdnsAddresses '_adb-tls-pairing' | Select-Object -First 1
            if ($PairAddress) { break }
            Start-Sleep -Seconds 2
        }
    }
    if (-not $PairAddress) { throw "No pairing screen found. Keep 'Pair device with pairing code' open, or pass -PairAddress ip:port." }
    $result = Invoke-Adb pair $PairAddress $PairCode
    $result | Write-Host
    if (($result -join ' ') -notmatch 'Successfully paired') { throw "Pairing failed. The code and port change each time the pairing screen opens." }
}

$phones = @(Connect-Discovered)
if (-not $phones.Count) {
    # A server started by another tool may be using a folder without the pairing key.
    Write-Host "No phone yet; restarting the adb server and trying once more."
    Invoke-Adb kill-server | Write-Host
    Invoke-Adb start-server | Write-Host
    $phones = @(Connect-Discovered)
}
if (-not $phones.Count) {
    throw @"
No phone connected. On the phone, check that Wireless debugging is on and on the same network.
If it still fails, open 'Pair device with pairing code' and run:
  ./scripts/phone-connect.ps1 -PairCode <6 digits>
"@
}

if ($Serial) {
    $all = Invoke-Adb devices
    if (-not ($all | Where-Object { $_ -match "^$([regex]::Escape($Serial))\s+device\b" })) { throw "Device $Serial is not connected." }
} elseif ($phones.Count -gt 1) {
    throw "Several phones are connected, choose one with -Serial: $($phones -join ', ')"
} else {
    $Serial = $phones[0]
}

Write-Host "Phone ready: $Serial"
$Serial
