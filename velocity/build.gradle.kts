plugins {
    java
    id("com.gradleup.shadow")
}

val packetEventsVer = providers.gradleProperty("packetEventsVer").get()
val velocityVersion = providers.gradleProperty("velocityVersion").get()

// Velocity supplies its Java 25 API at runtime. Keep the combined jar readable on Java 17.
java.disableAutoTargetJvm()

dependencies {
    val api = "com.velocitypowered:velocity-api:$velocityVersion"
    compileOnly(api)
    annotationProcessor(api)
    implementation(project(":shared"))
    implementation("com.github.retrooper:packetevents-velocity:$packetEventsVer")
}

tasks.shadowJar {
    minimize()
    val libs = "${project.group}.libs"
    relocate("io.github.retrooper.packetevents", "$libs.packetevents.velocity")
    relocate("com.github.retrooper.packetevents", "$libs.packetevents.api")
    relocate("net.kyori", "$libs.kyori")
    relocate("org.bstats", "$libs.bstats")
}

val generateTemplates = tasks.register<Sync>("generateTemplates") {
    inputs.property("version", project.version)
    from("src/main/templates")
    into(layout.buildDirectory.dir("generated/sources/templates"))
    expand("version" to project.version)
}

sourceSets.main { java.srcDir(generateTemplates) }
