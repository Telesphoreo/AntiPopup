package com.github.kaspiandev.antipopup.spigot;

import com.github.kaspiandev.antipopup.config.APConfig;
import com.github.kaspiandev.antipopup.listener.PacketEventsListener;
import com.github.kaspiandev.antipopup.log.LogFilter;
import com.github.kaspiandev.antipopup.message.ConsoleMessages;
import com.github.kaspiandev.antipopup.spigot.api.Api;
import com.github.kaspiandev.antipopup.spigot.hook.HookManager;
import com.github.kaspiandev.antipopup.spigot.hook.viaversion.ViaVersionHook;
import com.github.kaspiandev.antipopup.spigot.hook.viaversion.Via_1_19_to_1_19_1;
import com.github.kaspiandev.antipopup.spigot.hook.viaversion.Via_1_20_4_to_1_20_5;
import com.github.kaspiandev.antipopup.spigot.listeners.ChatListener;
import com.github.kaspiandev.antipopup.spigot.listeners.PlayerChatListener;
import com.github.kaspiandev.antipopup.spigot.platform.SpigotPlatform;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder;
import org.apache.logging.log4j.LogManager;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Objects;
import java.util.Properties;

public final class AntiPopup extends JavaPlugin {

    private static AntiPopup instance;
    private static File propertiesFile;
    private static APConfig config;

    public static File getPropertiesFile() {
        return propertiesFile;
    }

    public static AntiPopup getInstance() {
        return instance;
    }

    @Override
    public void onLoad() {
        instance = this;
        PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this));
        PacketEvents.getAPI().getSettings().debug(false).checkForUpdates(false);
        PacketEvents.getAPI().load();
        getLogger().info("Loaded PacketEvents.");
    }

    @Override
    public void onEnable() {
        try {
            config = new APConfig(getDataFolder(), this.getClassLoader());
            getLogger().info("Config enabled.");
        } catch (IOException ex) {
            getLogger().warning("Config file could not be initialized.");
            throw new RuntimeException(ex);
        }
        SpigotPlatform spigotPlatform = new SpigotPlatform(config);
        propertiesFile = new File(Bukkit.getWorldContainer().getParentFile(), config.getPropertiesLocation());

        Metrics metrics = new Metrics(this, 16308);
        metrics.addCustomChart(new SimplePie("runs_viaversion",
                () -> Bukkit.getPluginManager().isPluginEnabled("ViaVersion") ? "Yes" : "No"));

        ServerManager serverManager = PacketEvents.getAPI().getServerManager();

        HookManager hookManager = new HookManager();
        ViaVersionHook viaVersionHook = new ViaVersionHook();
        viaVersionHook.addModifier(Via_1_19_to_1_19_1.class);
        viaVersionHook.addModifier(Via_1_20_4_to_1_20_5.class);
        hookManager.addHook(viaVersionHook);
        hookManager.load();

        if (config.isClickableUrls()) {
            getServer().getPluginManager().registerEvents(new ChatListener(), this);
            getLogger().info("Enabled URL support.");
        }

        PacketEvents.getAPI().getEventManager().registerListener(new PacketEventsListener(spigotPlatform), PacketListenerPriority.LOW);
        PacketEvents.getAPI().getEventManager().registerListener(new PlayerChatListener(config), PacketListenerPriority.HIGH);
        PacketEvents.getAPI().init();
        getLogger().info("Initiated PacketEvents.");

        if (config.isBlockChatReports()
                && serverManager.getVersion().isOlderThan(ServerVersion.V_1_19_1)) {
            config.setBlockChatReports(false);
            ConsoleMessages.log(ConsoleMessages.BLOCKING_REPORTS_UNSUPPORTED, getLogger()::severe);
            throw new IllegalStateException("Blocking chat reports was enabled but your server version isn't supported!");
        }

        Objects.requireNonNull(this.getCommand("antipopup")).setExecutor(new CommandRegister(config));
        getLogger().info("Commands registered.");

        if (config.isFilterNotSecure()) {
            ((org.apache.logging.log4j.core.Logger) LogManager.getRootLogger()).addFilter(new LogFilter());
            getLogger().info("Logger filter enabled.");
        }

        runLater(5, () -> {
            if (config.isAutoSetup()) Api.setupAntiPopup(100, true);
            if (config.isFirstRun()) {
                try (FileInputStream in = new FileInputStream(propertiesFile)) {
                    Properties props = new Properties();
                    props.load(in);
                    if (Boolean.parseBoolean(props.getProperty("enforce-secure-profile"))) {
                        ConsoleMessages.log(ConsoleMessages.ASK_SETUP, getLogger()::warning);
                    }
                    config.setFirstRun(false);
                    config.save();
                } catch (IOException ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    public void runLater(long ticks, Runnable task) {
        try {
            Bukkit.class.getMethod("getGlobalRegionScheduler");
        } catch (NoSuchMethodException legacyServer) {
            Bukkit.getScheduler().runTaskLater(this, task, ticks);
            return;
        }
        GlobalTasks.schedule(this, ticks, task);
    }

    // Keep Paper scheduler types out of the plugin class on Spigot.
    private static final class GlobalTasks {
        static void schedule(AntiPopup plugin, long ticks, Runnable task) {
            Bukkit.getGlobalRegionScheduler().runDelayed(plugin, ignored -> task.run(), ticks);
        }
    }

    @Override
    public void onDisable() {
        PacketEvents.getAPI().terminate();
        getLogger().info("Disabled PacketEvents.");
    }

}
