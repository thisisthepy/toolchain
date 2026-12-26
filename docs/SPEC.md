# Specification

What `toolchain` does: the behavioural contract. Every item stays inside `docs/INTENT.md`; an item
that does not is listed at the end under **Outside intent: needs a decision**.

Each item carries a status:

- **implemented**: the behaviour exists in code *and* a test in this repository exercises it
  (the test file is cited).
- **partial**: some of the behaviour exists, or it exists but no test here exercises it. What is
  missing is said.
- **planned**: the example build file or an issue asks for it; the code does not do it (or only
  declares a DSL property that nothing reads).

Status was assigned on 2026-10-02 by reading `toolchain/src`, `tcl/src` (now `toolchain/src/cliMain`, #78) and their tests. No status
here comes from a roadmap, a commit message or an issue checkbox.

Paths below are abbreviated: `plugin/` = `toolchain/src/main/kotlin/org/thisisthepy/python/multiplatform/toolchain/`,
`ptest/` = the matching `toolchain/src/test/kotlin/...` directory, `tcl/` = `toolchain/src/{cliMain,cliTest}/kotlin/org/thisisthepy/python/multiplatform/tcl/`.

---

## 1. Plugin

### 1.1 Applying the plugin
Plugin id `org.thisisthepy.python.multiplatform`, implementation class `PythonPlugin`
(`toolchain/build.gradle.kts` `gradlePlugin { }`). Applying it creates the `python` extension
(`PythonExtension`) and registers the tasks of §1.10–§1.15 and §1.18, all in group `python`.
Consumers resolve the plugin and its marker (`org.thisisthepy.python.multiplatform:org.thisisthepy.python.multiplatform.gradle.plugin`)
from Maven Central (`mavenCentral()` in `pluginManagement.repositories`), falling back to `mavenLocal()`
after `./gradlew :toolchain:publishToMavenLocal` until a version is published (§1.19). The plugin depends on
`org.thisisthepy.python.multiplatform:packpack:1.0.1`, which this build looks for on Maven Central first
and then in `mavenLocal()`, limited to the `org.thisisthepy` groups.

**Status: implemented**. `plugin/PythonPlugin.kt`; `ptest/PythonPluginApplyTest.kt` applies the
plugin id to a ProjectBuilder project and checks the extension, every task name and type
(`installPythonDependencies`, `buildPython`, `packagePython`, `stagePythonBundle` and its
`Android`/`Ios`/`Desktop` tasks; `hotReloadPython` and `codePushPython` after evaluation), the
`python` group, and the `packagePython → buildPython → installPythonDependencies` chain. Resolving
the plugin from `mavenLocal()` is still exercised only by building `usage-example`.

### 1.2 `compileSdk`: the Python version
`compileSdk` accepts `X.Y`, `X.Y.Z`, `X.Y.Z-alpha[N]` or `X.Y.Z-rc[N]` and classifies it into
`PythonReleaseChannel { ALPHA, RC, NORMAL }`. `toReleaseString()` strips the channel to the `X.Y.Z`
form `pypackpack` accepts. A blank value is a silent skip; a malformed one fails configuration.

**Status: implemented**. `plugin/dsl/PythonVersion.kt`; `ptest/dsl/PythonVersionTest.kt`.

`compileSdk` takes either form the example build file writes, both with `=` (Gradle's Kotlin
assignment overloading on `PythonSdk`): a string, `compileSdk = "3.15.0"`, or a named constant,
`compileSdk = PY3_15_0`. Constants exist only for versions python-multiplatform provides a runtime
for (its pinned `pythonVersion`, 3.15.0t), so the example's `PY3_11_9_ALPHA` does not compile (INTENT §4.1). A string resolves to a provided version (`X.Y`
takes the newest `X.Y.*`). A string naming a version that is not provided would be built
automatically (INTENT §4.1), which is not available yet: the reason fails `buildPython…` (only
when there is a package to bundle), not the configuration.

**CPython 3.15t only (#76, #77).** The runtime is CPython 3.15t, free-threaded only across desktop,
Android and iOS (python-multiplatform #158, #163, #328). `PY3_14_7` and `PY3_13_0` are gone, and a
string naming a CPython before 3.15 (`"3.14.7"`, `"3.13"`) is refused as a GIL-only build, inside
`buildPython…` as above, with a message that points to `"3.15t"`. Test: `PythonSdkTest` (`a CPython
before 3_15 is refused as a GIL build, inside the task`).

`PythonReleaseServer.PUBLISHED` is `listOf("3.15.0t")`, and `PythonSdkVersion.PY3_15_0` has
`version = "3.15.0t"`. Every provided 3.15 spelling (`compileSdk = PY3_15_0`, `"3.15.0"`, `"3.15"`,
`"3.15t"`, `"3.15.0t"`) resolves to the free-threaded `3.15.0t` (`freeThreaded = true`,
`toReleaseString() == "3.15.0"`, `toWheelVersion() == "3.15.0t"`), because python-multiplatform
provides only the free-threaded CPython 3.15t runtime (#158, #163, #328). The trailing `t` never
reaches `toReleaseString()`; the agreement check with python-multiplatform's `pythonVersion` (§1.12)
still compares `X.Y.Z` **and the flavour** (`toWheelVersion()`, #76): `compileSdk` (`3.15.0t`) agrees
with a free-threaded python-multiplatform (`3.15.0t`) and is refused against a GIL python-multiplatform
(`3.15.0`), and a GIL `ResolvedPythonSdk` (`freeThreaded = false`) is refused against a free-threaded
python-multiplatform (`3.15.0t`), because `cp315t` and `cp315` wheels do not load on the other build.

The resolved version is also forwarded to every bundle as pypackpack's
`BundleRequest.pythonVersion` (`3.15.0t`; absent without `compileSdk`), which fixes the wheel tags
(`cp315-cp315t`). **Status: implemented**.
`ptest/bundle/BuildPythonArtifactTaskTest.kt`, `ptest/dsl/PythonSdkTest.kt`,
`ptest/dsl/PythonVersionTest.kt`. Needs a `packpack` in `~/.m2` built from pypackpack#77 or later
(the same `0.1.0` coordinates; CI publishes it from pypackpack `develop`).

**Status: implemented**. `plugin/dsl/PythonSdk.kt`; `ptest/dsl/PythonSdkTest.kt`,
`ptest/bundle/BuildPythonSdkRejectionTest.kt`; `usage-example` uses `compileSdk = PY3_15_0`.

**What `compileSdk` selects (#42).** `compileSdk` selects the Python version of the wheels that
go into `python/`: it is the `--python-version` of every per-target install (§1.10, #16). It does
not fetch or bundle an interpreter. **toolchain ships only `python/`**: the interpreter and the
stdlib belong to python-multiplatform, which links libpython into its binaries (Android JNI, the iOS
framework, desktop FFM) and ships the matching stdlib itself (Android
`assets/<abi>/lib/python3.X`, `PYTHONHOME`). A second interpreter from toolchain could differ from
the linked one even at the same version (iOS 3.14.6 against 3.14.7, for example), and the app would
carry two copies. The interpreter acquisition and `runtime/` bundling added for #18 (#40) were
removed for this reason.

**Status: implemented**. `ptest/TargetDependenciesTest.kt`, `ptest/PythonPluginTargetDependenciesTest.kt`,
`ptest/PythonPluginPythonOnlyTest.kt` (no `acquirePythonInterpreter…` task and no `runtime/` at
embedLevel 2; `--python-version` still follows `compileSdk`).

**Agreement with python-multiplatform's `pythonVersion` (#42).** At embedLevel 2 (§1.12),
python-multiplatform embeds the interpreter named by its `pythonVersion` (its `gradle.properties`),
so `compileSdk` must name the same `X.Y.Z`. `checkPythonVersionAgreement(compileSdk,
pythonMultiplatformVersion)` returns a rejection naming both versions when both are known and their
`X.Y.Z` or their flavour differ (a `pythonMultiplatformVersion` that is not a version is rejected
too); either side unknown means no check. The flavour travels as the trailing `t` of the version
string (`3.15.0t` is free-threaded, `toWheelVersion()`); python-multiplatform without a `freeThreaded`
statement counts as the GIL build, as its own `EmbeddedPythonVersion.parse` does. The rejection fails only that variant's `buildPython…` (with a package to
bundle), like the `compileSdk` rejection above. Levels 0 and 1 are not checked: python-multiplatform
embeds nothing there.

Where `pythonMultiplatformVersion` comes from, in order (`selectPythonMultiplatformVersion`):

1. the `python.multiplatform.pythonVersion` project property (`gradle.properties` or `-P`), when set;
   its spelling states the flavour (`3.15.0t` free-threaded, `3.15.0` the GIL build);
2. otherwise, when this build has a `:python-multiplatform` project, its `pythonMultiplatform`
   extension's `pythonVersion` and `freeThreaded` (type `python.multiplatform.gradle.EmbeddedPythonVersion`,
   python-multiplatform#61), read reflectively by name; that project is made to evaluate first
   (`evaluationDependsOn`);
3. otherwise, for a consumer of the **published** artifact (`org.thisisthepy:python-multiplatform*`,
   python-multiplatform#61, #95): the resolvable runtime classpath matching the variant's staging platform
   (`android`, `ios`, `desktop`, falling back to any runtime classpath declaring it) is resolved, so each
   variant is checked against its own platform's `python-multiplatform` artifact (#76, #140). The version is the
   resolved variant's module-metadata attributes `org.thisisthepy.python.version`
   and `org.thisisthepy.python.free-threaded`, else the jar resource
   `META-INF/python-multiplatform/python.properties` (`pythonVersion` and `freeThreaded`; inside an
   AAR's `classes.jar`). This resolves a configuration, so it runs only when 1 and 2 give nothing,
   and only for a level-2 bundle (#49);
4. otherwise unknown: no check, logged once.

**Status: implemented**. `plugin/PythonVersionAgreement.kt`, `plugin/PublishedPythonVersion.kt`;
`ptest/PythonVersionAgreementTest.kt` (the check and the precedence),
`ptest/PythonPluginPythonOnlyTest.kt` (the property and the extension reaching the bundling task, the
property winning, per-variant classpath agreement #140), `ptest/PublishedPythonVersionTest.kt` (a local
Maven repository with a fake python-multiplatform module: the metadata attribute, the jar-resource fallback,
the AAR's `classes.jar`, per-platform classpath selection, and the published source consulted last). An
included build's projects are not reachable through `rootProject.findProject`; such a build states the version
with the property. The flavour (#76): `PythonVersionAgreementTest` (`the flavour has to agree too`),
`PublishedPythonVersionTest` (`freeThreaded` from the resource, the attribute and the extension).
→ *Automatic build of a version python-multiplatform does not provide: **planned**, past 2026-11.*

### 1.3 `defaultConfig { versionCode, versionName, pip { … } }`
`pip { autoUpdate; repositories { central { setUrl(…) }; local { url = … }; jit { url; localRecipes { add(…) } } } }`,
spelled as the example build file spells it (INTENT §4.3), becomes options of the `uv add` that
`installPythonDependencies` runs and of every per-target `uv pip install` (§1.10):

| DSL | `uv add` option |
|---|---|
| `central { setUrl(a, b, …) }` | `--default-index a`; the other URLs, minus repeats of `a`, as `--index` |
| `local { url = … }` | `--find-links <dir>`; a `file:` URI becomes a path |
| `autoUpdate = true` | `--upgrade` |
| `jit { localRecipes { add(dir) } }` | no `uv add` option. Every per-target install (§1.10) goes through pypackpack's `CrossTargetInstaller` (pypackpack#168) instead (#152): the requirements are pinned for the target, the pins installed with `--only-binary :all:`, and each pin with no wheel for the target is built in pypackpack's cross build environment under `build/pythonCross/`, with its recipe when one of the directories has `<name>.toml` (keys as pypackpack's `[tool.ppp.recipes.<name>]`; format approved 2026-11-25, Decision 16). A relative directory resolves against the project directory; one that does not exist fails the install. The recipe files are task inputs. `jit { }` with no recipes still builds, without patches. |
| `jit { url = … }` | **rejected**: it names a recipe server, and none exists (Decision 16). The rejection fails `installPythonDependencies` and the per-target install tasks, each only when it has something to install. |

**Status: implemented**. `resolvePipArguments` / `resolvePipSettings` in
`plugin/dependency/lang/python/PipRepositories.kt`; `ptest/dependency/lang/python/PipRepositoriesTest.kt`
(including a real `uv add` sent to the declared index). `jit { localRecipes }` (#152): `partial`, unit tests
`PipRepositoriesTest` (directories resolved, `url` refused) and `InstallTargetDependenciesTaskTest` (the requirements
reach `CrossTargetInstaller` with the recipe directories, a missing directory fails); the real Android build of
numpy, safetensors, tokenizers and regex is torchnative's `examples/android` (torchnative#437).
`versionCode` / `versionName` are the Python payload's version (decided 2026-10-03): handed to every
`buildPython…` task and forwarded to pypackpack's `BundleRequest`, which records them in
`resource-manifest.json` as `"versionName"` / `"versionCode"` beside the package's own `"version"`.
Undeclared stays `null`: nothing is written, and no default is invented. Code push reads them later.
**Status: implemented**. `ptest/PythonPluginPayloadVersionTest.kt` (host and variant tasks),
`ptest/bundle/BuildPythonArtifactTaskTest.kt` (the real manifest).

### 1.4 Platforms
Declared directly inside `python { }`, as the example build file writes them:
`android("android") { androidSdk = 24 }`, `listOf(androidArm64(), androidX64())`, `ios { iosSdk = 14 }`,
`listOf(iosArm64(), …)`, `desktop()`, `listOf(macosX64(), …)`. Calling a variant function declares
that variant (the `listOf` only groups); a variant called without its platform block creates the
block with its defaults; a platform block may come before or after its variants; a variant
called twice is declared once. There is no `platforms { }` block.
Each variant maps to a `pypackpack` target triple and a Kotlin target name:

| Variant | Target triple | Kotlin target |
|---|---|---|
| `androidArm64` | `aarch64-linux-android` | `androidNativeArm64` |
| `androidX64` | `x86_64-linux-android` | `androidNativeX64` |
| `iosArm64` | `arm64-apple-ios` | `iosArm64` |
| `iosX64` | `x86_64-apple-ios-simulator` | `iosX64` |
| `iosSimulatorArm64` | `arm64-apple-ios-simulator` | `iosSimulatorArm64` |
| `macosX64` / `macosArm64` | `x86_64-apple-darwin` / `aarch64-apple-darwin` | same name |
| `linuxX64` / `linuxArm64` | `x86_64-unknown-linux-gnu` / `aarch64-unknown-linux-gnu` | same name |
| `mingwX64` | `x86_64-pc-windows-msvc` | `mingwX64` |

Android follows CPython's official Android support (PEP 738): `androidArm32()` and `androidX86()`
are **compile errors** (`@Deprecated(level = ERROR)`) whose message names the two supported
triples. An unknown name reaching the mapping is rejected with the supported list. A
declared variant whose Kotlin target is not enabled in the consumer's `kotlin { }` block produces a
**warning**, not a failure. `androidSdk`/`iosSdk` of `0` mean "undeclared"; negative values are
rejected; a declared value is forwarded to `pypackpack` as `BundleRequest.minSdk`.

**Status: implemented**. `plugin/dsl/DSLPlatforms.kt`, `plugin/dsl/DSLCore.kt`, `plugin/PythonPlugin.kt`;
`ptest/dsl/PythonExtensionPlatformDslTest.kt` (the example's declarations through `PythonExtension`),
`ptest/dsl/PlatformTargetMappingTest.kt`, `ptest/PythonPluginPlatformsTest.kt`,
`ptest/PythonPluginVariantGraphTest.kt`, `ptest/bundle/BuildPythonArtifactTaskTest.kt` (minSdk).

The shape is the example build file's (INTENT §4.2, decided). The example's 32-bit/x86 Android
variants predate the decision to follow CPython's Android support and are not built.

### 1.5 Build types
`buildTypes { getByName("debug") { … }; getByName("release") { … } }`. Only `debug` and `release`
exist; any other name throws. `debug` forbids setting `useCodeMinifier`, `excludeMetaclass` and
`enableCodePush` (setting them throws). Without a declared platform variant the active build type is chosen
by `-Ppython.buildType=<name>` (default `debug`); an undeclared name fails loudly.

**Status: implemented**. `plugin/dsl/DSLBuild.kt`, `resolveActiveBuildType` in `plugin/PythonPlugin.kt`;
`ptest/PythonPluginBuildTypeTest.kt`. (The debug-only setter rejections have no test: partial.)

### 1.6 `compileLevel`
Blank resolves to `instant`. `instant`, `bytecode`, `mixed` and `native` pass through to
`BundleRequest.buildLevel`; any other value is rejected. Rejection happens **inside the variant's task
action**, so `--continue` still builds every other variant.

`mixed` (toolchain#128) is `pypackpack`'s `ResourceBundler` with the meaning the user decided
(2026-10-03, recorded in pypackpack `docs/design/compile-slot.md` §4): the developer's modules ship as
bytecode and TypedPython's C is not applied; the libraries' prebuilt extensions, which arrive through
`libDirs` (each target's installed dependencies), ship as they are. For the developer's modules it
behaves exactly as `bytecode` (`debug` keeps the `.py`, `release` ships only `.pyc`), so it gets the
same `.venv` checks below, with messages naming `compileLevel 'mixed'`. toolchain fills no native field
of `BundleRequest`. `BundleResult.warnings` (for example the free-threading findings on a library
`.so`) are logged as Gradle warnings at every level.

`bytecode` is `pypackpack`'s `ResourceBundler`: `compileall -b` writes `foo.pyc` beside `foo.py`;
`debug` keeps the `.py`, `release` deletes it and ships only `.pyc`. It compiles with the interpreter
at `<dir>/.venv/{bin/python3,bin/python,Scripts/python.exe}`, the first found walking up from the
package directory. Before calling it, the task checks that interpreter
(`bytecodeInterpreterRejection`) and fails that variant when:

- **no `.venv` is found**: the message names the directory searched and two ways to make one:
  declare a dependency, so `installPythonDependencies` (`uv add`) creates `<package>/.venv`, or run
  `uv venv --python <X.Y>` there. toolchain does not create the venv itself: choosing and acquiring
  an interpreter is `pypackpack`'s work, and `uv venv` would replace a `.venv` that `uv add` made.
- **its minor version differs from `compileSdk`'s**: a `.pyc`'s magic number changes with every
  CPython minor release, so a 3.13 `.pyc` does not load on a 3.14 runtime. The venv's version is read
  from its `pyvenv.cfg` (`version =` from the stdlib `venv`, `version_info =` from `uv`/`virtualenv`).

**Status: implemented** (`instant`, `bytecode`, `mixed`). `resolveBuildLevel` and `compilesBytecode` in `plugin/PythonPlugin.kt`,
`bytecodeInterpreterRejection` in `plugin/bundle/BuildPythonArtifactTask.kt`; `ptest/PythonPluginBuildLevelTest.kt`,
`ptest/bundle/MixedLevelTest.kt` (real `compileall`: release has `.pyc` only for developer modules, a
`libDirs` extension is carried unchanged, debug keeps `.py`; a venv-less `mixed` is refused naming it),
`ptest/PythonPluginVariantGraphTest.kt`, `ptest/bundle/BytecodeLevelTest.kt` (real `compileall`:
debug has `.py` + `.pyc`, release has `.pyc` only; needs `python3` on `PATH`),
`ptest/dependency/lang/python/InstallDependenciesTaskTest.kt` (the `uv add` venv is found and read).

Known limits of the version check: it is skipped when `compileSdk` is not declared (nothing to
compare with), and when the venv has no readable `pyvenv.cfg` (a hand-made `.venv/bin/python3`
symlink, for example). In both cases the `.venv`'s own interpreter decides the magic number.
#### `native` (python-multiplatform#25; leader assignment 2026-11-21, in 1.0)

`native` ships the developer modules TypedPython compiles as CPython extensions, built by `pypackpack`'s
native slot (`ResourceBundler` at `buildLevel = "native"`). toolchain only gathers the inputs, in the
variant's task action:

- **The C.** `typedpython emit-c` (python-multiplatform `docs/design/typedpython.md` §4.3.2a) runs with the
  gate `typedpythonCheck` installed in `build/typedpython/venv`, over the package's `.py` files under its
  import root (`src/main`, else the package directory), with its cache and manifest under
  `build/typedpython/emit-c/<variant>/`. The v1 manifest maps onto `BundleRequest.nativeModules` and
  `notNativeModules` (`readTypedpythonEmitCManifest`), and its `runtimeInclude` (the TypedPython runtime headers,
  `tp_runtime.h`) goes to `nativeOptions.includeDirs` for every module; `pypackpack` warns for each module left
  interpreted.
- **The target's CPython.** `pypackpack`'s `installPython(<compileSdk X.Y.Zt>, <target>, installDir)` puts it
  in `build/pythonRuntime/<triple>/<version>/` (skipped when a readable tree is already there). It is read
  through `pypackpack`'s `targetPythonIn` (pypackpack#155), which knows every layout `installPython` writes:
  `cpythonIncludeDir` = the directory with `Python.h` (`include/python<X.Y>t`, Android's `prefix/include/...`,
  iOS's `Python.framework/Headers`, Windows' `include/`), `extensionSuffix` = `EXT_SUFFIX` (Windows:
  `.cp<XY>t-win_<arch>.pyd`), and `cpythonLibDir`/`cpythonLibraryName` = what the extension links: Android's
  `lib/libpython<X.Y>t.so`, Windows' `libs/python<XY>t.lib`, iOS's XCframework slice holding `Python.framework`
  (no library name). `pythonAbi` = `compileSdk`'s `X.Y`.
- **The bytecode of the rest.** `ResourceBundler` byte-compiles every module that did not become an
  extension (an empty `__init__.py` too) at `native` as at `bytecode`, so `native` gets the same `.venv`
  checks (`compilesBytecode`, `bytecodeInterpreterRejection`), with messages naming `compileLevel 'native'`.
- **Refused, that variant only, naming the fix:** no `.venv` interpreter, or one of another minor version
  (above); no `compileSdk`; no gate (`typedpythonCheck` skipped or
  failed); an `emit-c` failure (its output); a compiled module that is not a `.py` under the import root;
  a CPython tree without `Python.h`, `EXT_SUFFIX` or Android's `libpython`. Targets the native slot does not
  build (iOS, Windows, wasm today) are refused by `pypackpack`'s `checkSupport` in its own words.

**Status: implemented.** `NativeLevel.kt`, `BuildPythonArtifactTask.nativeLevelInputs`; `ptest/bundle/NativeLevelTest.kt`
(manifest mapping and refusals, the `emit-c` command, both runtime layouts and their refusals, the request
forwarding), `PythonPluginBuildLevelTest`. End to end: `ptest/bundle/NativeLevelE2ETest.kt` (opt-in,
`TOOLCHAIN_NATIVE_E2E=1`; CI's `consumer` job runs it) bundles the fixture `src/test/resources/native-e2e/`
(one `@compiled` function, the typedpython teammate's) at `native` for the host through a real Gradle build,
imports `demo.kernel` with the installed 3.15t interpreter, requires it to load from an extension and to print
`expected.txt`; the same fixture at `bytecode` must fail that extension check. The fixture declares no
dependency, so the test makes the `.venv` both levels compile with (`uv venv --python 3.15t`). This is #25's criterion (team
lead 2026-11-21 21:15, Decision 5 (a): in toolchain rather than python-multiplatform's sample, which does not
apply this plugin). That CI step passes, and since toolchain#179 it fails unless the test ran and passed (Test run
48235852400, 2026-12-09).

### 1.7 `useCodeMinifier`, `excludeMetaclass`
Both are declared on `ReleaseBuildType` (`debug`'s setters throw, §1.5).

`excludeMetaclass = true` leaves `commonMain`'s `metaDirs` out of that build type's bundle tasks
only: `buildPython<Variant><BuildType>` for each variant of it, and the host `buildPython` when it is
the active build type (`-Ppython.buildType`). Other build types keep them (§1.16 `metaclass` aside).

**Status: implemented** (`excludeMetaclass`). `resolveBundledMetaDirs` in `plugin/BuildFeatures.kt`;
`ptest/BuildFeaturesTest.kt`, `ptest/PythonPluginBuildFeaturesTest.kt`.
→ *`useCodeMinifier`: declared, read by nothing. **planned**, blocked on `pypackpack` (no minifier).*

### 1.8 Per-variant task graph
When at least one platform variant is declared, every variant is crossed with every declared build
type (or `debug` alone if none is declared). Each pair gets
`buildPython<Variant><BuildType>` and `packagePython<Variant><BuildType>`, writes to
`build/pythonBundle/<variant>-<buildType>/`, and zips to
`build/distributions/<fileName>-<variant>-<buildType>.zip`. `buildPython` and `packagePython` become
lifecycle tasks (their own action is skipped). Without a declared variant there is exactly one
host-target chain, as before.

**Status: implemented** (resolution and naming). `resolveVariants`, `PythonVariant`;
`ptest/PythonPluginVariantGraphTest.kt`. The task registration itself is untested here.

### 1.9 Source sets
`sourceSets { val commonMain by getting { srcDirs(…); metaDirs(…); libDirs(…) } }`. The three
directory functions are accepted only on `commonMain` and throw elsewhere. The package directory is
`localLibraryPath` if set, else the **first** `commonMain.srcDirs` entry, else none (bundling and
installation are skipped). Every `metaDirs` and `libDirs` entry is forwarded to `pypackpack` as
`BundleRequest.metaDirs` / `libDirs`: `metaDirs` subject to `buildFeatures { metaclass }` and
`excludeMetaclass` (§1.16, §1.7).

The `by getting { … }` block is applied at declaration (`provideDelegate`), so it takes effect even if
the property is never read (issue #35); see `SourceSetGettingDelegateTest`.

**Status: implemented**. `resolvePackageDir`, `resolveMetaDirs`, `resolveLibDirs`;
`ptest/PythonPluginSourceSetTest.kt`, `ptest/bundle/BuildPythonArtifactTaskTest.kt`.

### 1.10 Dependencies and `installPythonDependencies`
`dependencies { implementation("pkg"); integration("pkg") }` in a source set. Two installations
read these declarations.

**Into the package's venv: `installPythonDependencies`.** All source sets' `implementation` **and**
`integration` entries are flattened into one list and installed into the package directory through
`pypackpack`: `BackendInterface.create(BackendType.UV)` → `addDependencies(…, workingDir = packageDir)`
(a real `uv add`). This records the dependencies in the package's `pyproject.toml` and leaves the
`<package>/.venv` that `compileLevel = "bytecode"` compiles with (§1.6). It does not feed a bundle. An
empty list or no package directory is a skip, not a failure. A platform variant's `buildPython<Variant>` depends on it only
when the variant's compile level reads that venv, `bytecode`, `mixed` or `native` (they run `compileall` with its
interpreter); an `instant` variant, the debug default, does not, and a value that is not a level keeps it (its own
task refuses that value). Decision (a), team lead 2026-11-27, after torchnative's debug build failed on a
dependency without a host wheel. `ptest/PythonPluginTargetDependenciesTest.kt` (`a variant depends on the host
install only when its compile level reads the venv`). The host chain's `buildPython` (no platform variant) still
depends on it.

**Per target: `installPythonDependencies<Set>`.** What reaches a bundle is installed separately,
once per *dependency set*: a platform variant crossed with a flavor (§1.17). The build type is not
part of it, because it changes neither the requirement list nor the triple, so `debug` and `release`
share one install.

- A set reads `commonMain`, then its family's source set: `androidMain`, `iosMain` or `desktopMain`
  (macOS, Linux and Windows are one `desktopMain`, as they are one staging destination, §1.13),
  then `<flavor>Main`. Entries keep that order; repeats are dropped. `buildFeatures { compose }` adds
  `pythonx-compose` to every set (§1.16).
- The task (`installPythonDependenciesAndroidArm64`, `…AndroidArm64Free`) clears
  `build/pythonDeps/<set>/` (`androidArm64`, `androidArm64-free`) and calls `pypackpack`'s
  `UVBackend.installDependenciesToTarget(targetDir, pythonPlatform = <the variant's triple>, extraArgs,
  workingDir, requirements = <the set's list>)`: `uv pip install <requirements…> --target <dir>
  --python-platform <triple>` (pypackpack#36). The list goes to `uv` as arguments; nothing is
  written. `uv` runs in the task's temporary directory (`build/tmp/<task>/`), outside the install
  directory.
- Options: the `pip { }` repositories (§1.3), `python-version` = `compileSdk`'s `major.minor` (wheel
  tags carry the CPython ABI), for a free-threaded `compileSdk` also `python` = `X.Yt` (#134: uv
  rejects `--python-version 3.15t`, and `3.15` alone selects `cp315` GIL wheels; a free-threaded
  interpreter makes it select `cp315t`), and `only-binary = :all:` (no sdist is built with the host
  compiler).
  A requirement with no wheel for the triple fails that set's task with uv's message, which names it.
- Every bundle task of the set (§1.11) lists `build/pythonDeps/<set>/` **first** in `libDirs` and
  depends on the task, so a declared `libDirs(…)` tree overrides an installed file.
- Without a platform variant the host chain does the same: `installPythonDependenciesHost`,
  `commonMain` + `desktopMain`, the host triple, `build/pythonDeps/host/`.
- Dependencies in a source set no set reads (`androidArm64Main`, `fooMain`, or `<flavor>Main` with no
  such flavor) fail every per-target task with a message naming it, instead of reaching no bundle.
- Task inputs are the requirement list, triple, options and rejections; the output is the directory.
  `pip { autoUpdate = true }` makes the task never up to date. No package directory skips the task.

**Status: implemented**. `plugin/dependency/lang/python/InstallDependenciesTask.kt`,
`plugin/dependency/lang/python/InstallTargetDependenciesTask.kt`, `plugin/TargetDependencies.kt`;
`ptest/PythonPluginDependencyTest.kt`, `ptest/TargetDependenciesTest.kt` (source-set selection per
family and flavor, options, rejection), `ptest/PythonPluginTargetDependenciesTest.kt` (tasks,
install directories, `libDirs` and dependencies on an applied plugin),
`ptest/dependency/lang/python/InstallDependenciesTaskTest.kt` and
`ptest/dependency/lang/python/InstallTargetDependenciesTaskTest.kt` (a real install of `six` for
`aarch64-linux-android`; both need `uv` and network). CI's consumer job checks that usage-example's
`iniconfig` is in the bundle and the zip.
→ *Known limits: without `compileSdk` no `python-version` is passed and uv uses the interpreter it
finds. `installPythonDependencies` still `uv add`s every source set for the host, so a package with
no host wheel fails it even if only `androidMain` declares it; a platform variant runs it only at `bytecode`,
`mixed` and `native`, so this stops a release build of such a package, not an `instant` debug one. `pypackpack`'s `ResourceBundler` drops
`.pyd` files and directories named `build`/`dist`, so a Windows extension module does not reach a
`mingwX64` bundle.*

**`KLIBDEPENS` check.** `installPythonDependencies` also carries the `integration` entries on their own (`integrationsList`). After the install it
looks in the package directory's venv (`<package dir>/.venv`: `lib/python3.X/site-packages`, or
`Lib/site-packages` on Windows) for each integration's `<name>-<version>.dist-info/` directory, matching
the name under PEP 503 normalization (case-insensitive; runs of `-`, `_`, `.` equal; version specifiers,
extras and markers in the spec are ignored). A package whose dist-info has no `KLIBDEPENS` file (or that
is not found) gets a warning naming it and suggesting `implementation(...)`; it is never a failure. If no
`site-packages` exists the task warns that it cannot check.
*Assumption:* no repository defines `KLIBDEPENS`; it is taken to be a file of that name inside the
wheel's `*.dist-info/` directory, and only its presence is checked, not its content.

KLIBDEPENS check (**Status: implemented**) `plugin/dependency/lang/python/InstallDependenciesTask.kt`;
`plugin/dependency/lang/python/KlibDepens.kt`; `ptest/PythonPluginDependencyTest.kt`,
`ptest/PythonPluginIntegrationListTest.kt`, `ptest/dependency/lang/python/KlibDepensTest.kt` (fake
site-packages trees), `ptest/dependency/lang/python/InstallDependenciesTaskTest.kt` (needs `uv` and network).

### 1.11 Bundling: `buildPython`
Builds a `pypackpack` `BundleRequest` (package dir, target triple, build type, build level, output
dir, `overwrite = true`, minSdk, metaDirs, libDirs) and calls
`BundlerInterface.create(BundleType.RESOURCE).bundle(request)`. `libDirs` is the task's
dependency set's `build/pythonDeps/<set>/` (§1.10) followed by the declared `libDirs(…)` (§1.9), so
the installed packages land in `python/` beside the app's modules. The result is `python/` plus a
`resource-manifest.json`. A failure becomes a `GradleException`. No package directory: the output
directory is created empty and `pypackpack` is not called.

**Status: implemented**. `plugin/bundle/BuildPythonArtifactTask.kt`;
`ptest/bundle/BuildPythonArtifactTaskTest.kt`.

### 1.12 Packaging: `packagePython`
Zips the bundle directory to `build/distributions/<fileName>.zip` (or `<fileName>-<variant>.zip`).
Fails if the bundle directory does not exist.

**Status: implemented**. `plugin/bundle/AssemblePythonPackageTask.kt`;
`ptest/bundle/AssemblePythonPackageTaskTest.kt` runs the real task's action: the archive name and
location for the aggregate and a variant task, the zip entries, and the failure when the bundle
directory is missing.
`packaging { embedLevel }`: 0 no interpreter, 1 the app uses an external interpreter, 2
python-multiplatform embeds the interpreter. **toolchain ships no interpreter at any level**: the
bundle and the zip hold `python/` (and `resource-manifest.json`) only (§1.2). The level is resolved
per packaging task by `resolveEmbedLevel(declared, override, platformFamily)` (the family is
`Platforms.getPlatformFamily` of the variant's target; the host chain uses the host's family):

| family | 0 | 1 | 2 |
|---|---|---|---|
| macos, linux, windows | 0 | 1 | 2 |
| android, ios (sandboxed, no system Python) | raised to 2, warning | raised to 2, warning | 2 |

The `python.embedLevel` property (`gradle.properties` or `-P`) overrides the DSL value and is then
raised the same way. A value outside 0..2, or not a number, fails configuration naming the property.
Each packaging task carries the resolved level as an `@Input`, logs it, and writes
`<archive>.embed.json` beside the zip: `embedLevel`, `platformFamily`, `warning` and
`interpreterVersion`: the version the app expects (`expectedInterpreterVersion`): the `compileSdk`
release at levels 1 and 2 (at 2, the one python-multiplatform is expected to embed), otherwise, or
with no or a rejected `compileSdk`, `null`. The level never changes the payload. At level 2,
`compileSdk` is checked against python-multiplatform's `pythonVersion` (§1.2).

**Status: implemented**. `ptest/EmbedLevelTest.kt`, `ptest/PythonPluginEmbedLevelTest.kt`,
`ptest/PythonPluginPythonOnlyTest.kt` (zips a level 2 variant bundle, finds `python/` and no
`runtime/`, and reads its record).

### 1.13 Staging into the app: `stagePythonBundle{Android,Ios,Desktop}`
Copies the bundle's `python/` subtree (never the manifest) into
`build/pythonStaging/<android|ios|desktop>/python/`, deleting what a previous run staged first. The
bundle payload is a declared input, so a changed package re-stages. One variant is chosen per
destination: only variants of the active build type; desktop prefers the host's own triple, else the
first declared; Android and iOS take the first declared. A destination with no matching variant
stages nothing.

`python/` is all toolchain stages, at every `embedLevel`: the interpreter and the stdlib reach the app
through python-multiplatform, which links libpython and ships the matching stdlib itself (§1.2, #42).

**Status: implemented** (copy rule and selection). `plugin/bundle/StagePythonBundleTask.kt`,
`selectStagingVariants`; `ptest/bundle/StagePythonBundleTaskTest.kt`, `ptest/PythonPluginStagingTest.kt`.

Hand-off to the platform's packaging step:

- Desktop: the staged root is added to the JVM target's `<target>ProcessResources`, so the payload
  is in the desktop jar. **implemented**: `ptest/PythonPluginAttachmentTest.kt` (Kotlin
  Multiplatform with `jvm("desktop")`: `stagePythonBundleDesktop` is a dependency of
  `desktopProcessResources` and the staged file is among its sources). Not tested: the fallback for
  a `<target>ProcessResources` that is not a `Copy` task (dependency plus warning), and the built jar
  itself.
- Android: the staged root is added to `android.sourceSets.main.assets` (reflectively), so the
  payload is in the APK's `assets/`. **implemented**: `ptest/PythonPluginAttachmentTest.kt` applies the
  real `com.android.application` (AGP 9.2.0, test classpath only) and checks the staged root is a
  `main` asset source directory. AGP creates `merge*Assets` only against an Android SDK, which
  `:toolchain:test` does not require, so the CI job `android-e2e` (which has one) checks the rest: in
  `usage-example`'s task graph `mergeDebugAssets` runs after `stagePythonBundleAndroid`, and the built debug APK
  holds `assets/python/example_py/__init__.py` and `assets/python/iniconfig/__init__.py` (toolchain 1.0 scope,
  owner 2026-11-21: no scope cuts).
- AGP 9's layout (#193; Decision A, team lead 2026-12-13). `com.android.kotlin.multiplatform.library` is a third
  Android plugin the staging attaches to: its module has no `android.sourceSets` and no `preBuild`, so the staged
  root and the runtime libraries root are added to its one variant with `sources.assets` and `sources.jniLibs`
  (`addStaticSourceDirectory`, reflectively) and the merge tasks depend on the stage tasks. Assets belong to that
  plugin's Android resources, off by default, so the plugin sets `androidResources.enable = true` and logs one
  line. The application that packages the library is another module: the plugin cannot remove `<dir>_*` from its
  `ignoreAssetsPatterns` (#166 below), so the application's build file writes the pattern, and every
  `com.android.application` module of the build that still has the entry gets one warning naming the line. The
  variant has no build type, so the dev agent's INTERNET permission (§1.14) follows the active Python build type
  alone: a release APK built under the release Python build type has none. That plugin merges its main manifest
  only (a manifest added to `sources.manifests` never reached the merged one, AGP 9.2.0), so the permission is a
  transform of the library's merged manifest (`addPythonDevAgentInternetPermission`, `SingleArtifact.MERGED_MANIFEST`),
  registered only when the active Python build type enables hot reload. `usage-example` is this layout
  (the root project and `:androidApp`). `ptest/PythonPluginKotlinMultiplatformAndroidTest.kt` (real AGP).
- Android asset directories starting with `_` (#166; Decision (a), team lead 2026-11-27). AGP's default
  `ignoreAssetsPatterns` (`!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~`, sdk-common's
  `PatternBasedFileFilter`, AGP 8.5) has `<dir>_*`, so `merge*Assets` dropped every staged Python directory whose
  name starts with `_` (torch's `_dynamo`, numpy's `_core`) and the app failed with "No module named". When the
  plugin stages an Android payload (an Android application or library plugin is applied), it removes that one
  entry from `android.androidResources.ignoreAssetsPatterns` once the app's DSL is final
  (`androidComponents.finalizeDsl`, reflectively). Every other pattern stays, the app's own included, and an app that
  set none gets AGP's default without that entry. It logs one line naming the removed entry and why. **Side effect:**
  AGP applies the patterns to the whole app, so the app's own non-Python asset directories starting with `_` are
  packaged too. A missing surface is a warning naming the consequence. `ptest/PythonPluginAndroidAssetsPatternTest.kt`
  (real AGP: `mergeDebugAssets` and `mergeReleaseAssets` apply AGP's defaults without `<dir>_*`; an app's own patterns
  keep their order and lose only that entry). android-e2e checks the debug APK holds
  `assets/python/example_py/_private/__init__.py` (a fixture package in `usage-example`). Run locally (2026-11-27):
  without the change that file is missing from the APK, with it the file is there. **implemented**.
- Android native runtime libraries (#155; Decision 20 (a), approved by the leader 2026-11-25): an
  extension the cross build compiles with C++ needs `libc++_shared.so`, and neither a wheel nor the Android
  CPython ships it. `stagePythonAndroidRuntimeLibraries` (group `python`) runs after
  `stagePythonBundleAndroid`.
  - It clears `build/pythonStaging/androidJniLibs/`.
  - For each NDK runtime library that a staged `.so` needs and the payload does not carry, it copies the
    NDK's copy into `androidJniLibs/<abi>/` (`arm64-v8a`, `x86_64`). pypackpack's `androidRuntimeLibraries`
    (pypackpack#172) decides which libraries. The NDK is the one the jit cross build uses (see the NDK lookup
    item below), so the copy comes from the NDK the jit-built wheels were linked against.
  - A needed library with no NDK found fails the build. The message names the library and the `.so` that
    needs it.
  - The directory is added to `android.sourceSets.main.jniLibs` (reflectively), and `merge*JniLibFolders`
    depends on the task, so AGP packages it into the APK's `lib/<abi>/`.

  **implemented**: `plugin/bundle/StageAndroidRuntimeLibrariesTask.kt`;
  `ptest/bundle/StageAndroidRuntimeLibrariesTaskTest.kt` (needed: the NDK's copy under its ABI; not needed:
  nothing, and an earlier copy removed; no NDK: the build fails) and `ptest/PythonPluginAttachmentTest.kt`
  (the root is a `main` jniLibs source directory and the task runs after `stagePythonBundleAndroid`).
  Not tested here: a device load. torchnative's example checks that on its Galaxy Z Flip4.
- Android NDK lookup (#181): the jit cross build (`pip { jit { } }`, its Meson cross files) and
  `stagePythonAndroidRuntimeLibraries` use the same NDK, found even when the Gradle daemon or IDE has no NDK
  variable, in this order: `ANDROID_NDK_HOME`, else `ANDROID_NDK_ROOT`; else the newest `ndk/<version>` of the SDK
  named by `ANDROID_HOME` or `ANDROID_SDK_ROOT`; else of `sdk.dir` in the root project's `local.properties`.
  `resolveAndroidNdk` fills in those variables and calls pypackpack's `CargoEnvironment.locateNdk`; the result is
  each task's `ndkPath` input, so a different NDK re-runs them. No NDK anywhere leaves `ndkPath` unset, and a build
  that needs one fails as before. **implemented**: `plugin/AndroidNdk.kt`; `ptest/AndroidNdkTest.kt` (local.properties
  alone gives its newest NDK; the NDK variables win over the SDK; the SDK variable wins over local.properties; none
  gives null; the jit `NDK` returns the resolved root; both tasks carry `ndkPath`).
- iOS: toolchain stages and exposes the path; python-multiplatform (#59) owns the Xcode build phase
  that attaches it. `stagePythonBundleIosForXcode` (group `python`) depends on `stagePythonBundleIos`
  and prints exactly one line `PYTHON_PAYLOAD_DIR=<absolute path>` (stdout, visible under `--quiet`).
  It fails with a reason when no iOS variant of the active build type exists, or the staged
  `build/pythonStaging/ios/python/` is missing or empty (no package configured). It never copies into
  the `.app`. With python-multiplatform, its `tools/xcode/install-python.sh` is the single phase that
  copies `python/` (and the stdlib): it takes `PYTHON_PAYLOAD_DIR` (or `PYTHON_PAYLOAD_TASK` within its
  own Gradle root); usage-example's `usage-example/src/iosMain/install-python-phase.sh` computes the directory
  with this task and passes it. Exactly one Xcode phase may copy `python/`. Wiring by hand without
  python-multiplatform: the guide's staging page has the safe phase snippet (capture, parse, check
  the directory, then `rsync --delete`); the repository no longer ships it as a script (#62).
  **partial**: `xcodePayloadLine`, `ptest/bundle/StagePythonBundleIosForXcodeTaskTest.kt`,
  `ptest/bundle/StagePythonPayloadScriptTest.kt`; the actual Xcode build is ios-e2e's (`test-ios.yml`: `xcodebuild`
  runs `install-python-phase.sh`, then checks the `.app` holds `python/example_py`, `python/iniconfig`,
  `python-multiplatform-home/lib` and `Python.framework`, and runs it on a simulator). Not tested: a device build.
- Putting the staged `python/` on `sys.path` at run time is `python-multiplatform`'s side.

### 1.14 Hot reload: `hotReloadPython`
`packaging { hotReload { serverHost; redirectErrorStream; cert { keyStore | autoGenerate } } }` is
validated when any build type sets `enableHotReload = true`: `serverHost` must be non-blank, and
`keyStore` and `autoGenerate` are mutually exclusive.

**Hot reload goes over the live channel (toolchain#150 M2; `docs/design/live-connection.md` §4 and M2).**
`hotReloadPython` sends changed Python files to the running debug app's dev agent with its `push` request; the
agent writes them into its overlay and re-imports the modules among them. It replaces the old `adb push` of every
`.py` to `/data/local/tmp/<fileName>/python/…` plus an `am broadcast` of `org.thisisthepy.python.RELOAD_PYTHON`,
which python-multiplatform never received (#103); that path and `hotreload/WatchAndPush.kt` are removed, and no
`adb push` runs. With hot reload enabled:

- the destination is `-Ppython.hotReloadTarget=<name>`, the name of a connection file under
  `build/pythonDevAgent/` (`android`, `ios`, or a desktop run task such as `run`); without it, `android` when the
  project stages Android, else `run`. `android` and `ios` push the Android and iOS stagings, any other name the
  desktop staging. The task depends on that staging (so what is pushed is what a fresh build would carry, with
  pypackpack deciding the payload), and `android` also on `connectPythonAndroid`. A missing connection file fails
  naming it and the task that writes it;
- the files are the staged payload's `.py` files (`python/`, paths relative to it, UTF-8). Only those whose
  SHA-256 differs from the app's copy are pushed (Decision (b), team lead 2026-11-27). The app's copy is read once
  per running app with one `execute` that hashes, for each staged path, the first match on the app's `sys.path`
  (the overlay comes first), prints them as JSON and leaves no name in `__main__`. The result is cached in
  `build/pythonDevAgent/<name>.digest.json` keyed by the port, a SHA-256 of the token (never the token) and the
  agent's `pid` from `hello`, and each push updates it; another `pid` (the app restarted) or token reads it again.
  A dependency the app already has is therefore never pushed, and an edited app file is;
- nothing to push prints that and sends no `push`. A `push` whose `done` is not `ok` fails with the agent's
  `ename` and `evalue`; the modules it re-imported are printed (`reloaded`). A staging without `.py` files (a
  `bytecode` or `native` build level) fails saying hot reload needs source;
- watch mode is Gradle's own: `./gradlew hotReloadPython --continuous` re-runs it when a source changes.

Disabled, the task prints how to enable it. `ptest/PythonPluginHotReloadTest.kt` (the validation; the disabled
task only prints its guide; with an agent stand-in: the first run reads the app's digest once and pushes only the
edited app file, not an unchanged dependency; a second run uses the cache and pushes only the next edit; nothing
changed sends no push; a restarted app is read again; a missing connection file fails naming it; a refused push
fails), `ptest/hotreload/HotReloadPlanTest.kt` (the comparison). `.github/scripts/live/hot_reload_check.sh`, run by
android-e2e's `m2_android.sh`, ios-e2e's `m3_ios.sh` and desktop-e2e (against the packaged app, whose connection
file it writes as `build/pythonDevAgent/e2e.json`, so `-Ppython.hotReloadTarget=e2e` pushes the desktop staging), edits a module of the installed app, runs `hotReloadPython`
and checks the running app sees the change, then that a second run pushes nothing. desktop-e2e also checks the
developer's own desktop path (toolchain#184): `.github/scripts/live/desktop_run_hot_reload.sh` starts `./gradlew run`
under Xvfb, waits for the `build/pythonDevAgent/run.json` the plugin writes and for the agent to listen, and runs the
same check with `-Ppython.hotReloadTarget=run`, a second Gradle build pushing while `run` is still running. Run
locally on macOS (2026-12-09): it pushed only the edited module, read the new value back and pushed nothing the
second time; with the `run` task's agent launch removed it fails (no `run.json`). Run locally (2026-11-27) with
python-multiplatform's develop on one arm64 emulator (API 36), on an iOS 26.5 simulator and against the packaged
macOS app: each read the digest of
the 5 staged `.py` files once, pushed and re-imported only the edited module, read the new value back, and pushed
nothing the second time. With `hotReloadPushPlan` mutated to push every staged file, the desktop check fails
(all 5 files pushed). **Status: implemented**: green in CI on android-e2e, ios-e2e and desktop-e2e (the packaged
app and `./gradlew run`), Test runs 48220736558 and 48235852400 (2026-12-09).

**The dev agent's launch (toolchain#105).** The active Python build type's `enableHotReload` (the example build
file's `debug`) is the build-time switch for python-multiplatform's dev agent (its SPEC L-12). With it:

- every `stagePythonBundle*` writes `python_multiplatform_devagent.enable` at the root of the staged `python/`
  payload. The runtime starts no agent without that marker, so a build type without `enableHotReload` (a
  release) opens no port even when its process is started with the variable. The marker is an `@Input` of the
  stage task, and the clean sync removes it when the build type changes;
- the desktop run tasks (Compose's `run`, a JVM target's `<target>Run`) get, before each run, a free loopback
  port and a 32-byte random token (43 URL-safe characters, python-multiplatform's minimum). They are passed
  as `PYTHON_MULTIPLATFORM_DEV_AGENT=port=<n>;token=<t>` and written to `build/pythonDevAgent/<task>.json`
  (`{"host", "port", "token"}`, owner-only on POSIX) for the laptop side to read;
- the Android and iOS stagings write the request into the marker instead (`port=<n>;token=<t>`, the
  variable's form), because the OS launches a mobile app and passes it no variable (#150 M2 and M3; Decision 15
  (a), team lead 2026-11-25). The port and token are made once and kept in `build/pythonDevAgent/android.json`
  and `ios.json` (an `@OutputFile` of the stage task): the installed app holds them until it is reinstalled, so
  a rebuild does not change them, and deleting the file (or `clean`) makes a new pair. The token is fixed per
  build directory rather than per launch; the agent listens on loopback only and only in a debug build. The
  desktop marker stays empty;
- `connectPythonAndroid` runs `adb forward tcp:<n> tcp:<n>` for `android.json`'s port, after which `tcl connect`
  and the proxy kernel take `android.json` as they take `run.json` on desktop. `adb` is `platform-tools/adb`
  under `ANDROID_HOME`, `ANDROID_SDK_ROOT` or `local.properties`' `sdk.dir`, else `adb` on `PATH`
  (`ANDROID_SERIAL` picks the device). A missing connection file fails naming it, before `adb` runs. The iOS
  simulator shares the laptop's loopback, so `ios.json` needs no forward.
- the AGP variants whose build type is that active build type merge `build/pythonStaging/androidDevAgent/AndroidManifest.xml`,
  which declares `android.permission.INTERNET` and nothing else (#162; Decision (a), team lead 2026-11-27). Android
  refuses a socket, even on loopback, to an app without it, so the agent would fail with `[Errno 1] Operation not
  permitted`. python-multiplatform's AAR serves debug and release alike and cannot declare a debug-only permission.
  Other variants (a release) get nothing from the plugin, and an app that declares INTERNET itself still merges to
  one entry. It goes through `androidComponents.onVariants` and `sources.manifests.addStaticManifestFile` (AGP 8.3+),
  reflectively, and a missing surface is a warning naming the consequence.

`ptest/devagent/DevAgentLaunchTest.kt` (the switch, the token, the variable's form, the connection file's
permissions, a mobile launch kept across calls and replaced when invalid, the `adb` command and its lookup,
`connectPythonAndroid`'s forward and refusals), `ptest/bundle/StagePythonBundleTaskTest.kt` (the marker staged
only when asked for, removed by a later staging without it, and carrying a request), `ptest/PythonPluginDevAgentTest.kt`
(a hot-reload build marks every destination, its `run` starts an agent, its Android and iOS stagings carry a
request matching their connection file and `connectPythonAndroid` reads Android's; a release build does none of
it), `ptest/PythonPluginDevAgentManifestTest.kt` (with the real AGP: the debug variant of a hot-reload build merges
the INTERNET manifest and release does not, a build type without hot reload adds it nowhere, and AGP's manifest
merger merges it into an app that already declares INTERNET, leaving one). android-e2e checks usage-example's merged
debug manifest has INTERNET and its release manifest has none. **Status: partial**: a packaged desktop app gets no variable from the plugin (whoever starts it passes one, as desktop-e2e does). iOS is checked by ios-e2e (M3, `m3_ios.sh`; Test run 48235852400, 2026-12-09). Android is checked by android-e2e (run 45875836347, 2026-11-27), with python-multiplatform L-12 reading the marker (its #544, in its develop).

### 1.15 Code push: `codePushPython`
`packaging { codePush { serverHost; cert; uploadConfig { forceUpload; login { id; password } } } }`
is validated the same way when any build type sets `enableCodePush = true`. The task prints that no
upload client exists.

**Status: partial** (validation). `plugin/hotreload/HotReloadConfig.kt`, `CodePushPendingTask.kt`;
`ptest/PythonPluginCodePushTest.kt`. → *Upload: **planned**.*

### 1.16 `buildFeatures { metaclass, compose }`
**`metaclass`** (default `true`): `true` forwards `commonMain`'s `metaDirs` to `BundleRequest.metaDirs`
as §1.9 describes; `false` forwards none, from every bundle task. A build type's `excludeMetaclass`
(§1.7) also drops them, for that build type only.

**`compose`** (default `false`): `true` wires the Compose wrapper in two halves. The Python half has
only pre-releases on PyPI (`pythonx-compose` 0.1.0a1 to 0.1.0a3, checked 2026-11-27) and the Kotlin half
is not on a remote yet, so their locations come from Gradle project properties (`gradle.properties`
or `-P`) with no default:

| Property | Value | Effect |
|---|---|---|
| `python.compose.pythonxCompose` | a pip requirement naming `pythonx-compose` (`pythonx-compose==0.1.0a3`, the example the messages give: `PYTHONX_COMPOSE_EXAMPLE`), or an existing directory of wheels (absolute, relative to the project directory, or a `file:` URI) | The requirement (or `pythonx-compose` for a directory) is appended to `installPythonDependencies`' list and to every per-target list (§1.10). A directory is appended to the `find-links` option `pip { repositories { local } }` produces, comma-separated after it (uv splits `--find-links` on commas). |
| `python.compose.kotlinModule` | a Maven coordinate `group:artifact:version` of `python-multiplatform-compose` | Added to the `implementation` dependencies of the Kotlin Multiplatform source set `kotlinSourceSet` names when `org.jetbrains.kotlin.multiplatform` is applied. |
| `python.compose.kotlinSourceSet` | optional: the name of a Kotlin Multiplatform source set (`desktopMain`, `androidMain`, ...); missing or blank means `commonMain` | Where `kotlinModule` is added. `python-multiplatform-compose` publishes android, desktop JVM, macosArm64, linuxX64 and mingwX64 only (iOS and wasm come later, python-multiplatform's build file), so a project with an iOS or wasm target names the source set its compose host lives in (toolchain#150; Decision 19 (a) and the property, team lead 2026-12-09). |

Failures, each naming the property and what it is for:
- `pythonxCompose` missing, or neither a directory nor a `pythonx-compose` requirement: carried to
  `installPythonDependencies` and the per-target install tasks and thrown from their actions (§14), so
  tasks that install nothing still run.
- `kotlinModule` missing or not `group:artifact:version`, with the Kotlin Multiplatform plugin
  applied: fails configuration. A dependency has no task action to carry a rejection to, and every
  Kotlin compilation includes `commonMain`, so there is no narrower valid place.
- `kotlinSourceSet` naming no source set of the project: fails configuration, naming the property and the
  source sets that exist, for the same reason as `kotlinModule`.
- Kotlin Multiplatform not applied: the Kotlin half is skipped with a warning, and neither `kotlinModule` nor
  `kotlinSourceSet` is required; `pythonx-compose` is still installed.

**Status: implemented**. `resolveBundledMetaDirs`, `resolveComposePythonInstall`,
`mergeComposeFindLinks`, `resolveComposeKotlinDependency` in `plugin/BuildFeatures.kt`;
`ptest/BuildFeaturesTest.kt`, `ptest/PythonPluginBuildFeaturesTest.kt` (task wiring on a ProjectBuilder
project, the Kotlin dependency with `org.jetbrains.kotlin.multiplatform` applied). The Python half's
install with real `uv` from PyPI: `InstallDependenciesTaskTest` (`compose installs the PyPI
pythonx-compose the plugin names as its example`). Both halves in a real build: usage-example sets
`compose = true` with `pythonx-compose==0.1.0a3` from PyPI and `python-multiplatform-compose` in `desktopMain`, which
CI's desktop-e2e publishes to mavenLocal from python-multiplatform's develop (it is on no remote yet); the window
scenarios of §2.4 draw its root. `kotlinSourceSet`: `ptest/BuildFeaturesTest.kt`, `ptest/PythonPluginBuildFeaturesTest.kt`
(the named source set gets the module and `commonMain` does not; an unknown name fails configuration).

### 1.17 `projectFlavors { }`
`projectFlavors { create("free"); create("paid") }`, AGP-style (decided 2026-10-03; the example
build file declares the block empty). Each flavor is crossed into the per-variant graph (§1.8)
between platform and build type: `buildPythonAndroidArm64FreeDebug`,
`build/pythonBundle/androidArm64-free-debug/`. A flavor name is lower-camel, unique and not a build
type's name; anything else fails configuration. Staging (§1.13) takes the variants of one flavor:
`-Ppython.flavor=<name>`, else the first declared; an undeclared name fails loudly. Flavors with
no platform variant could change nothing, so the host `buildPython` fails with that reason. A
flavor's own dependencies go in a `<flavor>Main` source set and are installed only for that
flavor's variants (§1.10).

**Status: implemented**. `plugin/dsl/DSLFlavors.kt`, `resolveVariants`, `resolveActiveFlavor`,
`flavorsWithoutVariantsRejection` in `plugin/PythonPlugin.kt`; `ptest/PythonPluginFlavorsTest.kt`
(including task registration on an applied plugin).
→ *Per-flavor properties: **planned**.*

### 1.18 TypedPython check: `typedpythonCheck`
Source: issue [`toolchain#23`](https://github.com/thisisthepy/toolchain/issues/23) (TypedPython step
1b; checking is on by default, maintainer decision 2026-10-02).

One `typedpythonCheck` task per project statically checks the project's own Python before it is
bundled. Every `buildPython<Variant><BuildType>` and the single host `buildPython` depend on it.

- **Sources.** Every `.py` file under the directory `resolvePackageDir` resolves to (§1.9): the
  directory that gets bundled: excluding hidden directories (`.venv`, …), `__pycache__` and
  `build`. `metaDirs` and `libDirs` are bundled but **not checked**: `libDirs` holds third-party
  site-packages and `metaDirs` generated metadata, neither of which the user wrote or could fix (asserted
  by `typedpythonCheckedDirs`). `.py` and `.pyi` files there are `@InputFiles` with `@PathSensitive(RELATIVE)`: a changed
  `.py` re-runs the check, a change to any other file leaves it `UP-TO-DATE`. No package directory,
  or no `.py` file in it: the check is skipped with a log line and the gate is not installed.
- **Gate.** The `typedpython` wheel and the `pyrefly` it pins, installed into `build/typedpython/venv`:
  never the project's `.venv`. Both venv creation (`createVirtualEnvironment`, `--no-project --clear`,
  Python `>=3.13`; only when the venv does not exist) and the requirement install into it
  (`installRequirementsToVenv`, `pypackpack#40`) run through `pypackpack`'s UV backend.
- **Index rule.** A package whose name is **unclaimed on PyPI** is never installed from an index:
  `typedpython` is unclaimed, so a bare-name install would run whatever someone publishes under that
  name on every consumer's build. A **hash-pinned** install from PyPI is allowed: `pyrefly` comes from
  PyPI only when it matches a pinned SHA-256 (`--require-hashes`). (Decision for python-multiplatform
  #20, 2026-10-17; #90.)
- **Where the gate comes from**, first match wins:
  1. `-Ptypedpython.wheelDir=<dir>`, the override: `uv pip install --python <venv> --no-index
     --find-links <dir> typedpython==<v> pyrefly==<v>` (`@Input` versions, defaults `0.1.0` and `1.3.2`).
     `<dir>` must hold both wheels for the platform; nothing comes from an index.
  2. The **gate artifact**, by default: the `typedpython-gate` zip python-multiplatform-ksp publishes beside
     its processor jar, `org.thisisthepy:python-multiplatform-ksp:3.15.0-1:typedpython-gate@zip`
     (`DEFAULT_TYPEDPYTHON_GATE`, the one place its group and version are written; `-Ptypedpython.gate=
     <group:artifact:version>` overrides it). It is resolved leniently from the project's own
     repositories (python-multiplatform's `publishToMavenLocal` puts it in `mavenLocal()`), unzipped into
     `build/typedpython/gate`, and its manifest `typedpython-gate.json` (format 1) gives typedpython's
     wheel, version and SHA-256 and the SHA-256 of every pyrefly PyPI wheel. The install is `uv pip
     install --python <venv> --require-hashes -r build/typedpython/gate-requirements.txt`, where
     typedpython is a direct `file:` reference to the unzipped wheel with its hash (never looked up on an
     index) and `pyrefly==<v>` carries every manifest hash. A host with no pyrefly wheel in the manifest
     fails, naming the platform; a pyrefly that matches no hash fails the task.
  3. Neither: the check is **skipped with a loud warning** (what was skipped, that the gate artifact is
     not in the project's repositories, and both ways to provide it); nothing is created or installed.

  Either install is skipped when the same request is already installed. An install failure fails the
  task. With a gate, a failed check fails the build.
- **Run.** `<venv>/bin/typedpython check --mode <mode> [--search-path <dir>]... <file>...`, with
  explicit files (the 0.1.0 gate crashes on a directory argument). `mode` is an `@Input`, default
  `checked`; any value other than `checked`/`compiled` fails the task.
- **Import root.** The package's own import root (`<packageDir>/src/main` when it exists, which is the
  `pypackpack` layout, else the package directory) is passed as the first `--search-path`, so the
  package's modules can import one another (the 0.1.0 gate otherwise infers its temporary config
  directory as the import root).
- **Stubs.** The plugin creates a resolvable configuration `typedpythonStubs`; its files are
  `@InputFiles` and each is passed as `--search-path`, in order. With nothing in it, the check runs
  without stubs and logs that once.
- **The app's dependencies.** Each dependency set's target install, `build/pythonDeps/<set>` (`host` without a
  platform variant, else one per platform variant and flavor, §1.10), is passed as `--search-path` after the stubs,
  so a stub still wins (Decision (i), team lead 2026-11-27). The gate's own venv holds none of the app's
  dependencies, and a target-only one (torchnative's `torch`, `transformers`, `torchnative`, Android cp315t) cannot
  be installed there, so an import of one was reported as a missing import. Only `.py` and `.pyi` are read, and
  only they are inputs of the check, so an extension module neither resolves nor re-runs it. The check depends on
  those install tasks. `TypedpythonCheckTaskTest` (`a dependency installed for the target is resolved through its
  install directory`, red before: "Cannot find module `iniconfig`").
- **Result.** Exit 0 passes and prints any `WARNING` lines. Exit 1 with diagnostics fails the build
  with them. Exit 2 (or exit 1 with no diagnostic line, which is how an uncaught exception in the
  gate exits) fails the build with the tool's own output. A passing run writes
  `build/typedpython/report.txt` (the task's output, so an unchanged rerun is `UP-TO-DATE`).

**Status: implemented**. `plugin/typedpython/TypedpythonCheckTask.kt`, wiring in `plugin/PythonPlugin.kt`;
`ptest/typedpython/TypedpythonCheckTaskTest.kt` (TestKit: an `Any` leak fails `buildPython` and the
fix passes; per-variant `buildPython*` depend on the check; only a `.py` change re-runs it; a
`typedpythonStubs` directory resolves an import that fails without it; the no-stubs line appears
once; the package's modules import one another; a `pyrefly` pin absent from the wheel directory fails
instead of being fetched; `metaDirs`/`libDirs` are not checked),
`ptest/typedpython/TypedpythonNoWheelTest.kt` (no gate: skipped with the warning),
`ptest/typedpython/TypedpythonGateTest.kt` (coordinates, manifest, hash-pinned requirements, pyrefly's
wheel for the host), `ptest/typedpython/TypedpythonGateArtifactTest.kt` (TestKit with the real gate zip
from `~/.m2`: installed and run without a wheel directory; a missing artifact is a skip; a tampered
pyrefly hash fails the task. Skipped without the zip locally),
`ptest/typedpython/TypedpythonDecisionsTest.kt` (source selection, import root, `--no-index`
commands, skip warning, mode, exit-code interpretation). The TestKit tests in
`TypedpythonCheckTaskTest` need `-Ptypedpython.wheelDir=<dir>` (holding the `typedpython` and
`pyrefly` wheels) and `uv`; without it they are **skipped** with that reason when run locally. Under CI
(`CI=true`) a missing wheel directory or gate zip fails these tests instead (`ptest/typedpython/GatePrecondition.kt`;
team lead 2026-11-27: a gate test CI skips never ran). test.yml's `toolchain` job publishes python-multiplatform-ksp to
`mavenLocal` and runs `.github/scripts/typedpython/gate_wheels.py`, which takes the typedpython wheel from the gate zip
at `DEFAULT_TYPEDPYTHON_GATE` and the manifest's pyrefly wheel for the runner from PyPI (each checked against the
manifest's SHA-256), and passes the directory as `-Ptypedpython.wheelDir`. Before this, develop under `CI=true` skipped
the 10 `TypedpythonCheckTaskTest` tests (and the gate-zip test on CI).
Not covered by a test here: exit 2 end to end (only `interpretTypedpythonResult`), and the install
in a *consumer's* classpath: `withPluginClasspath()` bypasses the Kotlin DSL's `kotlin-stdlib` pin;
that was verified by building usage-example's `buildPython`.
→ *A build whose repositories lack the gate artifact (and without `-Ptypedpython.wheelDir`) skips the check
with a warning.*
→ *Platform overlays (`src/<family>`) are checked as files but only `src/main` is an import root:
**partial**.*

### 1.19 Publishing the plugin
Source: toolchain#97, #116. **Status: partial**: prepared and rehearsed, but nothing is on Maven Central. The run
of the tag `v1.0.0` (2026-12-11) stopped because packpack 1.0.0 is not on Central, and Central
publishing is paused until the organisation's monthly file limit resets on 2027-01-01 (owner, relayed by the
leader 2026-12-11). The first upload is 1.0.1, on packpack 1.0.1: the tree of `v1.0.0` lacks the support for AGP 9
(#193) and the `typedpythonCheck` fix (#196), and a tag is not moved. Until then consumers take 1.0.1 from `mavenLocal()` (`:toolchain:publishToMavenLocal`, or
Gemstone's `thisisthepy-maven-local` action).

- The plugin is distributed through Maven Central (not the Gradle Plugin Portal), matching `pypackpack` and
  `python-multiplatform`. It publishes `org.thisisthepy.python.multiplatform:toolchain:<version>` with its marker
  `org.thisisthepy.python.multiplatform:org.thisisthepy.python.multiplatform.gradle.plugin:<version>`
  (`java-gradle-plugin` + `maven-publish`). `java { withSourcesJar(); withJavadocJar() }` adds the sources and
  javadoc jars Maven Central requires; `gradlePlugin { }` carries the plugin id, implementation class, display name
  and description. Both POMs carry url, Apache-2.0, developer and SCM.
- Signing uses an in-memory PGP key from `-PsigningInMemoryKey` / `-PsigningInMemoryKeyPassword` (or the
  `ORG_GRADLE_PROJECT_` environment variables); without one nothing is signed and nothing fails.
- `./gradlew :toolchain:publishAllPublicationsToStagingRepository` writes `toolchain/build/staging-deploy`, and
  `./gradlew :toolchain:centralBundle` zips it (excluding `**/maven-metadata*`) into
  `toolchain/build/central/central-bundle-<version>.zip` for the Sonatype Central Portal;
  `.github/scripts/maven/check_central_bundle.py <dir> org.thisisthepy.python.multiplatform toolchain <version>
  --plugin-id org.thisisthepy.python.multiplatform` checks it. It failed on the earlier publication (24
  problems: no sources or javadoc jar, no POM metadata on either POM) and passes on a signed rehearsal
  (2026-10-17, a throwaway key; `gpg --verify` good).
- The plugin's POM depends on packpack, so packpack must be on Maven Central before the plugin is
  published (pypackpack's SPEC, *Distribution through Maven Central*).
- The coordinates are written once, in `gradle.properties` (#99): `mavenGroup`, `toolchainVersion`, `pluginId`,
  `packpackModule`, `packpackVersion`. A group unification (python-multiplatform #95) changes those lines only;
  the plugin's implementation class is its Kotlin package and does not follow the id.
- Releasing (#99, #116, #129), python-multiplatform's mechanism (`maven-central.yml`, `central-upload.sh`) at
  the leader's request (boost 2026-11-13): pushing the tag `v<version>` runs
  `.github/workflows/publish-gradle-plugin.yml`. It checks that the tag names `toolchainVersion`, that
  `packpackVersion` is on Maven Central and that neither `toolchain` nor its `.gradle.plugin` marker is on Maven
  Central yet; builds `centralBundle` signed with `MAVEN_GPG_PRIVATE_KEY` / `MAVEN_GPG_PASSPHRASE`; checks the
  plugin and its marker and `gpg --verify`s every file; and then, in the `maven-central` environment, uploads it
  with `.github/scripts/release/central-upload.sh` (`CENTRAL_TOKEN_USERNAME`, `CENTRAL_TOKEN_PASSWORD`) as
  `AUTOMATIC` (#189, at the leader's request, 2026-12-11): the script waits for the Portal's validation, fails
  on `FAILED`, and the Portal publishes a validated deployment. A manual run can choose `USER_MANAGED`, which
  stops at `VALIDATED` until a person presses Publish. A missing secret stops the job and names it. The four secrets are repository secrets with
  python-multiplatform's names (#138): the signing job has no environment, so an environment-only key would
  not reach it.
- Dry run: a pull request touching the publishing setup (the workflow, `.github/scripts/maven/`,
  `central-upload.sh`, `toolchain/build.gradle.kts`, `gradle.properties`) and a manual run do all of it except
  the upload, signing with a key made in the job and thrown away, and building packpack from pypackpack's
  develop when Central does not have it yet. A manual run with `dry_run` off publishes the tag it names.

### 1.20 WASM cross-origin isolation
Source: issue [`toolchain#81`](https://github.com/thisisthepy/toolchain/issues/81) (decision 2026-10-04).

WASM runs free-threaded CPython 3.15t with pthreads. WebAssembly threads require `SharedArrayBuffer`,
which browsers only expose to cross-origin isolated pages (`self.crossOriginIsolated === true`). Cross-origin
isolation is on by default for every WASM app `toolchain` builds:

- **Headers.**
  - `Cross-Origin-Opener-Policy`: `same-origin`
  - `Cross-Origin-Embedder-Policy`: `require-corp` by default (`-Ppython.wasm.coep=credentialless` selects
    `credentialless`; any other value fails with a message naming both valid policies)
  - `Cross-Origin-Resource-Policy`: `same-origin` on our own assets
- **Dev server.** Before any `wasmJs*Webpack` task runs, the plugin writes
  `webpack.config.d/python-cross-origin-isolation.js` into the root build's `build/wasm/packages/<module>/`
  directory (`patchWasmWebpackConfigDirectory`), setting those three headers on `config.devServer.headers`
  (without overwriting headers the consumer already set).
- **Distribution assets (`stageWasmCrossOriginIsolation`).** Unpacks three files into
  `build/pythonWasmIsolation/`, wired into `wasmJsProcessResources` so they ship at the root of the wasm
  browser distribution:
  1. `_headers`: Cloudflare Pages and Netlify header rules setting the three headers on `/*`.
  2. `coi-serviceworker.js`: our own service-worker fallback for hosts that cannot set response headers
     (such as GitHub Pages). When loaded in a window where `self.crossOriginIsolated` is false, it registers
     itself as a service worker and reloads once on controller activation; the worker intercepts navigation
     and same-origin requests and re-serves their responses with the three headers. Its header comment states
     both costs: one reload on the first visit, and no effect when service workers are unavailable.
  3. `coi-check.html`: a diagnostic test page that loads `coi-serviceworker.js` and checks
     `self.crossOriginIsolated` and `typeof SharedArrayBuffer === "function"`, failing loudly in the page and
     console with instructions if the page is not cross-origin isolated (matching `python-multiplatform`'s
     startup check).
- **Documented limits.** `docs/guide/guide-staging.html#wasm-isolation` documents the three browser limits of
  cross-origin isolation (third-party iframes must opt in via CORP/COEP; popup OAuth and payment flows lose
  `window.opener` under COOP `same-origin`; external resources without CORP or CORS are blocked under
  `require-corp` while `credentialless` relaxes this for no-cookie requests) alongside plain-text header
  snippets for nginx, Apache, Firebase Hosting and Vercel.

**Status: implemented**. `plugin/wasm/WasmCrossOriginIsolation.kt`, wiring in `plugin/PythonPlugin.kt`;
`ptest/wasm/WasmCrossOriginIsolationTest.kt` (unit + ProjectBuilder: default `require-corp` and
`credentialless` policies, invalid COEP rejection, `_headers` content, service-worker script content and
documented costs, `coi-check.html` diagnostic page, webpack `config.d` generation, `stageWasmCrossOriginIsolation`
task output and `wasmJsProcessResources` wiring).

### 1.21 Gradle's configuration cache
A consumer may set `org.gradle.configuration-cache=true` (Gemstone does). Every task the plugin registers stores
into and loads from the configuration cache without a problem: no task touches `Task.project` at execution time
(its task action, or an `@InputFiles` getter Gradle fingerprints at execution time), and every field survives
serialization (toolchain#180: Map and List fields keep JDK copies). Paths a task needs at execution time come
from Gradle's injected `ProjectLayout` and file trees from its injected `ObjectFactory`; `stagePythonBundle*`
gets its `bundleDir` when it is registered (toolchain#186, Gemstone's option A, leader 2026-12-09); and no provider a task
keeps captures `project` (`typedpythonCheck`'s `wheelDir` mapping holds the project directory).

`.github/scripts/consumer/config_cache_check.sh`, the `consumer` job's step "The plugin's tasks store and reuse
the configuration cache": in usage-example, `packagePython stagePythonBundleDesktop stagePythonAndroidRuntimeLibraries` with
`--configuration-cache --configuration-cache-problems=fail`, first storing with `--rerun-tasks` (so
`typedpythonCheck`, `buildPython*`, `packagePython`, both stagings and the runtime-library task execute), then reusing.
Run locally (2026-12-09): with develop's plugin it fails with 7 problems (`Task.project` at execution time in
`buildPython`, `packagePython`, both stagings, `stagePythonAndroidRuntimeLibraries` and `typedpythonCheck`, and a
`Project` that `typedpythonCheck` cannot serialize); with the fix it stores, then reuses. **Status: implemented**: the
step is green in CI (Test run 48235852400, 2026-12-09).

## 2. `tcl`: toolchain-lite

### 2.1 `tcl install <package>`
Finds the project to add to without ever editing an unrelated ancestor (`findProjectRoot`): the working
directory's own `pyproject.toml` always counts; inside a git repository (a directory holding a `.git`
directory, or a `.git` file for a worktree) the search walks up to the nearest `pyproject.toml` and stops at
the repository root; outside any repository no parent is searched. If no project qualifies, runs
`uv init --bare --no-workspace` in the working directory first (through `pypackpack`'s
`BackendInterface.initProject`; `--no-workspace` keeps `uv` from adding the new project as a member of an
ancestor's workspace, which would write into that ancestor's `pyproject.toml`), then `addDependencies` for
the package. Inside a repository whose root has a `pyproject.toml`, a subdirectory without one still adds
to the root's project, as `uv add` itself would. Exit code 0 on success and the `uv` output on stdout; 1 with a
message on stderr for a missing argument, an unknown command or a failed install. No arguments
prints `Usage: tcl install <package>`.

**Status: implemented**. `tcl/Cli.kt`, `tcl/Installer.kt`; `tcl/CliArgsTest.kt`,
`tcl/InstallerTest.kt` (needs `uv` and network). Run from your project with `<toolchain>/gradlew -p <toolchain> :toolchain:runTcl --args="install <pkg>"`: runTcl runs in the caller's directory (`-Ptcl.dir`, else the shell's `PWD`, else Gradle's start directory) and every time it is asked for. It used to run in this repository's root, where tcl found toolchain-lite's own `pyproject.toml` and `uv add`ed the package to it. Checked by hand (2026-11-27): from a user repository the package lands there and toolchain's pyproject.toml is unchanged.

### 2.2 `tcl --help` and `tcl --version`
`--help` (or `-h`) prints the usage line on stdout and exits 0. `--version` prints `tcl <version>`
and exits 0. The version is tcl's own (`tclVersion` in `toolchain/build.gradle.kts`, 0.1.0), separate from the plugin's,
written by the build into `build-info.properties` and read by `BuildInfo`.

**Status: implemented**. `tcl/Cli.kt`, `tcl/BuildInfo.kt`; `tcl/CliArgsTest.kt` (the version test
compares against the version the build passes to the test JVM).

### 2.3 toolchain-lite on PyPI
```shell
uv tool install toolchain-lite
tcl --help
```
- One wheel per platform, `py3-none-<platform>`: Linux x86_64 and aarch64 (manylinux), macOS arm64
  (11+), Windows x86_64. Each carries the GraalVM native image `tcl` as a script, plus the launcher
  package `toolchain_lite` (`toolchain/src/cliMain/python/`) for `python -m toolchain_lite`.
- The platform tag is read from the binary (`.github/scripts/pypi/build_wheel.py`). No sdist:
  building needs a JDK and GraalVM.
- `.github/workflows/publish-pypi.yml` runs on a published GitHub Release only and uploads through
  trusted publishing (environment `pypi`, which accepts only `toolchain-lite-v*` tags). Before uploading
  it requires the tag to be `toolchain-lite-v<version>` (bare `v*` tags are the Gradle plugin's, #71),
  `pyproject.toml` and `toolchain/build.gradle.kts`'s `tclVersion` to carry that version, the version to be new on PyPI,
  and every wheel to pass `smoke_wheel.py` in a fresh venv (`tcl --help`, `tcl --version`,
  `python -m toolchain_lite --version`, and `tcl install six` writing a `pyproject.toml`).
  Pull requests that touch these files run everything but the upload.
- PyPI's 0.0.1 (2025-06-12) packed the old `toolchain/` Gradle directory and installs no `tcl`. It is not
  yanked yet; yanking it is the maintainer's step on PyPI.

**Status: implemented**. 0.1.0 is on PyPI (uploaded 2026-10-03 from the `toolchain-lite-v0.1.0` release):
the four wheels above, each smoke-tested before upload. `uvx --from toolchain-lite==0.1.0 tcl --version`
prints `tcl 0.1.0` (checked 2026-10-17, macOS arm64). Pull requests that touch these files still build
and smoke-test the wheels without uploading.
0.1.1 (#136, owner approval 2026-11-13 through the leader) is on PyPI (`toolchain-lite-v0.1.1`, 2026-11-14):
it stops tcl at the start directory instead of an ancestor `pyproject.toml`. develop carries 1.0.0 (the team
lead's 1.0 cut, 2026-11-21: every `tcl` item in this section is implemented; no behaviour change from 0.1.1;
`packpack` 1.0.0). 1.0.0 is not on PyPI until the `toolchain-lite-v1.0.0` release.

### 2.4 The live connection: `tcl kernel install` and `tcl connect`
```shell
uv tool install 'toolchain-lite[kernel]'
tcl kernel install usage-example/build/pythonDevAgent/run.json --name usage-example
tcl connect usage-example/build/pythonDevAgent/run.json
```
The developer side of `docs/design/live-connection.md` (option B; the team lead approved B and asked for M1,
2026-11-22 05:40, toolchain report). The app's half is python-multiplatform's dev agent (its SPEC L-12), started
by a debug build (§1.14, *The dev agent's launch*), which writes the connection file `build/pythonDevAgent/<task>.json`.

- `toolchain_lite.agent` (stdlib only) is the agent's client. It sends `hello` with the token, then `execute`
  (streams, a result, `done` with the status and, on error, the traceback), `complete` and `push`. A refusal
  (a wrong token: `AuthError`), a closed connection or no agent at the port fails with a reason that names how
  the agent is started.
- `tcl connect <file>` (`python -m toolchain_lite.kernel console`) is a line REPL into the app; a line ending in
  `:` opens a block that a blank line runs. It needs nothing beyond the standard library.
- `tcl kernel install <file> [--name N] [--display-name T]` registers a Jupyter kernelspec whose `argv` runs
  this interpreter's `toolchain_lite.kernel run --agent <file>`. The kernel is an `ipykernel.kernelbase.Kernel`
  subclass: `execute_request` and `complete_request` go to the agent, `inspect_request` runs `pydoc` inside the
  app, and the agent's streams, results and errors come back as Jupyter messages. It needs the `kernel` extra
  (`ipykernel`, `jupyter_client`); without it the command fails naming the extra.
- The native `tcl` hands both commands to the Python package installed beside it (the tool environment's
  interpreter, else `TCL_PYTHON`, else `python3`). A missing connection file is refused before Python runs.

**Status: partial**. `tcl/CliArgsTest.kt` (the hand-off and the refusals);
`toolchain/src/cliTest/python/test_kernel.py` (the client, the REPL, the kernelspec, and a real
`jupyter_client` driving the proxy kernel against a fake agent with the L-12 message shapes; CI `test`, the
cliTest matrix entry). M1's end-to-end check is the `desktop-e2e` step *A notebook drives the running packaged
app*: the packaged debug app (whose `main` initialises Python at start, so its agent starts with the app) runs
under Xvfb with its agent, and `.github/scripts/live/m1_scenarios.py` runs, through
the proxy kernel and Jupyter's client API: output and result, the cell running in the app's process, state across
cells, the app's own payload importing (from a root on the app's `sys.path`: the staged `python/` directory,
or python-multiplatform's extracted `python-multiplatform-payload/<sha256>` copy of a jar payload), an error,
and completion. Run locally on macOS against the packaged app (2026-11-25): 6/6. Without the agent the kernel cannot start and
the step fails. The same step passes `--window` for the design's window scenarios (toolchain#150; Decision 19 (a),
team lead 2026-12-09): usage-example's desktop window draws `PythonAppView(module = "pythonx.compose.runtime",
attribute = "app_root")` under its own UI, and its `main` imports `main` (`usage-example/.../python/src/main/main/`,
`UI.ipynb`'s root with `remember_saveable` attached as `App.messages`) after binding the walked Compose composables
(`pythonBindings` over `desktopCompileClasspath`). Through the kernel: `import main` is the root the window draws;
`main.App.messages.getValue()` is the shown state; `setValue(...)` makes the window's root compose the new text; a cell
declaring a new root with `@app` replaces what the window draws. "The window drew X" is the root's own record
(`main.drawn`), and each new text is checked absent before the cell that produces it. Run locally on macOS against the
packaged app (2026-12-09): 10/10, then the hot-reload check on the same app; with the window's `PythonAppView`
removed the first window scenario fails. Not yet: reading back what was typed into the window (it needs synthetic
input into a real window), and the window scenarios on Android and iOS (python-multiplatform-compose publishes no
iOS variant yet, and its SPEC B-8 says nothing runs on Android yet). M2 (Android): the launch half is in §1.14 (the marker's request,
`connectPythonAndroid`). Its end-to-end check is the `android-e2e` emulator step's `.github/scripts/live/m2_android.sh`:
the debug APK's marker carries a request, `connectPythonAndroid` forwards the port, and `m1_scenarios.py --android`
runs the same scenarios on the device (plus `sys.platform == 'android'`). usage-example's `MainActivity` initialises
Python at start, as its desktop `main` does. It needs python-multiplatform L-12 to read the marker when the variable
is unset (its #544) and the debug APK's INTERNET (§1.14, #162). Run locally on one arm64 emulator (API 36) with
#544 (2026-11-27): 7/7. Without #544 the agent never answers; with #544 and without INTERNET it fails with
`[Errno 1] Operation not permitted`. Green in CI with #544 in python-multiplatform's develop (run 45875836347, 2026-11-27). M3 (iOS
simulator): ios-e2e's `.github/scripts/live/m3_ios.sh`, after the smoke check, checks the `.app`'s marker carries a
request, launches the app, and runs `m1_scenarios.py --ios` against `build/pythonDevAgent/ios.json` as it is (the
simulator shares the Mac's loopback, so no forward), plus `sys.platform == 'ios'`, then the hot-reload check.
usage-example's iOS `MainViewController` initialises Python at start, as `MainActivity` does. Run locally on an iOS 26.5
simulator (2026-11-27): 7/7 and the hot-reload check; built without that start-up initialisation the agent never
answers and the script fails. Not yet green in CI.

---

## Outside intent: needs a decision

These exist in the code but are not asked for by the example build file or the issues.

1. **`python { localLibraryPath = "…" }`**: not in the example build file, which uses
   `sourceSets { commonMain { srcDirs(…) } }`. It overrides `srcDirs`. `usage-example` depends on it.
2. **`-Ppython.buildType=<name>`**: a project property choosing the active build type when no
   platform variant is declared. The example build file says nothing about selecting a build type.
3. **`hotReload { serverHost; cert }`.** The example describes an HTTPS `serverHost` with a certificate;
   they are validated, but the live channel (§1.14) is loopback and reads neither. The design maps them onto
   the iOS-device and remote cases (`docs/design/live-connection.md`, M4 and M5).
4. **Unreferenced code**: `PythonMultiplatformPlugin.kt` (a second `Plugin` that is not registered
   in `gradlePlugin { }`), `dependency/reslover.kt`, `dependency/lang/kotlin/decompileKotlinMeta.kt`
   (a `main()` generating Python from Kotlin metadata, related to `buildFeatures.metaclass` but not
   wired), `bundle/PythonLocalLoader.kt`, `dependency/DependencyType.kt`, and
   `BinariesExtension` / `FrozenPackConfig` / `BuildTypeEnum` in `dsl/DSLPlatforms.kt`. Nothing calls
   any of them.
5. **`pyproject.toml`** is toolchain-lite's PyPI build, §2.3.
