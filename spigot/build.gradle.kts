plugins {
    java
    id("com.gradleup.shadow")
}

val packetEventsVer = providers.gradleProperty("packetEventsVer").get()

dependencies {
    implementation(project(":shared"))
    compileOnly("io.papermc.paper:paper-api:1.20.1-R0.1-SNAPSHOT")
    compileOnly("com.viaversion:viaversion:5.4.0")
    compileOnly("org.apache.logging.log4j:log4j-core:2.19.0")
    implementation("org.bstats:bstats-bukkit:3.0.0")
    implementation("com.github.retrooper:packetevents-spigot:$packetEventsVer")
}

tasks.shadowJar {
    minimize()
    val libs = "${project.group}.libs"
    relocate("io.github.retrooper.packetevents", "$libs.packetevents.spigot")
    relocate("com.github.retrooper.packetevents", "$libs.packetevents.api")
    relocate("net.kyori", "$libs.kyori")
    relocate("org.bstats", "$libs.bstats")
}

tasks.processResources {
    val bukkitVersion = project.version.toString()
    inputs.property("version", bukkitVersion)
    filesMatching("plugin.yml") { expand("version" to bukkitVersion) }
}
