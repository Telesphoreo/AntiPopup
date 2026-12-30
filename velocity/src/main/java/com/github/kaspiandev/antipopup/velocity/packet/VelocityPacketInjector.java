package com.github.kaspiandev.antipopup.velocity.packet;

import com.github.kaspiandev.antipopup.config.APConfig;
import com.github.kaspiandev.antipopup.status.StatusJson;
import com.velocitypowered.api.proxy.ProxyServer;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class VelocityPacketInjector {

    private static final String HANDLER_NAME = "antipopup";

    private final APConfig config;
    private final Object initializerHolder;
    private final Method holderSet;
    private final ChannelInitializer<Channel> originalInitializer;
    private final Method initChannelMethod;

    private final Class<?> statusResponseClass;
    private final Method statusGet;
    private final Constructor<?> statusCtor;
    private final Class<?> joinGameClass;
    private final Method joinGameSetSecure;
    private final Class<?> serverDataClass;
    private final Method serverDataSetSecure;

    private final ChannelOutboundHandlerAdapter packetHandler = new VelocityPacketHandler();

    @SuppressWarnings("unchecked")
    public VelocityPacketInjector(ProxyServer server, APConfig config) {
        this.config = config;
        try {
            Field cmField = server.getClass().getDeclaredField("cm");
            cmField.setAccessible(true);
            Object connectionManager = cmField.get(server);
            this.initializerHolder = connectionManager.getClass().getMethod("getServerChannelInitializer").invoke(connectionManager);
            Method holderGet = initializerHolder.getClass().getMethod("get");
            this.holderSet = initializerHolder.getClass().getMethod("set", ChannelInitializer.class);
            this.originalInitializer = (ChannelInitializer<Channel>) holderGet.invoke(initializerHolder);

            this.initChannelMethod = ChannelInitializer.class.getDeclaredMethod("initChannel", Channel.class);
            this.initChannelMethod.setAccessible(true);

            this.statusResponseClass = Class.forName("com.velocitypowered.proxy.protocol.packet.StatusResponsePacket");
            this.statusGet = statusResponseClass.getMethod("getStatus");
            this.statusCtor = statusResponseClass.getConstructor(CharSequence.class);

            this.joinGameClass = Class.forName("com.velocitypowered.proxy.protocol.packet.JoinGamePacket");
            this.joinGameSetSecure = joinGameClass.getMethod("setEnforcesSecureChat", boolean.class);

            this.serverDataClass = Class.forName("com.velocitypowered.proxy.protocol.packet.ServerDataPacket");
            this.serverDataSetSecure = serverDataClass.getMethod("setSecureChatEnforced", boolean.class);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to initialize Velocity packet injector", ex);
        }
    }

    public void inject() {
        try {
            ChannelInitializer<Channel> wrapped = new ChannelInitializer<>() {
                @Override
                protected void initChannel(Channel ch) throws Exception {
                    initChannelMethod.invoke(originalInitializer, ch);
                    if (ch.pipeline().get("handler") != null && ch.pipeline().get(HANDLER_NAME) == null) {
                        ch.pipeline().addBefore("handler", HANDLER_NAME, packetHandler);
                    }
                }
            };
            holderSet.invoke(initializerHolder, wrapped);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to inject Velocity channel initializer", ex);
        }
    }

    public void uninject() {
        try {
            holderSet.invoke(initializerHolder, originalInitializer);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    @ChannelHandler.Sharable
    private final class VelocityPacketHandler extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (statusResponseClass.isInstance(msg)) {
                String status = (String) statusGet.invoke(msg);
                if (status != null) {
                    msg = statusCtor.newInstance(StatusJson.addPreventsChatReports(status));
                }
            } else if (!config.isShowPopup()) {
                if (joinGameClass.isInstance(msg)) {
                    joinGameSetSecure.invoke(msg, true);
                } else if (serverDataClass.isInstance(msg)) {
                    serverDataSetSecure.invoke(msg, true);
                }
            }
            super.write(ctx, msg, promise);
        }
    }

}
