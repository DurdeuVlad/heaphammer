package com.dwurdy.heaphammer.platform.neoforge;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.neoforged.fml.ModList;
import net.neoforged.fml.ModLoader;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

/**
 * On NeoForge, LuckPerms loads a player in the configuration phase of the login. Test players skip
 * that phase, because most of its tasks wait for an answer from a client. The LuckPerms task needs
 * none, so it runs here; without it LuckPerms logs two errors for every test login.
 */
final class LuckPermsLogin {
    private static final String MOD_ID = "luckperms";
    private static final String TASK_ID = "luckperms:user_login";

    private LuckPermsLogin() {
    }

    /** Starts loading the player; empty when LuckPerms is not installed. */
    static List<Future<Void>> begin(MinecraftServer server, Connection connection, GameProfile profile) {
        List<Future<Void>> work = new ArrayList<>();
        if (!ModList.get().isLoaded(MOD_ID)) return work;
        CompletableFuture<Void> finished = new CompletableFuture<>();
        ServerConfigurationPacketListenerImpl listener = new ServerConfigurationPacketListenerImpl(
                server, connection, CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void finishCurrentTask(ConfigurationTask.Type type) {
                finished.complete(null);
            }
        };
        RegisterConfigurationTasksEvent event = new RegisterConfigurationTasksEvent(listener);
        ModLoader.postEvent(event);
        for (ConfigurationTask task : event.getConfigurationTasks()) {
            if (TASK_ID.equals(task.type().id())) {
                task.start(packet -> { });
                work.add(finished);
                break;
            }
        }
        return work;
    }
}
