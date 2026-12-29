---
title: Is it a leak at all?
description: Full memory is normal. Memory that never comes back is not. How to tell the two apart.
keywords: [out of memory, OutOfMemoryError, java heap space, ram, crash, spark, gc, garbage, lag, Xmx, restart]
---

Java fills the memory you give it, cleans up, and fills it again. A server that shows "7 of 8 GB used" can be perfectly healthy. What counts is **how much is left after cleaning up**, and whether that number grows from day to day.

| What you see | What it usually is |
|---|---|
| Memory goes up and down like a saw | Normal |
| It crashes in the first minutes after the start | Too little memory for this pack. Give it more |
| It crashes when many players are online, and never when few are | Too little memory for that many players |
| The low points of the saw climb for hours or days, then it crashes. After a restart all is well again | **A leak.** This is what HeapHammer is for |

<div class="pair" markdown="1">

{{ picture("tank-clean", "The memory as a tank. Things come, things go, and there is room.", "A big glass tank with a pig, a barrel and a block inside") }}

{{ picture("tank-full", "The same tank with a leak. Things come, and nothing goes.", "The same tank, cracked and full to the rim") }}

</div>

## Leaks need work to show

A server on which nobody plays does not leak, because the mod that forgets to clean up has nothing to forget. That is why such a leak can take days to crash a server, and why a test on an empty server finds nothing.

HeapHammer does the work: it loads chunks, mobs, machines or players, takes them away, and does it again. Each round is a *cycle*. After each cycle it lets Java clean up and measures. A plain run takes about half a minute on a small server, longer with a big pack.

## HeapHammer or spark?

Use both. [spark](https://spark.lucko.me/) shows what your server is busy with, and what is in memory **now**. HeapHammer shows whether memory **comes back** after a certain kind of work, and does the same work again whenever you want. For lag, start with spark. For "crashes every three days", start here.

Next: [Your first test](first.md)
