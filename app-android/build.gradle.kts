import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
// Release signing: keystore.properties (never committed) holds storeFile, storePassword, keyAlias, keyPassword.
val signing = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "app.liverelay.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.liverelay"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("liverelay.versionCode").get().toInt()
        versionName = providers.gradleProperty("liverelay.version").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "UPDATE_URL", "\"${providers.gradleProperty("liverelay.updateUrl").getOrElse("")}\"")
        buildConfigField("String", "UPDATE_KEY", "\"${providers.gradleProperty("liverelay.updateKey").getOrElse("")}\"")
    }
    signingConfigs { if (signing != null) create("release") { storeFile = file(signing.getProperty("storeFile")); storePassword = signing.getProperty("storePassword"); keyAlias = signing.getProperty("keyAlias"); keyPassword = signing.getProperty("keyPassword") } }
    buildTypes {
        release {
            isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    kotlinOptions { jvmTarget = "11" }
    // Screens are shared with the Windows app as source.
    sourceSets["main"].kotlin.srcDir("../ui/src")
    // See app-desktop/build.gradle.kts.
    providers.gradleProperty("liverelay.sounds").orNull?.let { sourceSets["main"].assets.srcDir(rootProject.file(it)) }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") }
    lint { abortOnError = true; checkReleaseBuilds = false; disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi") }
}
dependencies {
    implementation(project(":core")); implementation(project(":connector"))
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3"); implementation("androidx.compose.ui:ui"); implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.10.1"); implementation("androidx.core:core-ktx:1.16.0"); implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation(libs.coroutines.android); implementation(libs.sqldelight.android); implementation(libs.zxing.android) { isTransitive = false }; implementation(libs.zxing.core); implementation("androidx.appcompat:appcompat:1.7.0")
    androidTestImplementation("androidx.test:runner:1.6.2"); androidTestImplementation("androidx.test.ext:junit:1.2.1"); androidTestImplementation(platform("androidx.compose:compose-bom:2025.05.01")); androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
