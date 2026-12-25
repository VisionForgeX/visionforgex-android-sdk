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
rootProject.name = "visionforgex-android-sdk"
include(":vfx-core", ":vfx-ads", ":vfx-ads-nextgen", ":vfx-tv", ":sample", ":sample-tv")
