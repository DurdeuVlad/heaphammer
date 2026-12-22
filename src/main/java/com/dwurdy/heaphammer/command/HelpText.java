package com.dwurdy.heaphammer.command;

/**
 * Text of {@code /hh help}. Pure Java so a unit test can check it lists every registered
 * command: in 1.2.1 the help left out {@code report diff}, {@code diagnostics histogram}
 * and {@code config show}, among others.
 */
public final class HelpText {

    private HelpText() {
    }

    public static String overview() {
        return String.join("\n",
                "--- HeapHammer Commands ---",
                "Workloads (chunks use chunk coordinates; entities, blockentities and players use blocks):",
                "/hh plan|run chunks [flags]       - Chunk ticket churn; --radius=N --strategy=spiral|ring|random_walk|hotspot_churn|grid_sweep",
                "/hh plan|run entities [flags]     - Mob churn at ground level; --center=X,Z --radius=N --profile=persistent|unticked_ring",
                "/hh plan|run blockentities [flags] - Block entity place/remove grid on the surface; --center=X,Z",
                "/hh plan|run players [flags]      - Real player lifecycle; --logins-per-cycle=N --cohort=true --actions=join,lookat,quit",
                "Common flags: --iterations=N --batch=N --hold=TICKS --settle=TICKS --warmup=N --seed=N --dimension=ID --explicit-gc=false",
                "Target one mod: --include-mod=ID[,ID] or --exclude-mod=ID[,ID] (entities, blockentities)",
                "/hh scenario list|describe <type> - Explain each workload",
                "/hh replay <run-id|last>          - Replay exact resolved operations",
                "/hh rerun <run-id|last>           - Rerun from original spec & seed",
                "Control:",
                "/hh status                        - Show active experiment progress",
                "/hh stop (abort, cancel)          - Abort and remove all test chunks, entities and blocks",
                "/hh cleanup                       - Purge leftover tickets, test entities and test blocks",
                "/hh checkpoint [--diagnostics]    - Record a manual heap checkpoint",
                "Reports:",
                "/hh report list|show <id|last>    - Inspect previous test reports",
                "/hh report export <id|last>       - Print a report (same as show)",
                "/hh report diff <run-a> <run-b>   - Compare two runs (same as /hh compare)",
                "/hh compare <run-a> <run-b>       - Compare two evidence-backed reports",
                "Diagnostics:",
                "/hh diagnostics histogram         - Top 10 JVM classes (instances, MB)",
                "/hh diagnostics heapdump          - Write a heap dump",
                "/hh diagnostics jfr start|stop|dump - Java Flight Recorder control",
                "Server:",
                "/hh doctor                        - Check server health & safety",
                "/hh metrics                       - Display instant JVM/world metrics",
                "/hh capabilities                  - Show supported and unsupported platform features",
                "/hh inspect mods                  - List installed mods and the modpack hash",
                "/hh config show|reload            - Show or reload config/heaphammer.json limits",
                "/hh adapters list                 - List external workload adapters",
                "/hh fixture <mode> [sizeMb]|reset - Synthetic leak fixture (testing only)",
                "/hh version                       - Show the HeapHammer version");
    }
}
