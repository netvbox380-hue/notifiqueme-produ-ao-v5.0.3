import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Each Android applicationId has its own Firebase registration and config.
// Keep the files in variant source sets so debug can never consume production config.
val debugFirebaseConfigPresent = file("src/debug/google-services.json").isFile
val releaseFirebaseConfigPresent = file("src/release/google-services.json").isFile

if (debugFirebaseConfigPresent || releaseFirebaseConfigPresent) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "work.notifique_me.nativeapp"
    compileSdk = 36
    defaultConfig {
        applicationId = "work.notifique_me.twa"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-foundation"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val apiOrigin = providers.gradleProperty("notifiqueMeApiOrigin").orElse("").get()
        require(apiOrigin.isEmpty() || (URI(apiOrigin).let { it.scheme == "https" && it.host != null && it.userInfo == null && it.rawQuery == null && it.rawFragment == null && (it.path.isEmpty() || it.path == "/") })) { "Invalid HTTPS API origin" }
        buildConfigField("String", "API_ORIGIN", "\"" + apiOrigin.trimEnd('/') + "\"")
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".native.debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "Notifique-me (Nativo Teste)")
            buildConfigField("boolean", "FIREBASE_CONFIGURED", debugFirebaseConfigPresent.toString())
        }
        release {
            resValue("string", "app_name", "Notifique-me")
            isMinifyEnabled = false
            buildConfigField("boolean", "FIREBASE_CONFIGURED", releaseFirebaseConfigPresent.toString())
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.work:work-runtime:2.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
