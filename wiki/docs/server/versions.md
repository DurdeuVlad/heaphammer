---
title: Which file do I need?
description: Minecraft versions, loaders and Java versions HeapHammer runs on.
keywords: [version, fabric, forge, neoforge, java, 1.20.1, 1.12.2, 1.7.10, 26.3, download, fabric api, requirements]
---

| Minecraft | Fabric | NeoForge | Forge | Java |
|---|---|---|---|---|
| 26.3 | Yes | Yes | | 25 |
| 26.1.2 | Yes | Yes | | 25 |
| 1.21.1 | Yes | Yes | | 21 |
| 1.20.1 | Yes | | Yes | 17 |
| 1.18.2 | Yes | | Yes | 17 |
| 1.16.5 | Yes | | Yes | 8 or newer on Fabric, 8 on Forge |
| 1.12.2 | | | Yes | 8 |
| 1.7.10 | | | Yes | 8 |

The name of the file says both: `heaphammer-1.20.1-forge-1.3.1.jar` is for Minecraft 1.20.1 on Forge.

- **On Fabric you also need [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api).** Nothing else.
- **On 1.16.5, 1.12.2 and 1.7.10 take 1.3.0 or newer.** Several older files did not work on a real server.
- Commands and tests are the same everywhere. `/hh capabilities` lists what your version supports.

Every file runs all four tests on a real server before it is released. HeapHammer was also tried beside many other mods: 198 on NeoForge 1.21.1, 113 on Forge 1.20.1, and 92 to 98 on 26.1.2 and 26.3.

## Updating

Replace the file and restart. Old reports and your settings stay. From a version before 1.3.1 on Fabric with LuckPerms, look at your `heaphammer.` [permissions](permissions.md) once: they start to count.
