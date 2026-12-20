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

rootProject.name = "concorde-os"

include(":shared-design")
include(":shared-protocol")
include(":native-engine")
include(":host-app")
include(":rom-apps:concorde-launcher")
include(":rom-apps:concorde-systemui")
include(":rom-apps:concorde-settings")
include(":rom-apps:concorde-superuser")
include(":rom-apps:concorde-terminal")
