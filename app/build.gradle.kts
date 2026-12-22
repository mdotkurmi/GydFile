plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

import java.util.Properties

// Signing settings come from the environment (GitHub builds) or, for Android Studio builds,
// from local.properties in the project folder (never committed).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun setting(k: String): String? =
    System.getenv(k)?.takeIf { it.isNotEmpty() } ?: localProps.getProperty(k)?.takeIf { it.isNotEmpty() }

val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val keystore: String? = setting("ANDROID_KEYSTORE_FILE")

android {
    namespace = "com.gydlab.gydfile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gydlab.gydfile"
        minSdk = 26
        targetSdk = 35
        versionCode = run
        versionName = "0.3.$run"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Sign-in app IDs for the clouds. Set them as repository secrets, or type them in the app.
        fun env(name: String) = "\"" + (System.getenv(name) ?: "").replace("\"", "") + "\""
        buildConfigField("String", "ONEDRIVE_ID", env("GYDFILE_ONEDRIVE_ID"))
        buildConfigField("String", "DROPBOX_KEY", env("GYDFILE_DROPBOX_KEY"))
        buildConfigField("String", "BOX_ID", env("GYDFILE_BOX_ID"))
        buildConfigField("String", "BOX_SECRET", env("GYDFILE_BOX_SECRET"))
        buildConfigField("String", "PCLOUD_ID", env("GYDFILE_PCLOUD_ID"))
        buildConfigField("String", "PCLOUD_SECRET", env("GYDFILE_PCLOUD_SECRET"))
    }

    signingConfigs {
        create("release") {
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = setting("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = setting("ANDROID_KEY_ALIAS")
                keyPassword = setting("ANDROID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        // Debug builds use the same key, so Google sign-in works in them too.
        debug {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true; aidl = true }

    // Phase 3: GydFile talks to GydCore through the family contract. GydFile keeps its own signing
    // key, so it compiles the contract's code in but must not merge the contract's manifest: the
    // <permission> definitions belong to family-key apps only (GydCore trusts GydFile's certificate
    // through knownCerts instead). The client classes are Android 12+; callers check the version.
    sourceSets["main"].java.srcDirs(
        "../gyd-platform/gyd-contract/src/main/java",
        "../gyd-platform/gyd-core-client/src/main/java",
    )
    sourceSets["main"].aidl.srcDirs("../gyd-platform/gyd-contract/src/main/aidl")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST",
                "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/{AL2.0,LGPL2.1}", "META-INF/io.netty.versions.properties",
            )
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(project(":core"))

    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.zxing:core:3.5.3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    // On-phone picture checks for sorting screenshots, photos of screens and documents (no upload).
    // The Google Play services versions: the models come with Play services, so the app stays small.
    implementation("com.google.android.gms:play-services-mlkit-image-labeling:16.0.8")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Subject cut-out in the photo editor, also from Play services (the model isn't in the app).
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    // The PDF editor: text, pictures, forms, pages and certificate signatures.
    // It brings an older BouncyCastle (jdk15to18 1.72); GydFile already has the newer one (jdk18on 1.79).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") { exclude(group = "org.bouncycastle") }
    // The video editor: trimming, joining, sound, speed, turning, cropping, filters and text, done on the phone by Media3.
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
}
