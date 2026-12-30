plugins { alias(libs.plugins.kotlin.jvm) }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
dependencies {
    api(project(":core"))
    api(libs.okhttp)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(project(":jdbc"))
}
tasks.test { useJUnitPlatform(); maxParallelForks = 3; testLogging { events("failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
// For running FakeLive outside Gradle: prints the class path of the tests.
tasks.register("testClasspath") { val cp = sourceSets.test.get().runtimeClasspath; dependsOn(cp); doLast { println("CP=" + cp.asPath) } }
