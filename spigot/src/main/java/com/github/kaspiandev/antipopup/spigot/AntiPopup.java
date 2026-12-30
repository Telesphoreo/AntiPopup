package com.github.kaspiandev.antipopup.spigot;

import com.github.kaspiandev.antipopup.config.APConfig;
import com.github.kaspiandev.antipopup.log.LogFilter;
import com.github.kaspiandev.antipopup.message.ConsoleMessages;
import com.github.kaspiandev.antipopup.spigot.api.Api;
import com.github.kaspiandev.antipopup.spigot.listeners.ChatListener;
import com.github.kaspiandev.antipopup.spigot.packet.PacketInjector;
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
    private PacketInjector packetInjector;

    public static File getPropertiesFile() {
        return propertiesFile;
    }

    public static AntiPopup getInstance() {
        return instance;
    }

    @Override
    public void onLoad() {
        instance = this;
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
        propertiesFile = new File(Bukkit.getWorldContainer().getParentFile(), config.getPropertiesLocation());

        Metrics metrics = new Metrics(this, 16308);
        metrics.addCustomChart(new SimplePie("runs_viaversion",
                () -> Bukkit.getPluginManager().isPluginEnabled("ViaVersion") ? "Yes" : "No"));

        if (config.isClickableUrls()) {
            getServer().getPluginManager().registerEvents(new ChatListener(), this);
            getLogger().info("Enabled URL support.");
        }

        packetInjector = new PacketInjector(config, getLogger());
        packetInjector.inject();
        getLogger().info("Injected packet handler.");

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

    public void uninjectPackets() {
        if (packetInjector != null) {
            packetInjector.uninject();
        }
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
        uninjectPackets();
        getLogger().info("Removed packet handler.");
    }

}
