package com.github.kaspiandev.antipopup.e2e;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;

record Protocol(int version, JsonObject packets) {
    private static final String DATA = "https://raw.githubusercontent.com/PrismarineJS/minecraft-data/master/data/";

    static Protocol load(Path paper, String minecraft) throws Exception {
        Path vanilla = paper.resolve("cache/mojang_" + minecraft + ".jar");
        int id;
        try (ZipFile jar = new ZipFile(vanilla.toFile());
             var reader = new InputStreamReader(jar.getInputStream(jar.getEntry("version.json")), UTF_8)) {
            id = JsonParser.parseReader(reader).getAsJsonObject().get("protocol_version").getAsInt();
        }
        if (id < 760) throw new IllegalArgumentException("Chat blocking needs Minecraft 1.19.1 or later");

        Path work = Files.createDirectories(paper.resolve("protocol-" + id));
        Path report = work.resolve("generated/reports/packets.json");
        Path data = work.resolve("protocol.json");
        if (!Files.exists(report) && !Files.exists(data)) {
            if (id > 766) generateReports(vanilla, work);
            if (!Files.exists(report)) {
                JsonObject schema = fetchProtocol(minecraft, id);
                Files.writeString(data, schema.toString());
            }
        }
        boolean generated = Files.exists(report);
        Path source = generated ? report : data;
        System.out.println("Protocol " + id + " from " + source);
        JsonObject schema = JsonParser.parseString(Files.readString(source)).getAsJsonObject();
        return new Protocol(id, generated ? schema : normalize(schema));
    }

    private static void generateReports(Path vanilla, Path work) throws Exception {
        Path log = work.resolve("generator.log");
        Process generator = new ProcessBuilder(System.getProperty("paper.java"), "-Xmx1G",
                "-DbundlerMainClass=net.minecraft.data.Main", "-jar", vanilla.toString(), "--reports")
                .directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if (!generator.waitFor(120, TimeUnit.SECONDS) || generator.exitValue() != 0)
                throw new IOException("Could not generate packet IDs. See " + log);
        } finally {
            if (generator.isAlive()) generator.destroyForcibly().waitFor();
        }
    }

    // Older Mojang generators omit packets.json. Resolve the exact network protocol in minecraft-data.
    private static JsonObject fetchProtocol(String minecraft, int id) throws Exception {
        JsonObject paths = PaperMC.json(DATA + "dataPaths.json").getAsJsonObject().getAsJsonObject("pc");
        JsonObject entry = paths.getAsJsonObject(minecraft);
        if (entry == null) {
            for (JsonElement release : PaperMC.json(DATA + "pc/common/protocolVersions.json").getAsJsonArray()) {
                JsonObject candidate = release.getAsJsonObject();
                if (candidate.get("version").getAsInt() != id) continue;
                entry = paths.getAsJsonObject(candidate.get("minecraftVersion").getAsString());
                if (entry != null) break;
            }
        }
        if (entry == null) throw new IOException("No packet definitions for Minecraft " + minecraft + " protocol " + id);
        return PaperMC.json(DATA + entry.get("protocol").getAsString() + "/protocol.json").getAsJsonObject();
    }

    private static JsonObject normalize(JsonObject schema) {
        Map<String, String> aliases = Map.ofEntries(
                Map.entry("set_protocol", "intention"), Map.entry("ping_start", "status_request"),
                Map.entry("server_info", "status_response"), Map.entry("login_start", "hello"),
                Map.entry("success", "login_finished"), Map.entry("kick_disconnect", "disconnect"),
                Map.entry("position", "player_position"), Map.entry("chat_message", "chat"),
                Map.entry("teleport_confirm", "accept_teleportation"));
        JsonObject result = new JsonObject();
        for (String state : new String[]{"handshaking", "status", "login", "configuration", "play"}) {
            if (!schema.has(state)) continue;
            JsonObject directions = new JsonObject();
            result.add(state.equals("handshaking") ? "handshake" : state, directions);
            for (String side : new String[]{"toClient", "toServer"}) {
                JsonObject ids = new JsonObject();
                directions.add(side.equals("toClient") ? "clientbound" : "serverbound", ids);
                JsonObject types = schema.getAsJsonObject(state).getAsJsonObject(side).getAsJsonObject("types");
                var fields = types.getAsJsonArray("packet").get(1).getAsJsonArray();
                if (fields.isEmpty()) continue;
                JsonObject mappings = fields.get(0).getAsJsonObject().getAsJsonArray("type")
                        .get(1).getAsJsonObject().getAsJsonObject("mappings");
                for (var item : mappings.entrySet()) {
                    String name = item.getValue().getAsString();
                    JsonObject packet = new JsonObject();
                    packet.addProperty("protocol_id", Integer.decode(item.getKey()));
                    ids.add("minecraft:" + aliases.getOrDefault(name, name), packet);
                }
            }
        }
        return result;
    }

    int incoming(String state, String name) {
        return packet(state, "clientbound", name);
    }

    int outgoing(String state, String name) {
        return packet(state, "serverbound", name);
    }

    boolean has(String state, String direction, String name) {
        return packets.has(state) && packets.getAsJsonObject(state).getAsJsonObject(direction).has("minecraft:" + name);
    }

    private int packet(String state, String direction, String name) {
        if (!has(state, direction, name))
            throw new IllegalArgumentException("Protocol " + version + " has no " + state + " " + direction + " " + name);
        return packets.getAsJsonObject(state).getAsJsonObject(direction)
                .getAsJsonObject("minecraft:" + name).get("protocol_id").getAsInt();
    }
}
