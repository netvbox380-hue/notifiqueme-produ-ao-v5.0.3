import java.net.URI
import org.gradle.api.GradleException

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

// Release signing is supplied by the build machine/CI environment, never committed.
// All four values must be present together; partial signing configuration is rejected.
val releaseStoreFilePath = providers.environmentVariable("NOTIFIQUE_RELEASE_STORE_FILE").orNull?.takeIf { it.isNotBlank() }
val releaseStorePassword = providers.environmentVariable("NOTIFIQUE_RELEASE_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val releaseKeyAlias = providers.environmentVariable("NOTIFIQUE_RELEASE_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
val releaseKeyPassword = providers.environmentVariable("NOTIFIQUE_RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val releaseSigningValues = listOf(releaseStoreFilePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val releaseSigningConfigured = releaseSigningValues.all { it != null }

if (releaseSigningValues.any { it != null } && !releaseSigningConfigured) {
    throw GradleException(
        "Release signing is incomplete. Set NOTIFIQUE_RELEASE_STORE_FILE, " +
            "NOTIFIQUE_RELEASE_STORE_PASSWORD, NOTIFIQUE_RELEASE_KEY_ALIAS and " +
            "NOTIFIQUE_RELEASE_KEY_PASSWORD together."
    )
}

android {
    namespace = "work.notifique_me.nativeapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "work.notifique_me.twa"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "7.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val apiOrigin = providers.gradleProperty("notifiqueMeApiOrigin").orElse("").get()
        require(
            apiOrigin.isEmpty() || URI(apiOrigin).let {
                it.scheme == "https" && it.host != null && it.userInfo == null &&
                    it.rawQuery == null && it.rawFragment == null &&
                    (it.path.isEmpty() || it.path == "/")
            }
        ) { "Invalid HTTPS API origin" }

        buildConfigField("String", "API_ORIGIN", "\"" + apiOrigin.trimEnd('/') + "\"")
    }

    signingConfigs {
        create("release") {
            if (releaseSigningConfigured) {
                val storePath = requireNotNull(releaseStoreFilePath)
                val store = file(storePath)
                if (!store.isFile) {
                    throw GradleException("Release keystore file does not exist at the configured path.")
                }
                storeFile = store
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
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
            signingConfig = signingConfigs.getByName("release")
            buildConfigField("boolean", "FIREBASE_CONFIGURED", releaseFirebaseConfigPresent.toString())
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// The Robolectric native-graphics renders only run where the native runtime ships
// binaries (linux-x86_64, i.e. the CI runner). The aarch64 sandbox excludes them by
// default; the android-ci workflow opts in with RUN_NATIVE_SCREENSHOTS=true.
tasks.withType<Test>().configureEach {
    if (System.getenv("RUN_NATIVE_SCREENSHOTS") != "true") {
        exclude("**/NativeScreenshotTest.class")
    }
}

// Do not silently produce an unsigned artifact when signing credentials are absent.
tasks.configureEach {
    if (name == "validateSigningRelease") {
        doFirst {
            if (!releaseSigningConfigured) {
                throw GradleException(
                    "Cannot build a production Release without the official signing configuration. " +
                        "Set the four NOTIFIQUE_RELEASE_* environment variables."
                )
            }
        }
    }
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
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
