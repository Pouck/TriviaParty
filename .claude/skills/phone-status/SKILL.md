---
name: phone-status
description: Check whether the app on the phone is the latest build. Use when the user asks if the phone is up to date, which version or build is installed, or whether a change is on the phone yet.
---

# Is the phone up to date?

From the project root, in PowerShell:

```powershell
./scripts/phone-status.ps1
```

It compares the installed APK with the one on this computer (by content) and lists sources modified since that APK was built. It changes nothing.

- Say what differs and whether it matters for what the user wants to try: look at the listed files before claiming they do or do not affect the game.
- Rebuild and install only if the user asks (`install-app` skill); it closes the running app.
- If no phone is found, follow the `connect-phone` skill.
