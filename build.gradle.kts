plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.2.0"
}

fun gitOutput(vararg args: String) = providers.exec {
    commandLine("git", *args)
}.standardOutput.asText.get().trim()

check(gitOutput("rev-parse", "--is-shallow-repository") == "false") {
    "AntiPopup needs the full Git history to count commits. Run git fetch --unshallow."
}
val releaseDate = providers.gradleProperty("releaseDate").orNull
    ?: gitOutput("show", "-s", "--format=%cs", "HEAD").replace('-', '.')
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

val minecraft = providers.gradleProperty("mc").getOrElse("latest")
val velocity = providers.gradleProperty("velocity").getOrElse("latest")
require(listOf(minecraft, velocity).all { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9.-]*")) })
val serverJava = providers.gradleProperty("serverJava").orNull?.toInt() ?: when (minecraft.substringBefore("-").split(".").take(2).joinToString(".")) {
    "1.19" -> 17
    "1.20", "1.21" -> 21
    else -> 25
}
val serverLauncher = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(serverJava))
}

tasks.runServer {
    val version = if (minecraft == "latest") "26.4.1" else minecraft
    minecraftVersion(version)
    javaLauncher.set(serverLauncher)
    runDirectory.set(layout.projectDirectory.dir("run/paper-$version"))
    jvmArgs("-Xmx2G")
}

val pluginJar = tasks.shadowJar.flatMap { it.archiveFile }

testing.suites.register<JvmTestSuite>("e2e") {
    useJUnitJupiter("6.1.3")
    dependencies {
        implementation("com.google.code.gson:gson:2.15.0")
    }
    targets.all {
        testTask.configure {
            description = "Test the packaged AntiPopup jar on Paper $minecraft and Velocity $velocity."
            javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
            inputs.file(pluginJar)
            outputs.upToDateWhen { false }
            val suite = "$minecraft-$velocity"
            binaryResultsDirectory.set(layout.buildDirectory.dir("test-results/e2e/$suite/binary"))
            reports.junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/e2e/$suite"))
            reports.html.outputLocation.set(layout.buildDirectory.dir("reports/tests/e2e/$suite"))
            systemProperty("antipopup.jar", pluginJar.get().asFile.absolutePath)
            systemProperty("minecraft", minecraft)
            systemProperty("velocity", velocity)
            systemProperty("paper.java", serverLauncher.get().executablePath.asFile.absolutePath)
            testLogging.showStandardStreams = true
            testLogging.events("passed", "failed")
        }
    }
}
