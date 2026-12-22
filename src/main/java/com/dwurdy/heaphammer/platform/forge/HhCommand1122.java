package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.command.LegacyHeapHammerCommands;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;

/** Registers {@code /hh} on Minecraft 1.12.2 and hands every line to {@link LegacyHeapHammerCommands}. */
public class HhCommand1122 extends CommandBase {
    private final LegacyHeapHammerCommands commands;

    public HhCommand1122(LegacyHeapHammerCommands commands) {
        this.commands = commands;
    }

    @Override
    public String getName() {
        return "hh";
    }

    @Override
    public List<String> getAliases() {
        return Collections.singletonList("heaphammer");
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/hh help";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args,
                                          @Nullable BlockPos targetPos) {
        return LegacyHeapHammerCommands.complete(args);
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
        commands.execute(new ChatSender(sender), args);
    }

    private final class ChatSender implements LegacyHeapHammerCommands.Sender {
        private final ICommandSender sender;

        private ChatSender(ICommandSender sender) {
            this.sender = sender;
        }

        @Override
        public void tell(String text, char color, boolean toAdmins) {
            String[] parts = text.split("\n", 2);
            // The game shows a notification to the console even when the console itself typed the command.
            boolean shownByNotification = toAdmins && sender instanceof MinecraftServer;
            if (!shownByNotification) {
                send(text, color);
            } else if (parts.length > 1) {
                send(parts[1], color);
            }
            if (toAdmins) {
                notifyCommandListener(sender, HhCommand1122.this, 1, parts[0]);
            }
        }

        @Override
        public void fail(String text) {
            send(text, 'c');
        }

        /** One message per line: this version draws a line break inside a message as a box. */
        private void send(String text, char color) {
            for (String line : text.trim().split("\n")) {
                sender.sendMessage(new TextComponentString("\u00a7" + color + line));
            }
        }

        @Override
        public double x() {
            return sender.getPositionVector().x;
        }

        @Override
        public double z() {
            return sender.getPositionVector().z;
        }
    }
}
