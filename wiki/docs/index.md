---
template: home.html
title: HeapHammer Wiki
description: Find the mod that leaks memory on your Minecraft server, before it runs out of memory again.
---

Two real runs of `/hh run chunks` on the same server: without other mods, and with one mod that never lets go of a chunk.

<details markdown="1"><summary>The numbers of both runs</summary>

{{ run_table() }}

</details>

## Where are you?

<div class="answers" markdown="1">
<section class="answer" markdown="1">
### My server runs out of memory

"OutOfMemoryError: Java heap space", every few days.

[Is it a leak at all?](find/leak.md)
</section>
<section class="answer" markdown="1">
### The verdict is SUSPICIOUS

Something stays in memory that should be gone.

[Which mod is it?](find/mod.md)
</section>
<section class="answer" markdown="1">
### I make a modpack

Run the same test before and after every update.

[Test every update](packs/updates.md)
</section>
</div>

## Good to know

- **Use a copy of your server.** The test pauses the server for a moment again and again. [Is it safe?](server/safety.md)
- **HeapHammer tells you what stays, not who keeps it.** The name of the mod takes [a few more runs](find/mod.md).
- **A PASS is about what was tested.** A mod that leaks only when somebody opens its map passes a chunk test.
