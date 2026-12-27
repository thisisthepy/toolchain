/**
 * The example's Android application: the manifest, the launcher resources and `MainActivity`.
 *
 * AGP 9 does not apply `com.android.application` beside the Kotlin Multiplatform plugin in one module
 * (toolchain#193), so the application is this module and the root project is the Kotlin Multiplatform
 * library it depends on. The `python { }` block stays there: its staged payload is the library's assets
 * and native libraries, and it reaches this APK with the library.
 */
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val exampleGroup = "org.thisisthepy.python.multiplatform"

android {
    namespace = "$exampleGroup.toolchain.example"
    // 37.1: Compose 1.13's Android artifacts ask for it in their AAR metadata.
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "$exampleGroup.toolchain.example"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = rootProject.version as String
    }
    // The one line the Python plugin cannot write from the library module: an application applies its own
    // `ignoreAssetsPattern` when it merges assets, and AGP's default drops every directory whose name starts
    // with `_` (numpy's `_core`, the stdlib's `zipfile/_path`; toolchain#166). This is the default without
    // `<dir>_*`.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":"))
    // `PythonBootstrap`, which MainActivity starts the app's Python with.
    implementation(libs.python.multiplatform)
    implementation(compose.runtime)
    implementation(compose.ui)
    implementation(compose.preview)
    implementation(libs.androidx.activity.compose)
    debugImplementation(compose.uiTooling)
}
