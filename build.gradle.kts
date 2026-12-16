plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

fun gitOutput(vararg args: String) = providers.exec {
    commandLine("git", *args)
}.standardOutput.asText.get().trim()

check(gitOutput("rev-parse", "--is-shallow-repository") == "false") {
    "AntiPopup needs the full Git history to count commits. Run git fetch --unshallow."
}
val releaseDate = providers.gradleProperty("releaseDate").get()
val buildNumber = gitOutput("rev-list", "--count", "HEAD")

allprojects {
    group = "com.github.kaspiandev.antipopup"
    version = "$releaseDate.$buildNumber"

    tasks.withType<JavaCompile>().configureEach {
        // Velocity's API needs javac 25. Paper 1.19 still needs Java 17 bytecode.
        javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(25)) })
        options.release.set(17)
    }
}

dependencies {
    implementation(project(path = ":spigot", configuration = "shadow"))
    implementation(project(path = ":velocity", configuration = "shadow"))
}

tasks.jar { enabled = false }
tasks.shadowJar { archiveClassifier.set("") }
tasks.build { dependsOn(tasks.shadowJar) }

val minecraft = providers.gradleProperty("mc").getOrElse("26.4")
val serverJava = when (minecraft.substringBefore("-").split(".").take(2).joinToString(".")) {
    "1.19" -> 17
    "1.20", "1.21" -> 21
    else -> 25
}
val serverLauncher = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(serverJava))
}

tasks.runServer {
    minecraftVersion(minecraft)
    javaLauncher.set(serverLauncher)
    runDirectory.set(layout.projectDirectory.dir("run/paper-$minecraft"))
    jvmArgs("-Xmx2G")
}

tasks.register<Exec>("e2e") {
    group = "verification"
    description = "Check chat through Paper and Velocity on loopback."
    val plugin = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(plugin)
    val accepted = providers.gradleProperty("acceptEula").orNull == "true"
    val python = providers.gradleProperty("python").getOrElse("python")
    doFirst {
        check(accepted) { "If you accept https://aka.ms/MinecraftEULA, run with -PacceptEula=true." }
        args("--java", serverLauncher.get().executablePath.asFile, "--mc", minecraft)
    }
    commandLine(python, "e2e.py", "--accept-eula", plugin.get().asFile)
}
