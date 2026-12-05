---
name: tv-preview
description: Screenshot the TV screens with sample games and check the layout. Use after changing anything in app/src/main/assets/tv, or when the user asks what a TV screen looks like or reports a layout problem on the TV. No phone needed.
---

# Preview the TV screens

From the project root:

```powershell
node scripts/tv-preview.cjs              # all screens
node scripts/tv-preview.cjs intro final  # only names starting with these
```

Screenshots go to `build/tv-preview/` (not committed, emptied on each run). Question screens are named `<kind>-q.png` and `<kind>-r.png` (reveal). Read the images relevant to the change; passing checks do not show that a screen looks right.

The script exits with an error if something moves between question and reveal, overlaps the score strip, leaves the screen, or the page raises a script error. The chronology reveal is the one movement the user wants to keep.

To cover a new screen or case, add a sample state to `cases` (question and reveal) or `others` in `scripts/tv-preview.cjs`. The map picture is a drawn stand-in; sound, music and the Cast connection are not covered.

Also run `node --test cast-receiver/receiver.test.js`, and keep `receiver.js` and `receiver.css` identical in `app/src/main/assets/tv/` and `cast-receiver/`.
