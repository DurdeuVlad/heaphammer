# HeapHammer 1.3.1

HeapHammer now runs on **Minecraft 26.1.2 and 26.3**, on Fabric and NeoForge. The commands, the tests and the reports are the same as on 1.21.1.

| Minecraft | Fabric | NeoForge | Java |
| --- | --- | --- | --- |
| 26.3 | Fabric Loader 0.19.3 or newer, with Fabric API | 26.3.0.1-beta or newer | 25 |
| 26.1.2 | Fabric Loader 0.18.4 or newer, with Fabric API | 26.1.2.0-beta or newer | 25 |

## Fixed on every Minecraft version
- **A clean server could be reported as SUSPICIOUS by the login test**, because Minecraft keeps the players of one earlier moment in a spare list until it needs the list again. Objects that stay the same number and only change places are no longer called a leak.
- **The world storage figures in a report always showed zero saved mobs**, because the scan looked in a folder that Minecraft does not use.
- **A run could start in a dimension that had already gone to sleep**, so its first mobs and block entities stood still. The dimension is now woken when the run starts.

## Fixed on Fabric
- **LuckPerms permissions did nothing.** Only operators could use `/hh`; players with a `heaphammer.*` permission were refused. A permission that is set also decides for operators now, so an operator can be denied `/hh`.
- **Players who may use `/hh` through a permission but are not operators never saw the verdict.** It now goes to the chat of everyone who may use the command.

## Compatibility

Safe upgrade: saved reports and configuration keep working. If you use LuckPerms on Fabric, look at your `heaphammer.*` permissions once before you update, because they start to count.

## Tested with

All four new jars ran every test on a real dedicated server, on the oldest and on the newest loader build they support, and caught every leaking test mod. They also ran beside 92 to 98 popular mods. There the login test found two real leaks in installed mods that kept every player who logged in. Without those mods the leak is gone.
