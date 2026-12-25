package com.dwurdy.heaphammer.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.*;

class CommandPermissionsTest {

    @Test
    @DisplayName("CommandPermissions grants access when fallback OP level check passes")
    void testOpPermissionPass() {
        IntPredicate opSource = level -> level <= 2;

        assertTrue(CommandPermissions.check(null, opSource, CommandPermissions.PERM_RUN, 2));
        assertTrue(CommandPermissions.check(null, opSource, CommandPermissions.PERM_ADMIN, 2));
        assertTrue(CommandPermissions.check(null, opSource, CommandPermissions.PERM_USE, 2));
    }

    @Test
    @DisplayName("CommandPermissions denies access when fallback OP level check fails")
    void testOpPermissionFail() {
        IntPredicate nonOpSource = level -> level <= 0;

        assertFalse(CommandPermissions.check(null, nonOpSource, CommandPermissions.PERM_RUN, 2));
        assertFalse(CommandPermissions.check(null, nonOpSource, CommandPermissions.PERM_ADMIN, 2));
        assertFalse(CommandPermissions.check(null, nonOpSource, CommandPermissions.PERM_USE, 2));
    }

    @Test
    @DisplayName("CommandPermissions denies access when source or predicate is null")
    void testNullSource() {
        assertFalse(CommandPermissions.check(null, (IntPredicate) null, CommandPermissions.PERM_RUN, 2));
        assertFalse(CommandPermissions.check(new Object(), null, CommandPermissions.PERM_RUN, 2));
    }

    @Test
    @DisplayName("Permission nodes conform to canonical heaphammer.* namespace")
    void testPermissionNodes() {
        assertEquals("heaphammer.admin", CommandPermissions.PERM_ADMIN);
        assertEquals("heaphammer.use", CommandPermissions.PERM_USE);
        assertEquals("heaphammer.run", CommandPermissions.PERM_RUN);
        assertEquals("heaphammer.diagnostics", CommandPermissions.PERM_DIAGNOSTICS);
        assertEquals("heaphammer.report", CommandPermissions.PERM_REPORT);
        assertEquals("heaphammer.plan", CommandPermissions.PERM_PLAN);
        assertEquals("heaphammer.stop", CommandPermissions.PERM_STOP);
        assertEquals("heaphammer.cleanup", CommandPermissions.PERM_CLEANUP);
    }

    @Test
    @DisplayName("A permissions mod decides over the OP level")
    void testPermissionsMod() {
        FakePermissions.op = false;
        FakePermissions.granted = Map.of("heaphammer.run", true, "heaphammer.stop", false);
        IntPredicate op = level -> true;
        IntPredicate notOp = level -> false;

        assertTrue(CommandPermissions.check(FakePermissions.class, "source", notOp, CommandPermissions.PERM_RUN, 2));
        assertFalse(CommandPermissions.check(FakePermissions.class, "source", notOp, CommandPermissions.PERM_PLAN, 2));
        FakePermissions.op = true;
        assertFalse(CommandPermissions.check(FakePermissions.class, "source", op, CommandPermissions.PERM_STOP, 2));
        assertTrue(CommandPermissions.check(FakePermissions.class, "source", op, CommandPermissions.PERM_PLAN, 2),
                "a node nobody set falls back to the OP level");

        FakePermissions.op = false;
        FakePermissions.granted = Map.of("heaphammer.admin", true);
        assertTrue(CommandPermissions.check(FakePermissions.class, "source", notOp, CommandPermissions.PERM_STOP, 2));
    }

    @Test
    @DisplayName("The permissions mod is looked up by the class name it really has")
    void testPermissionsModName() {
        assertEquals("me.lucko.fabric.api.permissions.v0.Permissions", CommandPermissions.PERMISSIONS_API);
    }

    /** Same shape as fabric-permissions-api: the source parameter is an interface, not the source's own class. */
    public static final class FakePermissions {
        static Map<String, Boolean> granted = Map.of();
        static boolean op;

        public static boolean check(CharSequence source, String node, boolean defaultValue) {
            return granted.getOrDefault(node, defaultValue);
        }

        public static boolean check(CharSequence source, String node, int defaultLevel) {
            return granted.getOrDefault(node, op);
        }

        public static boolean check(Integer other, String node, int defaultLevel) {
            throw new AssertionError("wrong overload");
        }
    }
}
