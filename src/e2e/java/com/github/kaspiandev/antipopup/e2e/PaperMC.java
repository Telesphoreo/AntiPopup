package com.github.kaspiandev.antipopup.e2e;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

import static java.nio.charset.StandardCharsets.UTF_8;

final class PaperMC {
    private static final String API = "https://fill.papermc.io/v3/projects/";
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();

    static String resolve(String project, String version) throws Exception {
        if (!version.equals("latest")) return version;
        var groups = json(API + project).getAsJsonObject().getAsJsonObject("versions");
        for (var group : groups.entrySet()) {
            for (JsonElement candidate : group.getValue().getAsJsonArray()) {
                if (candidate.getAsString().matches("[0-9.]+")) return candidate.getAsString();
            }
        }
        throw new IOException("No released version for " + project);
    }

    static Path download(String project, String version, Path cache) throws Exception {
        var builds = json(API + project + "/versions/" + version + "/builds").getAsJsonArray();
        if (builds.isEmpty()) throw new IOException("No builds for " + project + " " + version);
        JsonObject artifact = builds.get(0).getAsJsonObject().getAsJsonObject("downloads").getAsJsonObject("server:default");
        String sha = artifact.getAsJsonObject("checksums").get("sha256").getAsString();
        Path jar = cache.resolve(Path.of(artifact.get("name").getAsString()).getFileName());
        System.out.println("Testing " + jar.getFileName());
        if (Files.isRegularFile(jar) && matches(Files.readAllBytes(jar), sha)) return jar;
        byte[] data = fetch(artifact.get("url").getAsString());
        if (!matches(data, sha)) throw new IOException("Wrong SHA-256 for " + jar);
        Files.write(jar, data);
        return jar;
    }

    private static boolean matches(byte[] data, String expected) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(expected);
    }

    static JsonElement json(String url) throws Exception {
        return JsonParser.parseString(new String(fetch(url), UTF_8));
    }

    private static byte[] fetch(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2))
                .header("User-Agent", "AntiPopup/1.0 (https://github.com/Telesphoreo/AntiPopup)").build();
        HttpResponse<byte[]> result = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (result.statusCode() != 200) throw new IOException(url + " returned HTTP " + result.statusCode());
        return result.body();
    }
}
