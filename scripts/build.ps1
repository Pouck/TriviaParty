<#
.SYNOPSIS
Builds the debug APK, optionally running the tests first.
.EXAMPLE
./scripts/build.ps1
.EXAMPLE
./scripts/build.ps1 -Test
#>
param(
    # Also run the TV receiver tests and the Android unit tests.
    [switch]$Test,
    # Let Gradle download dependencies (offline by default).
    [switch]$Online
)
. (Join-Path $PSScriptRoot 'android-common.ps1')

if (-not ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin/java.exe')))) {
    $jbr = Get-Item 'C:\Program Files\Android\*\jbr' -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_ 'bin/java.exe') } | Select-Object -First 1
    if (-not $jbr) { throw "No Java found: set JAVA_HOME to Android Studio's jbr folder." }
    $env:JAVA_HOME = $jbr.FullName
}

Push-Location $RepoRoot
try {
    $failures = @()
    if ($Test) {
        # The hosted Cast receiver must stay identical to the copy shipped in the app.
        foreach ($name in 'receiver.js', 'receiver.css') {
            if ((Get-FileHash "app/src/main/assets/tv/$name").Hash -ne (Get-FileHash "cast-receiver/$name").Hash) {
                $failures += "$name differs between app/src/main/assets/tv and cast-receiver"
            }
        }
        node --test cast-receiver/receiver.test.js
        if ($LASTEXITCODE) { $failures += 'TV receiver tests' }
    }

    $tasks = @(':app:assembleDebug')
    if ($Test) { $tasks = @(':app:testDebugUnitTest') + $tasks + '--continue' }
    if (-not $Online) { $tasks += '--offline' }
    $tasks += $GradleIsolationArgs
    & ./gradlew.bat @tasks
    if ($LASTEXITCODE) { $failures += 'Gradle' }

    if ($failures) { throw "Failed: $($failures -join '; ')" }
    $apk = Get-Item $ApkPath
    Write-Host "APK built: $($apk.FullName) ($($apk.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss')))"
} finally {
    Pop-Location
}
