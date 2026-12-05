---
name: debug-pages
description: Open the TV and player pages of the game running on the phone in this computer's browser. Use when the user asks for the debug TV or player page, or to watch or test a live game from the computer.
---

# Debug TV and player pages

The app must be hosting a game on the phone. From the project root, in PowerShell:

```powershell
./scripts/debug-pages.ps1            # opens /tv and /play
./scripts/debug-pages.ps1 -Page tv   # or play
./scripts/debug-pages.ps1 -NoOpen    # set up and check only
```

- Pages are at `http://127.0.0.1:18080/tv` and `/play`.
- After installing a new build, refresh the pages. The TV may need one click on **Activer le son**.
- If no phone is found, follow the `connect-phone` skill.
