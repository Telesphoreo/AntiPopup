pluginManagement {
    repositories {
        maven("https://telesphorepo.com/maven/oasis-proxy/")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://telesphorepo.com/maven/oasis-proxy/")
    }
}

rootProject.name = "AntiPopup"
include("shared", "spigot", "velocity")
