<#
.SYNOPSIS
Tells whether the app on the phone is the latest build and whether sources changed since that build.
Reads only: it neither builds nor installs.
.EXAMPLE
./scripts/phone-status.ps1
#>
param([string]$Serial)
. (Join-Path $PSScriptRoot 'android-common.ps1')

$Serial = & (Join-Path $PSScriptRoot 'phone-connect.ps1') -Serial $Serial

$packagePath = Invoke-Adb -s $Serial shell pm path $AppId | Where-Object { $_ -like 'package:*base.apk' } | Select-Object -First 1
if (-not $packagePath) { Write-Host "The app is not installed on the phone."; return }
$updated = Invoke-Adb -s $Serial shell dumpsys package $AppId |
    ForEach-Object { if ($_ -match 'lastUpdateTime=(.+)') { $Matches[1].Trim() } } | Select-Object -First 1
Write-Host "Installed on the phone: $updated"

if (-not (Test-Path $ApkPath)) { Write-Host "No APK on this computer, so there is nothing to compare with."; return }
$apk = Get-Item $ApkPath
$time = 'yyyy-MM-dd HH:mm:ss'
Write-Host "APK on this computer:   $($apk.LastWriteTime.ToString($time))"

$remote = (Invoke-Adb -s $Serial shell sha256sum ($packagePath -replace '^package:', '')) -join ''
if ($remote -notmatch '^([0-9a-f]{64})\s') { throw "Could not read the installed APK: $remote" }
$same = $Matches[1] -eq (Get-FileHash $ApkPath -Algorithm SHA256).Hash
Write-Host ($same ? "The phone has this exact APK." : "The phone has a DIFFERENT APK from the one on this computer.")

# Modification times only: a deleted file, or an edit that was undone, is not told apart.
$inputs = 'app/src/main', 'app/build.gradle.kts', 'build.gradle.kts', 'settings.gradle.kts', 'gradle.properties', 'gradle/libs.versions.toml' |
    ForEach-Object { Join-Path $RepoRoot $_ } | Where-Object { Test-Path $_ }
$changed = @(Get-ChildItem $inputs -Recurse -File | Where-Object LastWriteTime -gt $apk.LastWriteTime | Sort-Object LastWriteTime)
if ($changed.Count) {
    Write-Host "$($changed.Count) source file(s) changed after that APK was built:"
    foreach ($file in $changed | Select-Object -Last 30) {
        Write-Host "  $($file.LastWriteTime.ToString($time))  $([IO.Path]::GetRelativePath($RepoRoot, $file.FullName))"
    }
    if ($changed.Count -gt 30) { Write-Host "  (the 30 most recent are listed)" }
} else {
    Write-Host "No source file changed after that APK was built."
}

if ($same -and -not $changed.Count) { Write-Host "Up to date." }
else { Write-Host "Not up to date. To rebuild and install: ./scripts/install.ps1 -Build" }
