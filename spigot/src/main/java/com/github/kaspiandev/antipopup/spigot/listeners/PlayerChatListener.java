package com.github.kaspiandev.antipopup.spigot.listeners;

import com.github.kaspiandev.antipopup.config.APConfig;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.chat.ChatType;
import com.github.retrooper.packetevents.protocol.chat.message.ChatMessage;
import com.github.retrooper.packetevents.protocol.chat.message.ChatMessage_v1_19_1;
import com.github.retrooper.packetevents.protocol.chat.message.ChatMessage_v1_19_3;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChatMessage;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage;
import net.kyori.adventure.text.Component;

public final class PlayerChatListener implements PacketListener {

    private final APConfig config;

    public PlayerChatListener(APConfig config) {
        this.config = config;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.CHAT_MESSAGE || event.isCancelled()
                || !config.isBlockChatReports() || config.isExperimentalMode()) {
            return;
        }

        ChatMessage message = new WrapperPlayServerChatMessage(event).getMessage();
        ChatType.Bound type;
        Component content;
        if (message instanceof ChatMessage_v1_19_3 chat) {
            type = chat.getChatFormatting();
            content = chat.getUnsignedChatContent().orElseGet(chat::getChatContent);
        } else if (message instanceof ChatMessage_v1_19_1 chat) {
            type = chat.getChatFormatting();
            content = chat.getUnsignedChatContent();
            if (content == null) content = chat.getChatContent();
            if (content == null) content = Component.text(chat.getPlainContent());
        } else {
            // Older protocols also use CHAT_MESSAGE for ordinary system messages.
            return;
        }

        Component decorated = type.getType().getChatDecoration().decorate(content, type);
        event.setCancelled(true);
        event.getUser().sendPacket(new WrapperPlayServerSystemChatMessage(false, decorated));
    }
}
