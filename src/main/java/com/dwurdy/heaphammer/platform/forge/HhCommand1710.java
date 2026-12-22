package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.command.LegacyHeapHammerCommands;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;

import java.util.Collections;
import java.util.List;

/** Registers {@code /hh} on Minecraft 1.7.10 and hands every line to {@link LegacyHeapHammerCommands}. */
public class HhCommand1710 extends CommandBase {
    private final LegacyHeapHammerCommands commands;

    public HhCommand1710(LegacyHeapHammerCommands commands) {
        this.commands = commands;
    }

    @Override
    public String getCommandName() {
        return "hh";
    }

    @Override
    public List<String> getCommandAliases() {
        return Collections.singletonList("heaphammer");
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/hh help";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args) {
        return LegacyHeapHammerCommands.complete(args);
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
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
                func_152374_a(sender, HhCommand1710.this, 1, parts[0]);
            }
        }

        @Override
        public void fail(String text) {
            send(text, 'c');
        }

        /** One message per line: this version draws a line break inside a message as a box. */
        private void send(String text, char color) {
            for (String line : text.trim().split("\n")) {
                ChatComponentText message = new ChatComponentText(line);
                message.getChatStyle().setColor(format(color));
                sender.addChatMessage(message);
            }
        }

        /** As a style and not as a code in the text, because the console of this version prints such codes. */
        private EnumChatFormatting format(char code) {
            for (EnumChatFormatting format : EnumChatFormatting.values()) {
                if (format.getFormattingCode() == code) return format;
            }
            return EnumChatFormatting.WHITE;
        }

        @Override
        public double x() {
            return sender.getPlayerCoordinates().posX;
        }

        @Override
        public double z() {
            return sender.getPlayerCoordinates().posZ;
        }
    }
}
