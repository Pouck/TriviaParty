---
name: install-app
description: Install and launch the Trivia Party app on the phone. Use when the user asks to install, update or deploy the app on the phone or Pixel.
---

# Install on the phone

From the project root, in PowerShell, with a 600000 ms timeout:

```powershell
./scripts/install.ps1 -Build    # rebuild, install, launch
./scripts/install.ps1           # install the APK already built
./scripts/install.ps1 -Test     # test, build, install, launch
```

- Installing closes the running app and any game in progress. Install when the user asks for it.
- If no phone is found, follow the `connect-phone` skill.
- Never uninstall the app to get around a signature mismatch without the user's explicit agreement: it erases app data and imported packages.
- Game ZIPs and the debug TV/player pages are covered in `.agents/skills/triviaparty-android-device/SKILL.md`.
