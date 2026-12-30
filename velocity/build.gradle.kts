plugins {
    java
    id("com.gradleup.shadow")
}

val velocityVersion = providers.gradleProperty("velocityVersion").get()

// Velocity supplies its Java 25 API at runtime. Keep the combined jar readable on Java 17.
java.disableAutoTargetJvm()

dependencies {
    val api = "com.velocitypowered:velocity-api:$velocityVersion"
    compileOnly(api)
    annotationProcessor(api)
    compileOnly("io.netty:netty-transport:4.1.118.Final")
    compileOnly("com.google.code.gson:gson:2.11.0")
    implementation(project(":shared"))
}

tasks.shadowJar {
    minimize()
}

val generateTemplates = tasks.register<Sync>("generateTemplates") {
    inputs.property("version", project.version)
    from("src/main/templates")
    into(layout.buildDirectory.dir("generated/sources/templates"))
    expand("version" to project.version)
}

sourceSets.main { java.srcDir(generateTemplates) }
