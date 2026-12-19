// Plugins come from here so the Kotlin and Android plugins share one classloader.
// The Android plugin is only fetched where the app is built (see settings.gradle.kts).
buildscript {
    val withApp = System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null || file("local.properties").exists()
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    dependencies {
        if (withApp) classpath("com.android.tools.build:gradle:8.7.3")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
        classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.0.21")
        classpath("org.jetbrains.kotlin:kotlin-serialization:2.0.21")
    }
}
