package com.dwurdy.heaphammer.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class HelpTextTest {

    @Test
    @DisplayName("/hh help lists the commands 1.2.1 left out")
    void testHelpListsPreviouslyMissingCommands() {
        String help = HelpText.overview();
        for (String expected : new String[]{
                "/hh report diff",
                "/hh diagnostics histogram",
                "/hh config show",
                "/hh plan|run blockentities",
                "/hh diagnostics heapdump",
                "/hh diagnostics jfr",
                "/hh report export",
                "/hh scenario list",
                "/hh adapters list",
                "/hh checkpoint",
                "/hh inspect mods",
                "/hh version",
                "--center=X,Z"}) {
            assertTrue(help.contains(expected), "help is missing: " + expected);
        }
    }

    @Test
    @DisplayName("Every top-level /hh command registered in HeapHammerCommands appears in /hh help")
    void testHelpCoversEveryRegisteredTopLevelCommand() throws IOException {
        // Tests run from the repo root and from loaders/<loader>/ (nested builds), so walk up.
        Path relative = Path.of("src/main/java/com/dwurdy/heaphammer/command/HeapHammerCommands.java");
        Path source = null;
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.exists(dir.resolve(relative))) {
                source = dir.resolve(relative);
                break;
            }
        }
        assertNotNull(source, "HeapHammerCommands.java not found above " + Path.of("").toAbsolutePath());
        String code = Files.readString(source);

        // Direct root.then(Commands.literal("x")...) registrations and builders assigned from
        // Commands.literal("x") that are later attached with root.then(x).
        Set<String> topLevel = new LinkedHashSet<>();
        Matcher direct = Pattern.compile("root\\.then\\(Commands\\.literal\\(\"([a-z-]+)\"\\)").matcher(code);
        while (direct.find()) {
            topLevel.add(direct.group(1));
        }
        Matcher assigned = Pattern.compile("var (\\w+) = Commands\\.literal\\(\"([a-z-]+)\"\\)").matcher(code);
        while (assigned.find()) {
            if (code.contains("root.then(" + assigned.group(1) + ")")) {
                topLevel.add(assigned.group(2));
            }
        }
        assertTrue(topLevel.size() >= 20, "Expected the full command tree, found " + topLevel);

        String help = HelpText.overview();
        for (String command : topLevel) {
            boolean listed = help.contains("/hh " + command)
                    || command.equals("help")
                    || help.contains("/hh plan|run")   && (command.equals("plan") || command.equals("run"))
                    || help.contains("(abort, cancel)") && (command.equals("abort") || command.equals("cancel"));
            assertTrue(listed, "/hh help does not mention /hh " + command);
        }
    }
}
