---
template: home.html
title: HeapHammer Wiki
description: Find the mod that leaks memory on your Minecraft server, before it runs out of memory again.
---

The red and the blue line are two real runs of `/hh run chunks` on the same server. The first time, no other mod was installed. The second time there was one mod that never lets go of a chunk.

<details markdown="1"><summary>The numbers of both runs</summary>

{{ run_table() }}

</details>

## Where are you?

<div class="answers" markdown="1">
<section class="answer" markdown="1">
### My server runs out of memory

"OutOfMemoryError: Java heap space", every few days. First find out if a mod is to blame at all.

[Is it a leak at all?](find/leak.md)
</section>
<section class="answer" markdown="1">
### The verdict is SUSPICIOUS

Something stays in memory that should be gone. Now find out which mod keeps it.

[Which mod is it?](find/mod.md)
</section>
<section class="answer" markdown="1">
### I make a modpack

Run the same test before and after every update, and the leak never reaches your players.

[Test every update](packs/updates.md)
</section>
</div>

## Good to know

- **Use a copy of your server.** The test is made to leave no traces, but it pauses the server for a moment again and again. [Is it safe?](server/safety.md)
- **HeapHammer tells you what stays, not who keeps it.** "851 of 851 LevelChunk" is a fact. The name of the mod takes [a few more runs](find/mod.md).
- **A PASS is about what was tested.** A mod that leaks only when somebody opens its map passes a chunk test.
