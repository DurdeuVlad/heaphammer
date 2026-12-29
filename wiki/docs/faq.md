---
title: Questions and problems
description: What people ask first, and what to do when something does not work.
keywords: [help, problem, error, does not work, unknown command, op, permission, slow, freeze, report not found, client]
---

## Do players need it?

No. It works only on the server.

## Can I use it in single player?

The commands work in a world with cheats, but the game itself shares the memory with the server, so the numbers are less clean. Use a dedicated server when you can.

## "Unknown or incomplete command"

You are not an operator, or you typed only `/hh`. Operators of level 2 and higher may use it. `/hh help` lists everything. See [Permissions](server/permissions.md).

## The server freezes for a moment, again and again

That is Java cleaning up before each measurement, ten times in a normal run. It takes a fraction of a second on a small server and a few seconds with a large pack. Without it there is no verdict. Run the test when nobody plays.

## It says PASS, but my server still crashes

Three usual reasons:

- The leak needs something the four tests do not do, such as opening a screen, using a machine or travelling with a vehicle.
- It is slow. Try `--batch=100`, or [a long run](tests/long.md).
- It is not a leak. The server may need more memory: [Is it a leak at all?](find/leak.md)

## The first run says SUSPICIOUS or INCONCLUSIVE, the second says PASS

Believe the second. A server that has just started still fills its caches.

## "5 of 320 operations were refused"

That is a note, not a fault. Some blocks and mobs cannot be placed everywhere, for example `minecraft:brushable_block`, the suspicious sand that falls. If nearly everything was refused, choose another place with `--center`.

## "An experiment is already in progress"

One test at a time. `/hh status` shows how far it is, `/hh stop` ends it.

## "exceeds configured safety ceiling"

You asked for more than the [limits](server/limits.md) allow. The message names the setting to raise.

## Do Aikar's flags get in the way?

No. They contain `-XX:+DisableExplicitGC`, which ignores the request to clean up. HeapHammer notices and gets Java to clean up in another way.

## Does it slow the server down when I do not use it?

It does nothing until you type a command. Once you have your answer you can still take it out: it adds no blocks or items to your world.
