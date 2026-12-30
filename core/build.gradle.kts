plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}
// Java 11 bytecode: this module also runs on Android 8 (API 26). Use only APIs available there.
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
sqldelight {
    databases {
        create("LiveDb") {
            packageName.set("app.liverelay.db")
            // Default dialect is SQLite 3.18 = Android 8. Newer SQL (UPSERT, window functions) fails to compile.
            // The plugin can only check migrations when they also create the first tables; MigrationTest checks them on a real file.
            verifyMigrations.set(false)
        }
    }
}
dependencies {
    api(libs.coroutines.core)
    api(libs.serialization.json)
    api(libs.sqldelight.runtime)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
    testImplementation(project(":jdbc"))
}
tasks.test { useJUnitPlatform(); maxParallelForks = 3; maxHeapSize = "1g"; testLogging { events("failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
