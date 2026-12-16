pluginManagement {
    repositories {
        maven("https://telesphorepo.com/maven/oasis-proxy/")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://telesphorepo.com/maven/oasis-proxy/")
        exclusiveContent {
            forRepository { maven("https://telesphorepo.com/maven/viaversion/") }
            filter { includeGroup("com.viaversion") }
        }
    }
}

rootProject.name = "AntiPopup"
include("shared", "spigot", "velocity")
