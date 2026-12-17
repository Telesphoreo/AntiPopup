package com.github.kaspiandev.antipopup.e2e;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

final class MinecraftClient implements AutoCloseable {
    private final Protocol protocol;
    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    private MinecraftClient(int port, Protocol protocol, int state) throws IOException {
        this.protocol = protocol;
        socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(20_000);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
        send(protocol.outgoing("handshake", "intention"), data -> {
            writeInt(data, protocol.version());
            writeString(data, "127.0.0.1");
            data.writeShort(port);
            data.writeByte(state);
        });
    }

    static void checkStatus(int port, Protocol protocol) throws IOException {
        try (MinecraftClient client = new MinecraftClient(port, protocol, 1)) {
            client.send(protocol.outgoing("status", "status_request"));
            Packet response = client.receive();
            assertEquals(protocol.incoming("status", "status_response"), response.id());
            DataInputStream body = response.body();
            int length = readInt(body);
            String json = new String(body.readNBytes(length), UTF_8);
            JsonObject status = JsonParser.parseString(json).getAsJsonObject();
            assertEquals(protocol.version(), status.getAsJsonObject("version").get("protocol").getAsInt());
            assertTrue(status.has("preventsChatReports") && status.get("preventsChatReports").getAsBoolean(), json);
        }
    }

    static MinecraftClient join(int port, Protocol protocol, String name) throws Exception {
        MinecraftClient client = new MinecraftClient(port, protocol, 2);
        try {
            client.login(name);
            client.awaitSpawn();
            return client;
        } catch (Exception | AssertionError failure) {
            client.close();
            throw failure;
        }
    }

    private void login(String name) throws IOException {
        send(protocol.outgoing("login", "hello"), data -> {
            writeString(data, name);
            if (protocol.version() == 760) data.writeBoolean(false); // No profile key.
            if (protocol.version() < 764) data.writeBoolean(true); // Optional UUID.
            UUID id = UUID.randomUUID();
            data.writeLong(id.getMostSignificantBits());
            data.writeLong(id.getLeastSignificantBits());
        });
        Packet login = receive();
        assertEquals(protocol.incoming("login", "login_finished"), login.id(), () -> "Login failed: " + login.text());
        if (!protocol.has("login", "serverbound", "login_acknowledged")) return;
        send(protocol.outgoing("login", "login_acknowledged"));
        int finish = protocol.incoming("configuration", "finish_configuration");
        int disconnect = protocol.incoming("configuration", "disconnect");
        int keepAlive = protocol.incoming("configuration", "keep_alive");
        int packs = protocol.has("configuration", "clientbound", "select_known_packs")
                ? protocol.incoming("configuration", "select_known_packs") : -1;
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            Packet packet = receive();
            if (packet.id() == disconnect) fail("Disconnected during configuration: " + packet.text());
            if (packet.id() == finish) {
                send(protocol.outgoing("configuration", "finish_configuration"));
                return;
            }
            if (packet.id() == keepAlive) {
                send(protocol.outgoing("configuration", "keep_alive"), data -> data.writeLong(packet.body().readLong()));
            }
            if (packet.id() == packs) {
                send(protocol.outgoing("configuration", "select_known_packs"), data -> data.writeByte(0));
            }
        }
        fail("Timed out during configuration");
    }

    private void awaitSpawn() throws Exception {
        boolean spawned = false;
        boolean secure = false;
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int flagPacket = protocol.version() < 766 ? protocol.incoming("play", "server_data") : protocol.incoming("play", "login");
        while (System.nanoTime() < deadline) {
            Packet packet = receive();
            if (packet.id() == flagPacket) {
                assertTrue(packet.lastFlag(), "Missing secure chat flag");
                secure = true;
            } else if (packet.id() == protocol.incoming("play", "player_position")) {
                if (!spawned) Thread.sleep(150);
                confirmPosition(packet.body());
                if (!spawned && protocol.has("play", "serverbound", "player_loaded")) {
                    send(protocol.outgoing("play", "player_loaded"));
                }
                spawned = true;
            } else {
                handlePlayPacket(packet);
            }
            if (secure && spawned) return;
        }
        fail("Timed out waiting for spawn or secure chat flag");
    }

    void sendChat(String message) throws IOException {
        send(protocol.outgoing("play", "chat"), data -> {
            writeString(data, message);
            data.writeLong(System.currentTimeMillis());
            data.writeLong(0); // Salt.
            if (protocol.version() == 760) {
                data.writeInt(0); // Empty signature, no preview, no previous or rejected messages.
            } else {
                data.writeBoolean(false); // No signature.
                data.writeInt(0); // Empty last-seen message set.
                if (protocol.version() >= 770) data.writeByte(0); // Checksum.
            }
        });
    }

    void expectPlayerChat(String message) throws IOException {
        assertEquals(protocol.incoming("play", "player_chat"), awaitMessage(message).id(), "Expected the original player chat packet");
    }

    void expectSystemChat(String sender, String message) throws IOException {
        Packet packet = awaitMessage(message);
        assertEquals(protocol.incoming("play", "system_chat"), packet.id(), "Expected system chat");
        assertTrue(packet.text().contains(sender), "Missing sender in system chat");
        assertFalse(packet.lastFlag(), "Received an overlay instead of a chat message");
    }

    private Packet awaitMessage(String message) throws IOException {
        int player = protocol.incoming("play", "player_chat");
        int system = protocol.incoming("play", "system_chat");
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            Packet packet = receive();
            if ((packet.id() == player || packet.id() == system) && packet.text().contains(message)) return packet;
            handlePlayPacket(packet);
        }
        return fail("Timed out waiting for " + message);
    }

    private void handlePlayPacket(Packet packet) throws IOException {
        int id = packet.id();
        if (protocol.has("play", "clientbound", "chunk_batch_finished")
                && id == protocol.incoming("play", "chunk_batch_finished")) {
            send(protocol.outgoing("play", "chunk_batch_received"), data -> data.writeFloat(4));
        }
        if (id == protocol.incoming("play", "disconnect")) fail("Disconnected during play: " + packet.text());
        if (id == protocol.incoming("play", "keep_alive")) {
            send(protocol.outgoing("play", "keep_alive"), data -> data.writeLong(packet.body().readLong()));
        }
        if (id == protocol.incoming("play", "player_chat")) fail("Unexpected player chat: " + packet.text());
        if (id == protocol.incoming("play", "player_position")) confirmPosition(packet.body());
    }

    private void confirmPosition(DataInputStream body) throws IOException {
        send(protocol.outgoing("play", "accept_teleportation"), data -> {
            if (protocol.version() < 768) body.skipNBytes(33); // Position, rotation and flags.
            writeInt(data, readInt(body));
            if (protocol.version() < 777) return;
            data.write(body.readNBytes(24)); // X, Y, Z.
            body.skipNBytes(24); // Motion.
            data.write(body.readNBytes(8)); // Yaw and pitch.
        });
    }

    private record Packet(int id, byte[] payload) {
        DataInputStream body() {
            return new DataInputStream(new ByteArrayInputStream(payload));
        }

        boolean lastFlag() {
            return payload[payload.length - 1] == 1;
        }

        String text() {
            return new String(payload, UTF_8);
        }
    }

    private Packet receive() throws IOException {
        int length = readInt(in);
        if (length <= 0 || length > 0x1fffff) throw new IOException("Invalid packet length " + length);
        byte[] frame = new byte[length];
        in.readFully(frame);
        DataInputStream data = new DataInputStream(new ByteArrayInputStream(frame));
        return new Packet(readInt(data), data.readAllBytes());
    }

    @FunctionalInterface
    private interface Payload {
        void write(DataOutputStream data) throws IOException;
    }

    private void send(int id) throws IOException {
        send(id, data -> {});
    }

    private void send(int id, Payload payload) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(buffer);
        writeInt(data, id);
        payload.write(data);
        writeInt(out, buffer.size());
        buffer.writeTo(out);
    }

    private static void writeString(DataOutputStream data, String text) throws IOException {
        byte[] bytes = text.getBytes(UTF_8);
        writeInt(data, bytes.length);
        data.write(bytes);
    }

    private static void writeInt(DataOutputStream data, int value) throws IOException {
        while ((value & ~127) != 0) {
            data.writeByte((value & 127) | 128);
            value >>>= 7;
        }
        data.writeByte(value);
    }

    private static int readInt(DataInputStream data) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int next = data.readUnsignedByte();
            value |= (next & 127) << shift;
            if (next < 128) return value;
        }
        throw new IOException("Invalid VarInt");
    }

    @Override
    public void close() throws IOException {
        try (socket) {
            // Drain queued world packets so closing the client does not reset the connection.
            socket.shutdownOutput();
            socket.setSoTimeout(5000);
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
    }
}
