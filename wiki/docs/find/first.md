---
title: Your first test
description: From the download to the first verdict in about five minutes.
keywords: [install, start, begin, setup, mods folder, how to use, run, quick start, doctor]
---

## 1. Make a copy of your server

Copy the whole server folder and start the copy on another port, or on your own computer. You will want to take mods out later, and **you never want to do that with your real world**: the blocks of a missing mod vanish from it.

{{ picture("copy", "Players stay on the real one. The hammer goes to the copy.", "Two floating islands with the same house, two players on the left one, a player with a hammer on the right one") }}

No room for a copy? One test on the real server is fine in a quiet hour. Read [Is it safe?](../server/safety.md) first.

## 2. Install the mod

1. Download the file for your Minecraft version and loader from [CurseForge](https://www.curseforge.com/minecraft/mc-mods/heaphammer/files). [Which file do I need?](../server/versions.md)
2. Put it into the `mods` folder of the server. On Fabric you also need Fabric API.
3. Start the server.

Players install nothing.

## 3. Run it

Type this in the server console, or in the game as an operator. In the console you leave out the `/`.

```text
/hh run chunks
```

The answer tells you that it has started:

{{ chat("/hh run chunks", "Started Experiment: hh-20261229-035708-7212 (8 cycles, radius 6)", "The verdict appears here when it is done. /hh status shows the progress.") }}

Wait. On a small server it takes about 30 seconds, and the server stops for a moment ten times while Java cleans up. That is part of the measurement.

## 4. Read the verdict

It comes to the console and to the chat of every operator:

{{ result("clean") }}

This server is clean. With a leaking mod it looks like this:

{{ result("leak") }}

**Has the server just started? Run it a second time.** Minecraft and many mods fill their caches on first use, and that looks like growth.

## 5. Then the other three

A mod can treat chunks well and still keep every dead mob. Run all four, one after the other:

```text
/hh run chunks
/hh run entities
/hh run blockentities
/hh run players
```

- All four say PASS: go on with [a long run](../tests/long.md), or look for the cause outside these four.
- One says SUSPICIOUS: [Which mod is it?](mod.md)
- One says INCONCLUSIVE: [Read the verdict](verdict.md) tells you what to run next.
