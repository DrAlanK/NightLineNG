pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "NightLineNG"
include(":app")
include(":core:design")
include(":core:smartconnect")
include(":engines:api")
include(":engines:manager")
include(":network:vpn")
include(":Alan-Rip_Dpi")
include(":oob")
