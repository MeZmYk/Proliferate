// Proliferate for Android (docs/ANDROID-PLAN.md 5.2). Build: android\gradlew.bat assembleDebug (needs ANDROID_HOME or
// local.properties sdk.dir, JDK 17, and a built Forge: java bridge/Launcher.java setup).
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
rootProject.name = "proliferate-android"
include(":app")
