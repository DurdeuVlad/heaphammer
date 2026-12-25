package com.dwurdy.heaphammer.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;

import java.lang.reflect.Method;
import java.util.function.IntPredicate;

/**
 * Validates operator and permission-node access for all HeapHammer commands.
 * Supports Fabric Permissions API (LuckPerms) via reflection, falling back to vanilla OP level 2.
 */
public final class CommandPermissions {

    public static final String PERM_ADMIN = "heaphammer.admin";
    public static final String PERM_USE = "heaphammer.use";
    public static final String PERM_RUN = "heaphammer.run";
    public static final String PERM_DIAGNOSTICS = "heaphammer.diagnostics";
    public static final String PERM_REPORT = "heaphammer.report";
    public static final String PERM_PLAN = "heaphammer.plan";
    public static final String PERM_STOP = "heaphammer.stop";
    public static final String PERM_CLEANUP = "heaphammer.cleanup";

    public static final int OP_LEVEL_ADMIN = 2;

    /** Entry class of fabric-permissions-api, which LuckPerms brings along on Fabric. */
    static final String PERMISSIONS_API = "me.lucko.fabric.api.permissions.v0.Permissions";

    private CommandPermissions() {}

    /**
     * Checks whether the command source has permission for a given node at OP Level 2.
     */
    public static boolean check(CommandSourceStack source, String permissionNode) {
        return check(source, permissionNode, OP_LEVEL_ADMIN);
    }

    /**
     * Checks whether the command source has permission for a given node with a custom default OP level.
     */
    public static boolean check(CommandSourceStack source, String permissionNode, int defaultLevel) {
        if (source == null) return false;
        return check(source, level -> VanillaPermissions.hasLevel(source, level), permissionNode, defaultLevel);
    }

    /**
     * Checks permission using a fallback predicate (for testability without booting a Minecraft server).
     */
    public static boolean check(IntPredicate fallbackPredicate, String permissionNode) {
        return check(null, fallbackPredicate, permissionNode, OP_LEVEL_ADMIN);
    }

    /**
     * Full permission resolution: Fabric Permissions API reflection -> fallback predicate.
     */
    public static boolean check(Object rawSource, IntPredicate fallbackPredicate, String permissionNode, int defaultLevel) {
        if (rawSource == null && fallbackPredicate == null) {
            return false;
        }

        // 1. Ask LuckPerms or another permissions mod, if one is installed
        if (rawSource != null) {
            try {
                return check(Class.forName(PERMISSIONS_API), rawSource, fallbackPredicate, permissionNode, defaultLevel);
            } catch (ClassNotFoundException | LinkageError ignored) {
                // No permissions mod, proceed to the OP level
            }
        }

        // 2. Fall back to vanilla OP level check
        return fallbackPredicate != null && fallbackPredicate.test(defaultLevel);
    }

    /**
     * A node the permissions mod knows decides, also against an operator. A node nobody set
     * falls back to the OP level.
     */
    static boolean check(Class<?> api, Object source, IntPredicate fallbackPredicate, String permissionNode, int defaultLevel) {
        Boolean admin = ask(api, source, PERM_ADMIN, boolean.class, false);
        if (Boolean.TRUE.equals(admin)) return true;
        Boolean granted = ask(api, source, permissionNode, int.class, defaultLevel);
        if (granted != null) return granted;
        return fallbackPredicate != null && fallbackPredicate.test(defaultLevel);
    }

    /**
     * Calls {@code Permissions.check(source, node, default)}. The method is found by what it
     * accepts, because its first parameter is an interface of the command source whose name
     * differs between Minecraft versions. Returns null when there is no such method.
     */
    private static Boolean ask(Class<?> api, Object source, String node, Class<?> defaultType, Object defaultValue) {
        for (Method method : api.getMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (!method.getName().equals("check") || method.getReturnType() != boolean.class || types.length != 3
                    || !types[0].isInstance(source) || types[1] != String.class || types[2] != defaultType) {
                continue;
            }
            try {
                return (Boolean) method.invoke(null, source, node, defaultValue);
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }
        return null;
    }

    /** Separate class, so the checks above load without Minecraft in the NeoForge unit tests. */
    private static final class VanillaPermissions {
        static boolean hasLevel(CommandSourceStack source, int level) {
            return source.permissions().hasPermission(new Permission.HasCommandLevel(PermissionLevel.byId(level)));
        }
    }
}
