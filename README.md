English | [한국어](https://github.com/thisisthepy/toolchain/blob/develop/docs/locale/README_ko.md)

<div align="center">

# toolchain

**Declare the Python half of your Kotlin Multiplatform app in Gradle, and ship it.**

[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-0f9d76.svg)](https://github.com/thisisthepy/toolchain/blob/develop/LICENSE)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1-7f52ff.svg?logo=kotlin&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.5-02303a.svg?logo=gradle&logoColor=white)
![Targets](https://img.shields.io/badge/targets-Android%20%7C%20iOS%20%7C%20Desktop-0f9d76.svg)

[Guide](https://thisisthepy.github.io/toolchain/index.html) · [Getting started](https://thisisthepy.github.io/toolchain/getting-started.html) · [Status](https://thisisthepy.github.io/toolchain/status.html) · [Ecosystem](https://thisisthepy.github.io/toolchain/ecosystem.html)

</div>

---

## 💡 Why

A Kotlin Multiplatform app that embeds Python has two builds to keep in step: the Kotlin one Gradle
already understands, and a Python one (interpreter version, packages, per-platform bundles,
assets) that it does not. `toolchain` is the Gradle plugin that closes the gap. You write one
`python { }` block next to your `kotlin { }` block; the build installs your Python dependencies,
bundles your code per target, and puts the payload where each platform's packaging step picks it up.

It does that by **delegating, not reimplementing**: dependency resolution and bundling are done by
[`pypackpack`](https://github.com/thisisthepy/pypackpack) (with `uv` underneath), and the payload is
run by [`python-multiplatform`](https://github.com/thisisthepy/python-multiplatform). `toolchain`
owns the Gradle vocabulary in between.

## ✨ Features

- 🧩 **One DSL block**: `compileSdk`, platforms, `buildTypes`, `sourceSets` and `packaging`, all
  inside `python { }`.
- 📦 **Real dependency installs**: `implementation("pkg")` and `integration("pkg")` become a real
  `uv add` through `pypackpack`.
- 🚀 **A task per variant**: every platform variant × build type gets its own
  `buildPython<Variant><BuildType>` / `packagePython<Variant><BuildType>`, and an unsupported one
  fails alone.
- 🔌 **Lands in the artifact**: the bundle is staged into the desktop jar's resources and the
  APK's `assets/`.
- 🧪 **Loud, not silent**: an unknown version string, an unmapped platform or an unsupported
  compile level is rejected with a message saying why, instead of compiling and doing nothing.
- 🐍 **`tcl` for Python users**: `tcl install <package>`, no Gradle project needed.

## 🚀 Quick start

`toolchain` and `pypackpack` are on Maven Central since 1 January 2027, the plugin's marker too. Add `mavenCentral()` to
`pluginManagement.repositories`, and have [`uv`](https://docs.astral.sh/uv/) on your `PATH`. `google()` is for Android only.

```kotlin
// settings.gradle.kts
pluginManagement { repositories { mavenCentral(); google() } }
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
```

| Coordinates | What |
|---|---|
| plugin id `org.thisisthepy.python.multiplatform` | the Gradle plugin; resolved via its marker on Maven Central |
| `org.thisisthepy.python.multiplatform:toolchain` | the plugin's implementation artifact |
| PyPI `toolchain-lite` | `tcl`, the command line for Python users (`uv tool install toolchain-lite`) |

Apply the plugin next to Kotlin Multiplatform and point it at a `pypackpack` package. This is
`usage-example/build.gradle.kts`, trimmed:

```kotlin
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)  // AGP 9
    id("org.thisisthepy.python.multiplatform") version "1.0.1"
}

python {
    compileSdk = PY3_15_0                       // the CPython python-multiplatform provides (3.15.0t)
    localLibraryPath = "src/commonMain/python"  // a pypackpack package: pyproject.toml + src/main/<pkg>
    packaging {
        fileName = "usage-example"
    }
}
```

```shell
./gradlew -p usage-example packagePython             # install → bundle → zip (usage-example/ is its own build)
./gradlew -p usage-example stagePythonBundle         # stage python/ for android, ios and desktop
```

> **Your Python is type-checked.** The build runs `typedpythonCheck` on your own modules before it bundles them, and a
> function without annotations stops it: write `def hi(name: str) -> str:`. Installed packages are not checked.

> **iOS, interim:** usage-example's Xcode phase (`usage-example/src/iosMain/install-python-phase.sh`) needs
> `PYTHON_MULTIPLATFORM_DIR` pointing at a python-multiplatform checkout for `Python.xcframework` and the
> stdlib, until python-multiplatform#90 ships that wiring in its published plugin.

> **Android on AGP 9:** AGP 9 does not apply `com.android.application` beside the Kotlin Multiplatform
> plugin, so the shared module applies `com.android.kotlin.multiplatform.library` and the application is a
> module of its own (`usage-example/androidApp`). Apply this plugin to the shared module only: the Python
> payload becomes that library's assets and reaches the APK with it. The application module needs one line,
> which the plugin cannot write from another module and warns about when it is missing:
>
> ```kotlin
> android {
>     androidResources { ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~" }
> }
> ```
>
> It is AGP's default without `<dir>_*`, which drops every Python package directory starting with `_`
> (numpy's `_core`). The dev agent's `INTERNET` permission follows the active Python build type in this
> layout: build a release APK with `-Ppython.buildType=release`.

Want one bundle per target? Declare platforms and build types:

```kotlin
python {
    android("android") { androidSdk = 24 }
    listOf(androidArm64(), androidX64())
    desktop()
    listOf(macosArm64(), linuxX64())
    buildTypes {
        getByName("debug") { compileLevel = "instant" }
    }
}
// → buildPythonAndroidArm64Debug, packagePythonMacosArm64Debug, …
```

Python only? Skip Gradle builds entirely:

```shell
uv tool install toolchain-lite
tcl install pythonx-compose
```

## 🧭 Architecture at a glance

```mermaid
flowchart LR
    A["build.gradle.kts<br/>python { }"] --> B["toolchain<br/>Gradle plugin"]
    T["tcl install"] --> P
    B -- "uv add" --> P["pypackpack<br/>BackendType.UV"]
    B -- "bundle" --> R["pypackpack<br/>BundleType.RESOURCE"]
    R --> S["build/pythonStaging/<br/>android · ios · desktop"]
    S --> J["desktop jar"]
    S --> K["APK assets/"]
    S -. "Xcode phase (manual)" .-> I["iOS app"]
    J & K & I --> M["python-multiplatform<br/>runtime"]
```

## 📊 Status

An honest summary: the full contract, item by item, is on the guide's
[Status page](https://thisisthepy.github.io/toolchain/status.html).

| Area | State |
|---|---|
| `compileSdk` parsing (alpha / rc / normal) | ✅ implemented |
| Platforms → target triples, Kotlin target cross-check, min SDK | ✅ implemented |
| `debug` / `release` and the per-variant task graph | ✅ implemented |
| `implementation` / `integration` dependencies via `uv`, per source set, installed for each variant's own triple into its bundle | ✅ implemented |
| Bundling via `pypackpack` at the `instant` level | ✅ implemented |
| `bytecode` compile level (`.pyc`; needs a `.venv` matching `compileSdk`) | ✅ implemented |
| `native` / `mixed` compile levels | ⏳ planned: rejected loudly today |
| Staging into the desktop jar and the APK | 🟡 partial: iOS is staged but not attached |
| Hot reload | ⏳ planned: not working yet on any platform (#103); a live connection to the running app replaces it |
| Code push | 🟡 partial: validation only, no upload |
| `buildFeatures { metaclass, compose }` | ✅ implemented: compose locations come from two Gradle properties |
| `embedLevel`, `projectFlavors`, `pip { }` | ⏳ planned |
| `tcl install` | ✅ implemented |

## 📖 Documentation

- **[Guide](https://thisisthepy.github.io/toolchain/index.html)**: concepts, task guides, status, in English and 한국어.
- **[한국어 README](https://github.com/thisisthepy/toolchain/blob/develop/docs/locale/README_ko.md)**

## 🤝 Contributing

Work here runs intent → spec → test → code: a behaviour change starts as a spec change, and its test
is written and seen failing before the implementation. The guide's
[contributing notes](https://thisisthepy.github.io/toolchain/status.html#contributing) say how to run the tests.

## 📄 License

[Apache-2.0](https://github.com/thisisthepy/toolchain/blob/develop/LICENSE) © 2024 thisisthepy
