import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpackConfig


group = "org.thisisthepy.python.multiplatform"
version = "1.0.0"

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.application).apply(false)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.native.desktop).apply(false)
    alias(libs.plugins.compose.compiler)
    // usage-example is its own build (settings.gradle.kts here). The toolchain plugin is resolved by
    // coordinate from mavenLocal (`./gradlew :toolchain:publishToMavenLocal` in ../), as is
    // python-multiplatform's bindings plugin, which stages and packages the CPython stdlib (#22).
    alias(libs.plugins.toolchain)
    alias(libs.plugins.python.multiplatform.bindings)
}

// Exercises the target DSL surface end to end -- until now `usage-example` did not apply the
// plugin at all, so the DSL in `dsl/` had no executable definition (`docs/ecosystem.md` §2, §4
// item 7). This is deliberately the subset of `(플러그인예시)build.gradle.kts` that today's tasks
// (`PythonPlugin.kt`) actually read: `compileSdk`, `packaging`, `buildTypes`, `platforms`, and
// `integration()`. The rest of the DSL surface (`buildFeatures`) is declared but not wired to any
// task yet -- see the plugin's own README/report for what is scaffolding versus live.
python {
    compileSdk = PY3_15_0
    // A real `pypackpack` package (`pyproject.toml` + `src/main/<pkg>`), so the chain has a payload
    // to carry. Without it `buildPython` skips `pypackpack` entirely and every step downstream of it
    // -- the zip, and now the staging tasks -- correctly produces nothing, which makes "the artifact
    // contains Python" unfalsifiable. `example_py` deliberately includes a non-`.py` file, because
    // `ResourceBundler` carries data files next to modules and staging has to preserve that.
    localLibraryPath = "src/commonMain/python"
    // One real dependency, so a bundle and the packaged desktop app prove that installed packages
    // arrive (CI's consumer and desktop-e2e jobs; the --python-smoke mode imports it).
    sourceSets {
        val commonMain by getting {
            dependencies { implementation("iniconfig") }
        }
    }
    // The example build file's pip block, minus `jit` (rejected until pypackpack builds recipes).
    // PyPI repeated as the default index changes nothing, but it makes the wiring part of a real build.
    defaultConfig {
        versionCode = 1
        versionName = "1.0.0"
        pip {
            autoUpdate = false
            repositories {
                central {
                    setUrl("https://pypi.org/simple", "https://pypi.org/simple")
                }
            }
        }
    }
    packaging {
        fileName = "usage-example"
        // Required once a build type enables hot reload; nothing reads it until a server exists (SPEC §1.14).
        hotReload { serverHost = "https://localhost:8080" }
    }
    // The example build file's debug switch. It stages python-multiplatform's dev-agent marker and gives the
    // desktop `run` a port and a token (toolchain#105); `-Ppython.buildType=release` would do neither.
    buildTypes {
        getByName("debug") { enableHotReload = true }
        // The example build file's release is `compileLevel = "native"` or "mixed". example_py has no
        // @compiled function, so native would give it nothing to compile; this takes mixed: example_py as
        // .pyc only, the installed libraries as they are (#128, #132; CI's consumer job builds it with
        // -Ppython.buildType=release). native is covered by NativeLevelE2ETest (python-multiplatform#25).
        getByName("release") { compileLevel = "mixed" }
    }
    // compose = true (toolchain#150, Decision 19 (a), team lead 2026-12-09): pythonx-compose from PyPI and
    // python-multiplatform-compose from mavenLocal, both named in gradle.properties (docs/SPEC.md §1.16). The
    // Kotlin half goes to desktopMain: the module publishes no iOS or wasm variant yet.
    buildFeatures {
        metaclass = true
        compose = true
    }
}

// The desktop window draws the root `main.py` declares (toolchain#150 M1's window scenarios), so the Compose
// composables pythonx-compose calls are bound into Python: python-multiplatform's artefact walker over the
// desktop classpath, the list its notebook-e2e fixture uses minus the fork's design systems.
pythonBindings {
    // Stated since toolchain#193: the bindings plugin infers `app` from `com.android.application`, which
    // `:androidApp` applies now. This module still holds the generated table.
    role.set("app")
    artifactConfiguration.set("desktopCompileClasspath")
    artifactSourceSet.set("desktopMain")
    artifactIncludePackages.set(
        listOf(
            "androidx.compose.material3",
            "androidx.compose.foundation.layout",
            "androidx.compose.foundation.shape",
            "androidx.compose.ui.graphics",
            "androidx.compose.ui.res",
            "androidx.compose.ui",
            "androidx.compose.runtime.SnapshotStateKt",
            "androidx.compose.runtime.State",
            "androidx.compose.runtime.MutableState",
            "androidx.compose.foundation.text.input.TextFieldState",
            "androidx.compose.foundation.text.input.TextFieldStateKt",
            "python.multiplatform.compose.RememberSaveableKt",
        ),
    )
}

// The walker also writes composable thunks as bytecode (build/generated/pythonComposableThunks/desktopMain).
// python-multiplatform's bindings plugin puts that directory on desktopRuntimeOnly, which `run` uses, but
// Compose's createDistributable packages jars only, so the packaged app (desktop-e2e) failed with
// NoClassDefFoundError on `ArtifactFragment_..._Thunks`. Until that plugin packages them, the desktop jar
// carries them (reported to python-multiplatform, 2026-12-09).
tasks.withType<Jar>().matching { it.name == "desktopJar" }.configureEach {
    dependsOn("generatePythonArtifactBindings")
    from(layout.buildDirectory.dir("generated/pythonComposableThunks/desktopMain"))
}

kotlin {
    // The Android half as a library: AGP 9 does not apply `com.android.application` beside the Kotlin
    // Multiplatform plugin, so the application is `:androidApp` (toolchain#193). The Python plugin puts the
    // staged payload into this library's assets and native libraries, and turns `androidResources` on for it.
    android {
        namespace = "$group.toolchain.example.shared"
        // 37.1: Compose 1.13's Android artifacts ask for it in their AAR metadata.
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 1 }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()

        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    
    // No iosX64: Compose Multiplatform 1.11 publishes no iosX64 artifacts (Intel simulators are gone).
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Project"
            isStatic = true
        }
    }
    
    jvm("desktop")
    
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("Project")
        browser {
            val rootDirPath = project.rootDir.path
            val projectDirPath = project.projectDir.path
            commonWebpackConfig {
                outputFileName = "Project.js"
                devServer = (devServer ?: KotlinWebpackConfig.DevServer()).apply {
                    static = (static ?: mutableListOf()).apply {
                        // Serve sources to debug inside browser
                        add(rootDirPath)
                        add(projectDirPath)
                    }
                }
            }
        }
        binaries.executable()
    }
    
    sourceSets {
        val desktopMain by getting
        
        androidMain.dependencies {
            // CPython for Android; `--ez python-smoke true` (PythonSmoke.android.kt) runs it headless.
            implementation(libs.python.multiplatform)
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            // JetBrains' `components-*` modules (not published under `org.thisisthepy.compose`) name
            // JetBrains' Compose modules, a second Compose next to the fork's: on Android the manifest
            // merger stops on the namespaces the two share. Left out by hand, because the plugin at
            // 1.13.0-rc01-ext.2 does not replace them yet (compose-multiplatform-extended#78 does).
            for (components in listOf(compose.components.resources, compose.components.uiToolingPreview)) {
                implementation(components) {
                    exclude(group = "org.jetbrains.compose.runtime")
                    exclude(group = "org.jetbrains.compose.foundation")
                    exclude(group = "org.jetbrains.compose.animation")
                    exclude(group = "org.jetbrains.compose.ui")
                }
            }
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtime.compose)
        }
        iosMain.dependencies {
            // CPython for iOS; `--python-smoke` (PythonSmoke.ios.kt) runs it on a simulator.
            implementation(libs.python.multiplatform)
        }
        desktopMain.dependencies {
            // CPython for the desktop app; `--python-smoke` (PythonSmoke.kt) runs it headless.
            implementation(libs.python.multiplatform)
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
        }
    }
}

compose.desktop {
    application {
        mainClass = "$group.toolchain.example.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "$group.toolchain.example"
            packageVersion = (version as String).substringBefore("-")
        }
    }
}

// The wasm target's yarn lock lives in this build's gradle/ rather than a kotlin-js-store/ at the root
// (toolchain#62; the same decision as python-multiplatform #110).
plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnPlugin> {
    extensions.getByType<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootExtension>().apply {
        lockFileDirectoryProperty.set(layout.projectDirectory.dir("gradle"))
        lockFileNameProperty.set("wasm-yarn.lock")
    }
}
