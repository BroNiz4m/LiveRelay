import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}
val appVersion = providers.gradleProperty("liverelay.version").get()
kotlin { jvmToolchain(21) }
// Screens are shared with the Android app as source: both Compose variants use the same package names.
sourceSets.main { kotlin.srcDir("../ui/src") }
// A build for one person can carry that person's own sounds: -Pliverelay.sounds=<folder that contains sounds/follow.wav and so on>. Public builds never do.
providers.gradleProperty("liverelay.sounds").orNull?.let { sourceSets.main { resources.srcDir(rootProject.file(it)) } }
dependencies {
    implementation(project(":core")); implementation(project(":jdbc")); implementation(project(":connector"))
    implementation(compose.desktop.currentOs); implementation(compose.material3)
    implementation(libs.coroutines.swing); implementation(libs.zxing.core); implementation("net.java.dev.jna:jna:5.17.0")
    testImplementation(libs.kotlin.test)
}
val info = listOf(
    "-Dliverelay.version=$appVersion",
    "-Dliverelay.updateUrl=${providers.gradleProperty("liverelay.updateUrl").getOrElse("")}",
    "-Dliverelay.updateKey=${providers.gradleProperty("liverelay.updateKey").getOrElse("")}",
)
val chatResources = layout.buildDirectory.dir("chatResources")
val buildChatWindow by tasks.registering(Exec::class) {
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    inputs.dir("chat-window")
    val output = chatResources.get().dir("common/chat-window").asFile
    outputs.dir(output)
    commandLine("pwsh.exe", "-NoProfile", "-NonInteractive", "-File",
        file("chat-window/build.ps1").absolutePath, "-OutDir", output.absolutePath)
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(buildChatWindow) }
compose.desktop.application {
    mainClass = "app.liverelay.desktop.MainKt"
    jvmArgs += info + listOf("-Xmx768m", "-Dfile.encoding=UTF-8")
    buildTypes.release.proguard.isEnabled.set(false)
    nativeDistributions {
        appResourcesRootDir.set(chatResources)
        targetFormats(TargetFormat.Msi, TargetFormat.Exe)
        packageName = "LiveRelay"; packageVersion = appVersion; description = "TikTok LIVE monitor"; vendor = "LiveRelay"
        modules("java.sql", "jdk.crypto.ec", "java.naming", "jdk.unsupported")
        windows { perUserInstall = true; menu = true; menuGroup = "LiveRelay"; shortcut = true; upgradeUuid = "8f0c2f4e-5c0b-4a53-9a3f-2a6c3b8f7d11"; iconFile.set(project.file("icon.ico")) }
    }
}
tasks.test { useJUnitPlatform(); maxParallelForks = 3; maxHeapSize = "1g"; systemProperty("liverelay.version", appVersion); providers.gradleProperty("liverelay.sounds").orNull?.let { systemProperty("own.sounds", it) }; systemProperty("renders", layout.buildDirectory.dir("renders").get().asFile.path); testLogging { events("failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
tasks.register("testClasspath") { val cp = sourceSets.test.get().runtimeClasspath; dependsOn(cp); doLast { println("CP=" + cp.asPath) } }
