---
name: connect-phone
description: Connect adb to the Pixel over wireless debugging or USB, pairing it if needed. Use when the user asks to connect or pair the phone, sends a pairing code, or an adb command finds no device or is refused.
---

# Connect the phone

From the project root, in PowerShell:

```powershell
./scripts/phone-connect.ps1
```

It outputs the serial to use with `adb -s`. If it reports no phone, ask the user to turn on Wireless debugging. If it still fails, ask them to open **Pair device with pairing code** and send the 6-digit code, then run this while that screen is open:

```powershell
./scripts/phone-connect.ps1 -PairCode <code>
```

Add `-PairAddress ip:port` (shown on the same screen) only if the script cannot discover it.

The script handles the adb key folder itself. For other adb commands, dot-source `./scripts/android-common.ps1` and use `Invoke-Adb`.
