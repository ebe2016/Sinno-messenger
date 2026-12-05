/*
 * File: settings.gradle.kts
 * Purpose: Gradle project settings for SINNO MESSENGER.
 * What it does: Names the project, includes the app module and lists where plugins and
 *               libraries are downloaded from.
 * Created: 2026-12-05
 */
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
rootProject.name = "SINNO_MESSENGER"
include(":app")
