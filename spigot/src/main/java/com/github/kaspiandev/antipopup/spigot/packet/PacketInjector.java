package com.github.kaspiandev.antipopup.spigot.packet;

import com.github.kaspiandev.antipopup.config.APConfig;
import com.github.kaspiandev.antipopup.status.StatusJson;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import org.bukkit.Bukkit;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PacketInjector {

    private static final String SERVER_HANDLER = "antipopup_server";
    private static final String CHILD_INIT = "antipopup_init";
    private static final String PACKET_HANDLER = "antipopup_packet";
    private static final String STATUS_HANDLER = "antipopup_status";

    private final APConfig config;
    private final Logger logger;
    private final NmsBridge nms;
    private final List<Channel> serverChannels = new ArrayList<>();
    private final ChannelInboundHandlerAdapter serverChannelHandler = new ServerChannelHandler();

    public PacketInjector(APConfig config, Logger logger) {
        this.config = config;
        this.logger = logger;
        this.nms = new NmsBridge();
    }

    public void inject() {
        List<ChannelFuture> channels = nms.serverChannels();
        synchronized (channels) {
            for (ChannelFuture future : channels) {
                Channel serverChannel = future.channel();
                if (serverChannel.pipeline().get(SERVER_HANDLER) == null) {
                    serverChannel.pipeline().addFirst(SERVER_HANDLER, serverChannelHandler);
                    serverChannels.add(serverChannel);
                }
            }
        }
        for (Channel channel : nms.activeChannels()) {
            if (channel != null && channel.isActive()) {
                channel.eventLoop().execute(() -> injectChannel(channel));
            }
        }
    }

    public void uninject() {
        for (Channel serverChannel : serverChannels) {
            removeHandler(serverChannel, SERVER_HANDLER);
        }
        serverChannels.clear();
        for (Channel channel : nms.activeChannels()) {
            if (channel != null) {
                channel.eventLoop().execute(() -> {
                    removeHandler(channel, PACKET_HANDLER);
                    removeHandler(channel, STATUS_HANDLER);
                });
            }
        }
    }

    private void injectChannel(Channel channel) {
        if (channel.pipeline().get(PACKET_HANDLER) != null) return;
        if (channel.pipeline().get("packet_handler") == null) return;

        boolean[] pendingStatus = new boolean[1];
        if (channel.pipeline().get("prepender") != null && channel.pipeline().get(STATUS_HANDLER) == null) {
            channel.pipeline().addAfter("prepender", STATUS_HANDLER, new StatusRewriteHandler(pendingStatus));
        }
        channel.pipeline().addBefore("packet_handler", PACKET_HANDLER, new PacketHandler(pendingStatus));
    }

    private static void removeHandler(Channel channel, String name) {
        try {
            if (channel.pipeline().get(name) != null) {
                channel.pipeline().remove(name);
            }
        } catch (NoSuchElementException ignored) {
        }
    }

    @ChannelHandler.Sharable
    private final class ServerChannelHandler extends ChannelInboundHandlerAdapter {
        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (msg instanceof Channel child) {
                child.pipeline().addFirst(CHILD_INIT, new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRegistered(ChannelHandlerContext childCtx) throws Exception {
                        childCtx.pipeline().addLast(new ChannelInitializer<Channel>() {
                            @Override
                            protected void initChannel(Channel ch) {
                                injectChannel(ch);
                            }
                        });
                        childCtx.pipeline().remove(this);
                        super.channelRegistered(childCtx);
                    }
                });
            }
            super.channelRead(ctx, msg);
        }
    }

    private final class PacketHandler extends ChannelDuplexHandler {
        private final boolean[] pendingStatus;

        private PacketHandler(boolean[] pendingStatus) {
            this.pendingStatus = pendingStatus;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
            if (nms.isChatSessionUpdate(msg)) {
                return;
            }
            super.channelRead(ctx, msg);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (nms.isStatusResponse(msg)) {
                pendingStatus[0] = true;
                try {
                    super.write(ctx, msg, promise);
                } finally {
                    pendingStatus[0] = false;
                }
                return;
            }
            if (nms.isLogin(msg) && !config.isShowPopup()) {
                msg = nms.withEnforcesSecureChat(msg);
            } else if (nms.isPlayerChat(msg)
                    && config.isBlockChatReports()
                    && !config.isExperimentalMode()) {
                msg = nms.toSystemChat(msg);
            }
            super.write(ctx, msg, promise);
        }
    }

    private final class StatusRewriteHandler extends ChannelOutboundHandlerAdapter {
        private final boolean[] pendingStatus;

        private StatusRewriteHandler(boolean[] pendingStatus) {
            this.pendingStatus = pendingStatus;
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (pendingStatus[0] && msg instanceof ByteBuf buf) {
                pendingStatus[0] = false;
                int readerIndex = buf.readerIndex();
                try {
                    int packetId = readVarInt(buf);
                    int jsonLength = readVarInt(buf);
                    if (jsonLength >= 0 && buf.readableBytes() >= jsonLength) {
                        byte[] raw = new byte[jsonLength];
                        buf.readBytes(raw);
                        String updated = StatusJson.addPreventsChatReports(new String(raw, StandardCharsets.UTF_8));
                        byte[] updatedBytes = updated.getBytes(StandardCharsets.UTF_8);

                        ByteBuf out = ctx.alloc().buffer(10 + updatedBytes.length);
                        writeVarInt(out, packetId);
                        writeVarInt(out, updatedBytes.length);
                        out.writeBytes(updatedBytes);
                        buf.release();
                        super.write(ctx, out, promise);
                        return;
                    }
                    buf.readerIndex(readerIndex);
                } catch (Exception ex) {
                    buf.readerIndex(readerIndex);
                    logger.log(Level.WARNING, "Failed to rewrite status response JSON", ex);
                }
            }
            super.write(ctx, msg, promise);
        }
    }

    private static int readVarInt(ByteBuf buf) {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int next = buf.readByte() & 0xFF;
            value |= (next & 0x7F) << shift;
            if ((next & 0x80) == 0) return value;
        }
        throw new IllegalArgumentException("VarInt too big");
    }

    private static void writeVarInt(ByteBuf buf, int value) {
        while ((value & ~0x7F) != 0) {
            buf.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        buf.writeByte(value);
    }

    private static final class NmsBridge {
        private final Object connectionListener;
        private final Field channelsField;
        private final Method getConnections;
        private final Field connectionChannelField;

        private final Class<?> statusResponseClass;
        private final Class<?> chatSessionUpdateClass;
        private final Class<?> loginClass;
        private final Class<?> playerChatClass;

        private final Constructor<?> loginConstructor;
        private final Method[] loginAccessors;
        private final int enforcesSecureChatIndex;

        private final Method playerChatUnsignedContent;
        private final Method playerChatBody;
        private final Method playerChatType;
        private final Method packedBodyContent;
        private final Method componentLiteral;
        private final Method chatTypeDecorate;
        private final Constructor<?> systemChatConstructor;

        private NmsBridge() {
            try {
                Object mcServer = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
                this.connectionListener = mcServer.getClass().getMethod("getConnection").invoke(mcServer);
                this.channelsField = connectionListener.getClass().getDeclaredField("channels");
                this.channelsField.setAccessible(true);
                this.getConnections = connectionListener.getClass().getMethod("getConnections");
                this.connectionChannelField = Class.forName("net.minecraft.network.Connection").getDeclaredField("channel");
                this.connectionChannelField.setAccessible(true);

                this.statusResponseClass = Class.forName("net.minecraft.network.protocol.status.ClientboundStatusResponsePacket");
                this.chatSessionUpdateClass = Class.forName("net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket");
                this.loginClass = Class.forName("net.minecraft.network.protocol.game.ClientboundLoginPacket");
                this.playerChatClass = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerChatPacket");

                RecordComponent[] components = loginClass.getRecordComponents();
                if (components == null) {
                    throw new IllegalStateException("ClientboundLoginPacket is not a record");
                }
                Class<?>[] paramTypes = new Class<?>[components.length];
                this.loginAccessors = new Method[components.length];
                int secureIdx = -1;
                for (int i = 0; i < components.length; i++) {
                    paramTypes[i] = components[i].getType();
                    this.loginAccessors[i] = components[i].getAccessor();
                    if ("enforcesSecureChat".equals(components[i].getName())) {
                        secureIdx = i;
                    }
                }
                if (secureIdx == -1) {
                    throw new IllegalStateException("ClientboundLoginPacket has no enforcesSecureChat component");
                }
                this.enforcesSecureChatIndex = secureIdx;
                this.loginConstructor = loginClass.getDeclaredConstructor(paramTypes);

                Class<?> componentClass = Class.forName("net.minecraft.network.chat.Component");
                Class<?> chatTypeBoundClass = Class.forName("net.minecraft.network.chat.ChatType$Bound");
                Class<?> packedBodyClass = Class.forName("net.minecraft.network.chat.SignedMessageBody$Packed");
                Class<?> systemChatClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSystemChatPacket");

                this.playerChatUnsignedContent = playerChatClass.getMethod("unsignedContent");
                this.playerChatBody = playerChatClass.getMethod("body");
                this.playerChatType = playerChatClass.getMethod("chatType");
                this.packedBodyContent = packedBodyClass.getMethod("content");
                this.componentLiteral = componentClass.getMethod("literal", String.class);
                this.chatTypeDecorate = chatTypeBoundClass.getMethod("decorate", componentClass);
                this.systemChatConstructor = systemChatClass.getConstructor(componentClass, boolean.class);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(
                        "AntiPopup requires an unobfuscated Mojang-mapped server (Minecraft 26.1+ or Paper 1.20.5+).", ex);
            }
        }

        @SuppressWarnings("unchecked")
        List<ChannelFuture> serverChannels() {
            try {
                return (List<ChannelFuture>) channelsField.get(connectionListener);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Could not access server Netty channels", ex);
            }
        }

        List<Channel> activeChannels() {
            try {
                List<?> connections = (List<?>) getConnections.invoke(connectionListener);
                List<Channel> result = new ArrayList<>();
                synchronized (connections) {
                    for (Object conn : connections) {
                        Channel channel = (Channel) connectionChannelField.get(conn);
                        if (channel != null) result.add(channel);
                    }
                }
                return result;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Could not read active connections", ex);
            }
        }

        boolean isStatusResponse(Object packet) {
            return statusResponseClass.isInstance(packet);
        }

        boolean isChatSessionUpdate(Object packet) {
            return chatSessionUpdateClass.isInstance(packet);
        }

        boolean isLogin(Object packet) {
            return loginClass.isInstance(packet);
        }

        boolean isPlayerChat(Object packet) {
            return playerChatClass.isInstance(packet);
        }

        Object withEnforcesSecureChat(Object packet) throws ReflectiveOperationException {
            if ((boolean) loginAccessors[enforcesSecureChatIndex].invoke(packet)) {
                return packet;
            }
            Object[] args = new Object[loginAccessors.length];
            for (int i = 0; i < loginAccessors.length; i++) {
                args[i] = i == enforcesSecureChatIndex ? Boolean.TRUE : loginAccessors[i].invoke(packet);
            }
            return loginConstructor.newInstance(args);
        }

        Object toSystemChat(Object packet) throws ReflectiveOperationException {
            Object content = playerChatUnsignedContent.invoke(packet);
            if (content instanceof Optional<?> optional) {
                content = optional.orElse(null);
            }
            if (content == null) {
                Object body = playerChatBody.invoke(packet);
                String plain = (String) packedBodyContent.invoke(body);
                content = componentLiteral.invoke(null, plain);
            }
            Object chatType = playerChatType.invoke(packet);
            Object decorated = chatTypeDecorate.invoke(chatType, content);
            return systemChatConstructor.newInstance(decorated, false);
        }
    }

}
