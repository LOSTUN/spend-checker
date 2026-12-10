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
rootProject.name = "SpendChecker"

include(":app")
include(":core:model")
include(":core:parsing")
include(":core:categorize")
include(":core:embedding")
include(":core:data")
include(":core:llm")
include(":eval")

