# AntiPopup

Gets rid of the "Chat messages can't be verified" popup. Chat still looks the same. AntiPopup sends it as system chat so players can't report it in-game.

[Grab the jar](https://github.com/Telesphoreo/AntiPopup/releases) and drop it in `plugins/`. Using Velocity? Put the same jar on the proxy **and** the backends. PacketEvents is bundled.

**Heads up** — if `enforce-secure-profile` is on, AntiPopup turns it off and requests a restart. Want to leave it alone? Copy [config.yml](shared/src/main/resources/config.yml) to `plugins/AntiPopup/config.yml` and set `auto-setup: false` before you start the server.

Run `antipopup reload` in the server console to reload the config. For manual setup, run `antipopup setup`.

## Building

Use JDK 25 and run `./gradlew build`. Grab the jar from `build/libs/`.

Run `./gradlew runServer` for Paper 26.4 on Java 25. For older versions, install the matching JDK and add `"-Pmc=1.19.2"` (Java 17) or `"-Pmc=1.21.11"` (Java 21).

If you accept the [Minecraft EULA](https://aka.ms/MinecraftEULA), run `./gradlew e2e -PacceptEula=true` to test chat through Paper and Velocity. You'll need Python 3.

Forked from [KaspianDev/AntiPopup](https://github.com/KaspianDev/AntiPopup).
