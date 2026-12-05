# Shared helpers for the Android scripts. Dot-source this file; do not run it directly.
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path $PSScriptRoot -Parent
$AppId = 'com.example.triviaparty'
$ApkPath = Join-Path $RepoRoot 'app/build/outputs/apk/debug/app-debug.apk'

function Get-AdbPath {
    $sdk = $null
    $props = Join-Path $RepoRoot 'local.properties'
    if (Test-Path $props) {
        $line = Get-Content $props | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($line) { $sdk = $line -replace '^sdk\.dir=', '' -replace '\\(.)', '$1' }
    }
    if (-not $sdk) { $sdk = $env:ANDROID_HOME }
    if (-not $sdk) { throw "Android SDK not found: set sdk.dir in local.properties or ANDROID_HOME." }
    $adb = Join-Path $sdk 'platform-tools/adb.exe'
    if (-not (Test-Path $adb)) { throw "adb not found at $adb" }
    $adb
}

# Runs adb with a user folder that actually holds the pairing key. The variable is restored
# afterwards because Gradle reads it too, to find the debug signing key.
function Invoke-Adb {
    $adb = Get-AdbPath
    $previous = $env:ANDROID_USER_HOME
    $default = Join-Path $env:USERPROFILE '.android'
    try {
        if ($previous -and -not (Test-Path (Join-Path $previous 'adbkey')) -and (Test-Path (Join-Path $default 'adbkey'))) {
            $env:ANDROID_USER_HOME = $default
        }
        & $adb @args 2>&1 | ForEach-Object { "$_" }
    } finally {
        $env:ANDROID_USER_HOME = $previous
    }
}

# Serial numbers of connected physical devices, one entry per device even when
# the same phone is listed twice (by address and by discovery name).
function Get-PhoneSerials {
    $seen = @{}
    foreach ($line in (Invoke-Adb devices)) {
        if ($line -notmatch '^(\S+)\s+device\b') { continue }
        $serial = $Matches[1]
        if ($serial -like 'emulator-*') { continue }
        $hardware = (Invoke-Adb -s $serial shell getprop ro.serialno) -join ''
        if (-not $seen.ContainsKey($hardware)) { $seen[$hardware] = $serial }
    }
    @($seen.Values)
}

function Get-MdnsAddresses([string]$service) {
    @(Invoke-Adb mdns services | Where-Object { $_ -match [regex]::Escape($service) } |
        ForEach-Object { if ($_ -match '(\d{1,3}(\.\d{1,3}){3}:\d+)') { $Matches[1] } })
}
