---
name: find-session
description: Find the other Claude sessions running on this computer and get the address to message them. Use before any SendMessage to another session, when the user says "the other session", gives a session id, or a message to a session failed or was "not reachable".
---

# Find another session

From the project root, in PowerShell:

```powershell
./scripts/find-sessions.ps1 -Self <this session's id>
./scripts/find-sessions.ps1 -Match <part of a name, id or folder>
```

It reads `~/.claude/sessions/<pid>.json` (one file per running session), drops sessions whose process or message pipe is gone, and prints each session's name, id, status, last activity and a `send to: uds:\\.\pipe\LOCAL\cc-msg-...` line. It changes nothing.

- Send with `SendMessage` using the **whole `uds:` address** from the `send to` line. Names and bare ids fail: `ListAgents` leaves out sessions that are busy or in another mode, and a pipe address from an old message goes stale when that session restarts.
- Session names are auto-generated from the first request and are often wrong ("Casting shows generic project page" was the question-generator session). Do not pick a session by name. If more than one other session is listed, tell them apart by what they work on: read the first lines of `~/.claude/projects/<project folder>/<id>.jsonl`, or use the session id the user gives.
- This session's own id is the file name of its transcript (a compaction summary ends with "read the full transcript at ...\<id>.jsonl"). Without it, list everyone and treat as yourself any entry the user says is you; never guess.
- If the script shows no other session, say so; do not try other names. A message that needs no reply can also be left as a file for the other session to read, but only with the user's agreement.
- A reply comes back as a message in this conversation. The tool result "not yet read by its Claude" means delivered, not read.
- The message must stand alone: the other session has none of this conversation. Name the files and the decision needed, and keep personal details out of it.
