pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "LiveRelay"
include(":core", ":jdbc", ":connector", ":app-desktop")
// The Android module needs the Android SDK; core, connector and desktop build without it.
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include(":app-android")
