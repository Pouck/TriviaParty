---
name: commit
description: Commit (and, when asked, push) the work of this session in the Trivia Party repo, staging only the right files. Use when the user says "commit this", "push it", or asks to save work to git.
---

# Commit and push

Only commit when the user asks; only push when they ask for that too ("push it"). Approval to commit is not approval to push.

## 1. Look first

```powershell
git status --short
git branch --show-current
git log -5 --format=%s
```

If the branch is `main`, make a branch first.

## 2. Choose what to stage

Stage files by name (`git add <paths>`), never `git add -A` or `git add .`.

- **Never commit:** `IDEAS.md`, `OPEN-HTML-IN-CLAUDE.md`, anything under `.artifacts/` (the `.lnk` file), `.env`, keys or credentials.
- **Leave alone** any modified file this session did not change: other sessions work in the same repo, and their changes are not ours to commit. If unsure whose a change is, list the file and ask.
- **Review pages** (`game-library/kb-seed/review/*.html`): commit only those that are current. If a page still shows data the code no longer produces, leave it out and say so.
- **Review answers** (`game-library/kb-seed/review/*_reponses.csv`): commit them; tests read some of them.
- Scratch files, temporary tests (`ScratchPrintTest.kt`) and generated output stay out.

## 3. Check

If code or seed files changed, the unit tests must have passed on this exact state (`./scripts/build.ps1 -Test`, or `./gradlew :app:testDebugUnitTest --rerun-tasks --offline -q`, timeout 600000). If they haven't, run them first. If a failure is in files this session did not change, report it and do not touch those files.

## 4. Message

Subject in the style of the log: `area: what changed` in lower case, no full stop (`kb: ...`, `tv: ...`, `host: ...`, `tools: ...`). Add a short body saying what and why when the change is more than one thing. Always end with:

```
Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>
```

Pass the message with a here-string or `-F -` so line breaks survive. Never skip hooks (`--no-verify`) or amend an earlier commit unless asked.

## 5. Push (only when asked)

```powershell
git push
```

Use `git push -u origin <branch>` for a branch with no upstream. Never force-push. Report the new commit hash and the branch afterwards. A pull request description ends with `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.

## 6. Report

Say the commit hash, the number of files, and which untracked or modified files were left out and why.
