package com.github.kaspiandev.antipopup.e2e;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

record TestServer(Path directory, int port, Process process, String stop) implements AutoCloseable {
    private static final Path RUN = Path.of("run").toAbsolutePath();

    static TestServer paper(String version, Path plugin) throws Exception {
        Path dir = RUN.resolve("e2e/paper-" + version);
        Path config = dir.resolve("plugins/AntiPopup/config.yml");
        Files.createDirectories(config.getParent());
        Files.writeString(config, resource(plugin, "config.yml"));
        Files.writeString(dir.resolve("eula.txt"), "eula=true\n");
        int port = freePort();
        Files.writeString(dir.resolve("server.properties"), """
                server-ip=127.0.0.1
                server-port=%d
                online-mode=false
                enforce-secure-profile=false
                view-distance=2
                simulation-distance=2
                network-compression-threshold=-1
                white-list=true
                """.formatted(port));
        Files.writeString(dir.resolve("whitelist.json"), """
                [{"name":"Direct","uuid":"%s"},{"name":"Proxied","uuid":"%s"}]
                """.formatted(offlineId("Direct"), offlineId("Proxied")));
        TestServer server = start(dir, port, PaperMC.download("paper", version, RUN), System.getProperty("paper.java"), plugin, "stop");
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!Files.readAllLines(config).contains("first-run: false")) {
                if (System.nanoTime() >= deadline) throw new IOException("First-run task failed. See " + dir);
                Thread.sleep(100);
            }
            return server;
        } catch (Exception failure) {
            server.close();
            throw failure;
        }
    }

    void setChatBlocking(boolean enabled) throws Exception {
        Path config = directory.resolve("plugins/AntiPopup/config.yml");
        String key = "block-chat-reports: ";
        String original = Files.readString(config);
        if (!original.contains(key + !enabled)) throw new IOException("Unexpected chat setting in " + config);
        Files.writeString(config, original.replace(key + !enabled, key + enabled));
        Path log = directory.resolve("console.log");
        int offset = Files.readString(log).length();
        process.getOutputStream().write("antipopup reload\n".getBytes(UTF_8));
        process.getOutputStream().flush();
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!Files.readString(log).substring(offset).contains("Config has been reloaded.")) {
            if (System.nanoTime() >= deadline) throw new IOException("Reload timed out. See " + log);
            Thread.sleep(50);
        }
    }

    static TestServer velocity(TestServer paper, Path plugin) throws Exception {
        String version = PaperMC.resolve("velocity", System.getProperty("velocity"));
        Path dir = Files.createDirectories(RUN.resolve("e2e/velocity-" + version + "-" + paper.directory().getFileName()));
        Path jar = PaperMC.download("velocity", version, RUN);
        int port = freePort();
        String config = resource(jar, "default-velocity.toml")
                .replace("0.0.0.0:25565", "127.0.0.1:" + port)
                .replace("127.0.0.1:30066", "127.0.0.1:" + paper.port())
                .replace("online-mode = true", "online-mode = false")
                .replace("force-key-authentication = true", "force-key-authentication = false")
                .replace("compression-threshold = 256", "compression-threshold = -1");
        if (!config.contains("bind = \"127.0.0.1:" + port + "\"")) throw new IOException("Expected loopback bind");
        Files.writeString(dir.resolve("velocity.toml"), config);
        return start(dir, port, jar, ProcessHandle.current().info().command().orElseThrow(), plugin, "end");
    }

    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(UTF_8));
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            return socket.getLocalPort();
        }
    }

    private static String resource(Path jar, String name) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return new String(zip.getInputStream(zip.getEntry(name)).readAllBytes(), UTF_8);
        }
    }

    private static TestServer start(Path dir, int port, Path jar, String java, Path plugin, String stop) throws Exception {
        Path plugins = Files.createDirectories(dir.resolve("plugins"));
        Files.copy(plugin, plugins.resolve("AntiPopup.jar"), REPLACE_EXISTING);
        Path log = dir.resolve("console.log");
        Process child = new ProcessBuilder(java, "-Xmx2G", "-XX:ActiveProcessorCount=4", "-jar", jar.toString(), "nogui")
                .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        TestServer server = new TestServer(dir, port, child, stop);
        try {
            long deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
            while (child.isAlive() && System.nanoTime() < deadline) {
                if (Files.readString(log).contains("Done (")) return server;
                Thread.sleep(250);
            }
            throw new IOException("Server failed to start. See " + log);
        } catch (Exception failure) {
            server.close();
            throw failure;
        }
    }

    @Override
    public void close() throws Exception {
        if (!process.isAlive()) return;
        try {
            process.getOutputStream().write((stop + "\n").getBytes(UTF_8));
            process.getOutputStream().flush();
            if (!process.waitFor(30, TimeUnit.SECONDS)) throw new IOException("Shutdown timed out in " + directory);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
