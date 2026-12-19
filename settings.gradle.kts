pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "GydFile"

// core: the file engine in plain Kotlin, built and tested on any computer.
include(":core")
// app: the Android app. It needs the Android SDK, which GitHub's build machines have
// (ANDROID_HOME). Elsewhere, point local.properties at an SDK to build it.
if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null || file("local.properties").exists()) {
    include(":app")
}
