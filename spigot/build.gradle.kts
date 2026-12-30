plugins {
    java
    id("com.gradleup.shadow")
}

dependencies {
    implementation(project(":shared"))
    compileOnly("io.papermc.paper:paper-api:1.20.1-R0.1-SNAPSHOT")
    compileOnly("io.netty:netty-transport:4.1.118.Final")
    compileOnly("org.apache.logging.log4j:log4j-core:2.19.0")
    implementation("org.bstats:bstats-bukkit:3.0.0")
}

tasks.shadowJar {
    minimize()
    val libs = "${project.group}.libs"
    relocate("org.bstats", "$libs.bstats")
}

tasks.processResources {
    val bukkitVersion = project.version.toString()
    inputs.property("version", bukkitVersion)
    filesMatching("plugin.yml") { expand("version" to bukkitVersion) }
}
