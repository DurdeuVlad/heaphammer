# HeapHammer 1.2.3

HeapHammer 1.2.3 fixes a startup crash on Fabric 1.16.5, 1.18.2 and 1.20.1 servers running Java 17.

## Fixes

- **Fabric 1.16.5, 1.18.2 and 1.20.1 crashed on Java 17** with `Error parsing or using Mixin config heaphammer.mixins.json`. The jars target Java 17, but their mixin configs asked for Java 21, which Mixin refuses on a Java 17 JVM. They now ask for Java 17, so these versions start on Java 17 and 21, including in the CurseForge app (which launches 1.18.2 and 1.20.1 with Java 17). A CI job now boots each release jar on a plain Fabric server on Java 17 and 21.

## Compatibility

Safe upgrade on every supported target. Only the Fabric 1.16.5, 1.18.2 and 1.20.1 jars change in behavior; the other jars are rebuilt with the new version number.
