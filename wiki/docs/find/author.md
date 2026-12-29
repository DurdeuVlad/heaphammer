---
title: Tell the author of the mod
description: What to put into the report, so the author can see the leak on their own computer.
keywords: [report, issue, github, bug report, replay, seed, evidence, mod author, share]
---

A report that says "your mod leaks memory" is hard to act on. One that can be repeated in a minute gets fixed. Before you write, check that you have the newest version of the mod, and that nobody reported it yet.

{{ picture("evidence", "What stays, how to see it, how to repeat it.", "A player hands an open book to a mod author, with a zombie in a glass jar between them") }}

## Copy this

```text
<Mod> <version> keeps <what> in memory

Minecraft <version>, <loader and version>, Java <version>
Mods: only <Mod>, its libraries and HeapHammer <version>

1. Start a new server with these mods.
2. Type: /hh run chunks
   (twice, the second run counts)

With the mod:
<the Rationale line>

Without the mod:
<the Rationale line>
```

Paste the two "Rationale" lines from `/hh report show last`. If you used flags, take the command from the line "Canonical Replay". Everything the author needs is in it.

- **Make it small.** The mod, its libraries and HeapHammer, nothing else. If it leaks only together with a second mod, say which.
- **Say what stays, not why.** "851 of 851 LevelChunk stay in memory" is what you saw. The cause is for the author to find.
- **Leave the big numbers out.** Nobody needs to hear that the server crashes every three days. The four lines above are stronger.

## Before you attach files

The file in `heaphammer/reports/` holds your list of mods **and the seed of your world**. Share it from a test world, or not at all. Never attach a heap dump in public.

## While you wait

Restart the server at night, before it is full. That does not fix the leak, and it keeps your players happy until somebody does.
