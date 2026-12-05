<#
.SYNOPSIS
Installs the debug APK on the phone (keeping its data) and starts the app.
Installing closes the running app, including any game in progress.
.EXAMPLE
./scripts/install.ps1 -Build
.EXAMPLE
./scripts/install.ps1
Installs the APK already built.
#>
param(
    [switch]$Build,
    # With -Build, also run the tests.
    [switch]$Test,
    [switch]$NoLaunch,
    [string]$Serial
)
. (Join-Path $PSScriptRoot 'android-common.ps1')

# Connect first, so a missing phone is reported before a long build.
$Serial = & (Join-Path $PSScriptRoot 'phone-connect.ps1') -Serial $Serial

if ($Build -or $Test) { & (Join-Path $PSScriptRoot 'build.ps1') -Test:$Test }
if (-not (Test-Path $ApkPath)) { throw "No APK yet. Run with -Build." }
$apk = Get-Item $ApkPath
Write-Host "Installing APK of $($apk.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss'))"
if (-not $Build -and -not $Test) {
    $newer = Get-ChildItem (Join-Path $RepoRoot 'app/src/main') -Recurse -File |
        Where-Object LastWriteTime -gt $apk.LastWriteTime | Select-Object -First 1
    if ($newer) { Write-Warning "Sources changed after this APK was built; use -Build to include them." }
}

$result = Invoke-Adb -s $Serial install -r --no-streaming $ApkPath
$result | Write-Host
if (($result -join ' ') -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
    throw "The installed app was signed with another key. Uninstalling would erase its data and imported packages: decide that yourself."
}
if (-not ($result -contains 'Success')) { throw "Install failed." }

if (-not $NoLaunch) {
    Invoke-Adb -s $Serial shell am start -n "$AppId/.MainActivity" | Write-Host
}
Write-Host "Installed on $Serial"
