---
name: build-app
description: Build the Trivia Party debug APK and run its tests. Use when the user asks to build or rebuild the app, run the tests, or check that the project still compiles.
---

# Build the app

From the project root, in PowerShell, with a 600000 ms timeout (a build with tests takes several minutes):

```powershell
./scripts/build.ps1          # APK only
./scripts/build.ps1 -Test    # TV receiver tests, receiver copy check, unit tests and APK
```

Gradle runs offline; add `-Online` only when a dependency is missing.

The build includes all uncommitted files, including work in progress from other sessions. If a failure is in files you did not change, report it and leave those files alone.
