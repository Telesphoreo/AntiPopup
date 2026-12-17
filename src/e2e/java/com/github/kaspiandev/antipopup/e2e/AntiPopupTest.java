package com.github.kaspiandev.antipopup.e2e;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.nio.file.Path;
import java.util.UUID;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AntiPopupTest {
    private final Path plugin = Path.of(System.getProperty("antipopup.jar"));
    private TestServer paper;
    private Protocol protocol;

    @BeforeAll
    void startPaper() throws Exception {
        String minecraft = PaperMC.resolve("paper", System.getProperty("minecraft"));
        paper = TestServer.paper(minecraft, plugin);
        protocol = Protocol.load(paper.directory(), minecraft);
    }

    @AfterAll
    void stopPaper() throws Exception {
        if (paper != null) paper.close();
    }

    @Test
    void paperAdvertisesChatProtection() throws Exception {
        MinecraftClient.checkStatus(paper.port(), protocol);
    }

    @Test
    void playersReceiveSystemChatAcrossVelocity() throws Exception {
        try (TestServer proxy = TestServer.velocity(paper, plugin)) {
            MinecraftClient.checkStatus(proxy.port(), protocol);
            try (MinecraftClient direct = MinecraftClient.join(paper.port(), protocol, "Direct");
                 MinecraftClient proxied = MinecraftClient.join(proxy.port(), protocol, "Proxied")) {
                String message = "direct-" + UUID.randomUUID();
                direct.sendChat(message);
                proxied.expectSystemChat("Direct", message);

                String reply = "proxied-" + UUID.randomUUID();
                proxied.sendChat(reply);
                direct.expectSystemChat("Proxied", reply);
            }
        }
    }

    @Test
    void reloadingChangesChatPacketsForConnectedPlayers() throws Exception {
        try (MinecraftClient sender = MinecraftClient.join(paper.port(), protocol, "Direct");
             MinecraftClient recipient = MinecraftClient.join(paper.port(), protocol, "Proxied")) {
            paper.setChatBlocking(false);
            try {
                String original = "original-" + UUID.randomUUID();
                sender.sendChat(original);
                recipient.expectPlayerChat(original);
            } finally {
                paper.setChatBlocking(true);
            }
            String converted = "converted-" + UUID.randomUUID();
            sender.sendChat(converted);
            recipient.expectSystemChat("Direct", converted);
        }
    }
}
