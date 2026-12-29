---
title: Is it safe?
description: What a test does to your world, what it never touches, and what happens if the server crashes in the middle.
keywords: [safe, live server, production, world, corruption, crash, recovery, cleanup, stop, lag, pause, circuit breaker, backup]
---

**The short answer:** use a copy of your server. If you cannot, a test on the real one in a quiet hour is fine, and these are the things to know.

## What it touches

| Test | In your world |
|---|---|
| Chunks | Loads chunks far from everybody. Land nobody has seen yet is generated and saved |
| Mobs | Spawns mobs near you that stand still, and removes them |
| Machines | Places blocks on free ground near you, and removes them |
| Players | Logs in test players. A few small player files stay in the world folder |

It never replaces a block of yours, and never removes a mob it did not spawn.

## What players notice

- **The server stops for a moment before each measurement**, ten times in a normal run. On a small server that is a fraction of a second, with a large pack a few seconds.
- Test players may be announced in the chat.
- Between the pauses a run works at most 15 milliseconds per tick, out of the 50 a tick has.

## Stop it

```text
/hh stop
```

Ends the run at once and removes everything it placed. If something is still there afterwards, `/hh cleanup` looks for leftovers in all dimensions.

## If the server crashes in the middle

HeapHammer keeps a list of what it has placed. At the next start it removes what is left on its own. We tried it: the server was killed in the middle of a machine test, and the next start removed 37 test blocks and said so in the log.

## If memory runs out

When less than {{ limit("minFreeMemoryMb") }} MB are free, the run stops itself and lets everything go. You can [change that number](limits.md#minfreememorymb).

A server that is already nearly full can still go down, with a test or without one. Restart it first, then test.
