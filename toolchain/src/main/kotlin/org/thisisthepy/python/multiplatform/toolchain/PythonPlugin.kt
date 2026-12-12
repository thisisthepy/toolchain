package org.thisisthepy.python.multiplatform.toolchain

import org.thisisthepy.python.multiplatform.toolchain.dsl.PythonExtension
import org.thisisthepy.python.multiplatform.toolchain.dsl.BuildTypesContainer
import org.thisisthepy.python.multiplatform.toolchain.dsl.PlatformTargetMapping
import org.thisisthepy.python.multiplatform.toolchain.dsl.PlatformsExtension
import org.thisisthepy.python.multiplatform.toolchain.dsl.ProjectFlavorsContainer
import org.thisisthepy.python.multiplatform.toolchain.dsl.resolvePythonSdk
import org.thisisthepy.python.multiplatform.toolchain.dsl.SourceSetConfig
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallDependenciesTask
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallTargetDependenciesTask
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.resolvePipSettings
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.thisisthepy.python.multiplatform.packpack.utils.Platforms
import org.thisisthepy.python.multiplatform.toolchain.bundle.AssemblePythonPackageTask
import org.thisisthepy.python.multiplatform.toolchain.bundle.BuildPythonArtifactTask
import org.thisisthepy.python.multiplatform.toolchain.bundle.PythonStagingLayout
import org.thisisthepy.python.multiplatform.toolchain.bundle.PythonStagingPlatform
import org.thisisthepy.python.multiplatform.toolchain.bundle.StagePythonBundleTask
import org.thisisthepy.python.multiplatform.toolchain.devagent.ConnectPythonDevAgentTask
import org.thisisthepy.python.multiplatform.toolchain.devagent.DEV_AGENT_CONNECTION_DIRECTORY
import org.thisisthepy.python.multiplatform.toolchain.devagent.DEV_AGENT_CONNECT_ANDROID_TASK
import org.thisisthepy.python.multiplatform.toolchain.devagent.DEV_AGENT_LAUNCH_ACTION
import org.thisisthepy.python.multiplatform.toolchain.devagent.DevAgentLaunchAction
import org.thisisthepy.python.multiplatform.toolchain.devagent.devAgentAndroidManifest
import org.thisisthepy.python.multiplatform.toolchain.devagent.devAgentEnabled
import org.thisisthepy.python.multiplatform.toolchain.hotreload.CodePushPendingTask
import org.thisisthepy.python.multiplatform.toolchain.hotreload.HotReloadPushTask
import org.thisisthepy.python.multiplatform.toolchain.hotreload.validateCodePushConfig
import org.thisisthepy.python.multiplatform.toolchain.hotreload.validateHotReloadConfig
import org.thisisthepy.python.multiplatform.toolchain.typedpython.DEFAULT_PYREFLY_VERSION
import org.thisisthepy.python.multiplatform.toolchain.typedpython.DEFAULT_TYPEDPYTHON_MODE
import org.thisisthepy.python.multiplatform.toolchain.typedpython.DEFAULT_TYPEDPYTHON_GATE
import org.thisisthepy.python.multiplatform.toolchain.typedpython.DEFAULT_TYPEDPYTHON_VERSION
import org.thisisthepy.python.multiplatform.toolchain.typedpython.TYPEDPYTHON_GATE_PROPERTY
import org.thisisthepy.python.multiplatform.toolchain.typedpython.TYPEDPYTHON_WHEEL_DIR_PROPERTY
import org.thisisthepy.python.multiplatform.toolchain.typedpython.TypedpythonCheckTask
import org.thisisthepy.python.multiplatform.toolchain.typedpython.typedpythonCheckedDirs
import org.thisisthepy.python.multiplatform.toolchain.typedpython.typedpythonGateNotation
import org.thisisthepy.python.multiplatform.toolchain.typedpython.typedpythonSourceExcluded
import java.io.File


class PythonPlugin : Plugin<Project> {
    companion object {
        const val TASK_GROUP = "python"
        const val BUILD_TASK = "buildPython"
        const val INSTALL_TASK = "installPythonDependencies"
        const val PACKAGE_TASK = "packagePython"

        /**
         * Prefix of the tasks that put a built bundle where a platform's packaging step reads it --
         * `stagePythonBundleAndroid`, `stagePythonBundleIos`, `stagePythonBundleDesktop`, plus a
         * lifecycle task under the bare name. See `PythonPluginStagingTest` for why the dimension in
         * the name is the destination rather than the variant.
         */
        const val STAGE_TASK = "stagePythonBundle"
        const val HOT_RELOAD_TASK = "hotReloadPython"
        const val CODE_PUSH_TASK = "codePushPython"

        /** `docs/SPEC.md` §1.18: one check per project, before every `buildPython*`. */
        const val TYPEDPYTHON_CHECK_TASK = "typedpythonCheck"

        /** Stub directories handed to the check explicitly, each as `--search-path`. */
        const val TYPEDPYTHON_STUBS_CONFIGURATION = "typedpythonStubs"
    }

    override fun apply(project: Project) {
        val extension = project.extensions.create("python", PythonExtension::class.java, project.objects)

        val installTask = project.tasks.register<InstallDependenciesTask>(INSTALL_TASK) {
            group = TASK_GROUP
            description = "Installs Python dependencies using uv"
        }
        val buildTask = project.tasks.register<BuildPythonArtifactTask>(BUILD_TASK) {
            group = TASK_GROUP
            description = "Builds the Python bundle (python/: sources and dependencies; no interpreter)"
        }
        // `packageDir` is read lazily in `afterEvaluate` below, once `extension.localLibraryPath`
        // has its final value -- DSL blocks run before the plugin's own `afterEvaluate` callbacks.
        val packageTask = project.tasks.register<AssemblePythonPackageTask>(PACKAGE_TASK) {
            group = TASK_GROUP
            description = "Packages the Python application"
            fileName = extension.packaging.fileName
        }

        // TypedPython (issue #23). The stubs arrive explicitly through this configuration --
        // python-multiplatform's plugin adds its stub task's output to it -- not by a path convention.
        val typedpythonStubs = project.configurations.create(TYPEDPYTHON_STUBS_CONFIGURATION) {
            isCanBeConsumed = false
            isCanBeResolved = true
            description = "Stub directories passed to typedpythonCheck as --search-path"
        }
        val typedpythonCheckTask = project.tasks.register<TypedpythonCheckTask>(TYPEDPYTHON_CHECK_TASK) {
            group = TASK_GROUP
            description = "Type-checks the project's Python with the TypedPython gate"
            mode.convention(DEFAULT_TYPEDPYTHON_MODE)
            gateVersion.convention(DEFAULT_TYPEDPYTHON_VERSION)
            pyreflyVersion.convention(DEFAULT_PYREFLY_VERSION)
            // The mapping captures the directory, not `project`: the configuration cache serializes this
            // provider, and a `Project` cannot be serialized (toolchain#186). `resolve` keeps an absolute path.
            val projectDir = project.projectDir
            wheelDir.set(
                project.providers.gradleProperty(TYPEDPYTHON_WHEEL_DIR_PROPERTY).map { projectDir.resolve(it).absolutePath },
            )
            stubDirs.from(typedpythonStubs)
            // The gate zip (#90), resolved leniently: a project whose repositories lack it gets the
            // skip warning, not a failed configuration. -Ptypedpython.wheelDir wins over it.
            val gate = project.providers.gradleProperty(TYPEDPYTHON_GATE_PROPERTY).orElse(DEFAULT_TYPEDPYTHON_GATE)
            gateCoordinates.set(gate)
            gateArchive.from(
                project.provider {
                    if (project.providers.gradleProperty(TYPEDPYTHON_WHEEL_DIR_PROPERTY).isPresent) {
                        project.files()
                    } else {
                        project.configurations
                            .detachedConfiguration(project.dependencies.create(typedpythonGateNotation(gate.get())))
                            .apply { isTransitive = false }
                            .incoming.artifactView { isLenient = true }.files
                    }
                },
            )
            gateDir.set(project.layout.buildDirectory.dir("typedpython/gate"))
            venvDir.set(project.layout.buildDirectory.dir("typedpython/venv"))
            report.set(project.layout.buildDirectory.file("typedpython/report.txt"))
        }

        buildTask.configure { dependsOn(installTask, typedpythonCheckTask) }
        packageTask.configure { dependsOn(buildTask) }

        // ---------------------------------------------------------------------------------------
        // Staging. Registered *here*, not in `afterEvaluate`, and that is the whole reason the
        // destination roots are derived from the build directory alone (`PythonStagingPlatform.
        // rootIn`): an AGP asset source root has to be declared while the consumer's build script is
        // still being evaluated, because AGP reads its source sets in its own `afterEvaluate` and
        // this plugin -- applied last in a `plugins { }` block, as `usage-example` applies it --
        // registers its `afterEvaluate` callback after AGP's and therefore runs after it. A
        // `srcDir` added at that point is added to a source set nothing will look at again.
        //
        // Only the *sources* of these tasks need the DSL, and those are filled in below.
        // ---------------------------------------------------------------------------------------
        val stageTasks = registerStagingTasks(project)
        attachStagingToPackaging(project, stageTasks)
        keepUnderscoreAssetDirectories(project)
        // toolchain#162: the AGP variants of the build type that stages the dev-agent marker get INTERNET, so the
        // agent can listen. Decided per variant inside AGP's callback, when the `python { }` block is read.
        attachDevAgentInternetPermission(project) {
            val requested = (project.findProperty("python.buildType") as? String) ?: DEFAULT_BUILD_TYPE
            // An unknown build type is reported by the staging selection in `afterEvaluate`, not here.
            runCatching { resolveActiveBuildType(extension.buildTypes, requested) }.getOrNull()
                ?.takeIf { devAgentEnabled(extension.buildTypes, it) }
        }
        org.thisisthepy.python.multiplatform.toolchain.bundle.registerStagePythonBundleIosForXcode(
            project, stageTasks.getValue(PythonStagingPlatform.IOS),
        )
        org.thisisthepy.python.multiplatform.toolchain.wasm.configureWasmCrossOriginIsolation(project)

        // python-multiplatform's `pythonVersion` is read from its extension in `afterEvaluate` below
        // (SPEC §1.12, #42), so a `:python-multiplatform` project of this build is evaluated first.
        evaluatePythonMultiplatformFirst(project)

        project.afterEvaluate {
            // Blank stays a no-op skip, the same convention `packageDir == null` already uses below
            // (and in `BuildPythonArtifactTask`/`InstallDependenciesTask`): a consumer that has not
            // configured Python yet gets silence, not a spurious failure, while a malformed non-blank
            // string is a real configuration mistake and fails loudly. See `PythonVersion`/
            // `PythonReleaseChannel` (`dsl/PythonVersion.kt`) for the format and the Issue #2 item
            // ("Python version setup -- Version Enum (alpha, rc, normal)") this implements.
            //
            // A version python-multiplatform does not provide is not a configuration failure: it is
            // carried to the bundling tasks as `pythonSdkRejection` and fails them there (§14).
            val pythonSdk = resolvePythonSdk(extension.compileSdk)
            val embedOverride = project.findProperty(EMBED_LEVEL_PROPERTY)?.toString()
            // A bad value is a configuration mistake with no valid task to register: fail here.
            val hostEmbedFamily = Platforms.getPlatformFamily(Platforms.detectHostTarget())
            val (hostEmbedLevel, hostEmbedWarning) =
                resolveEmbedLevel(extension.packaging.embedLevel, embedOverride, hostEmbedFamily)
            hostEmbedWarning?.let { project.logger.warn(it) }
            packageTask.configure {
                embedLevel = hostEmbedLevel
                embedFamily = hostEmbedFamily
                embedWarning = hostEmbedWarning
                interpreterVersion = expectedInterpreterVersion(hostEmbedLevel, pythonSdk)
            }
            // python-multiplatform embeds the interpreter at level 2; compileSdk must name the same
            // X.Y.Z (SPEC §1.12, #42, #76, #140). The property wins over the `:python-multiplatform` extension
            // (python-multiplatform#61), then the published dependency's metadata or jar resource (#49);
            // cached per platform destination when the first level-2 bundling task is configured.
            val propertyOverride = project.findProperty(PYTHON_MULTIPLATFORM_VERSION_PROPERTY)?.toString()
            val extensionVersion by lazy { readPythonMultiplatformExtensionVersion(project) }
            var loggedUnknownVersion = false
            val publishedVersionByPlatform = mutableMapOf<PythonStagingPlatform, String?>()
            fun pythonMultiplatformVersionFor(platform: PythonStagingPlatform): String? =
                selectPythonMultiplatformVersion(propertyOverride, extensionVersion) {
                    publishedVersionByPlatform.getOrPut(platform) {
                        readPublishedPythonMultiplatformVersion(project, platform)
                    }
                }.also { version ->
                    if (version == null && !loggedUnknownVersion) {
                        loggedUnknownVersion = true
                        project.logger.lifecycle(
                            "python-multiplatform's pythonVersion is unknown (no $PYTHON_MULTIPLATFORM_VERSION_PROPERTY " +
                                "property, no $PYTHON_MULTIPLATFORM_PROJECT_PATH project with a " +
                                "$PYTHON_MULTIPLATFORM_EXTENSION extension, no published python-multiplatform " +
                                "dependency stating it): compileSdk is not checked against it.",
                        )
                    }
                }
            fun pythonVersionRejectionFor(embedLevel: Int, target: String): String? =
                if (embedLevel == 2) {
                    checkPythonVersionAgreement(pythonSdk, pythonMultiplatformVersionFor(PythonStagingPlatform.forTarget(target)))
                } else {
                    null
                }
            if (pythonSdk != null) {
                project.logger.lifecycle(
                    "Configured Python compileSdk: ${extension.compileSdk} " +
                        "(release ${pythonSdk.version.toReleaseString()}, channel ${pythonSdk.version.channel}" +
                        (if (pythonSdk.fromConstant) ", named constant" else "") + ")",
                )
            } else {
                project.logger.lifecycle("Configured Python compileSdk: ${extension.compileSdk}")
            }
            val pythonVersionLabel = pythonSdk?.version?.toString() ?: "default"
            val payloadVersionName = extension.defaultConfig.versionName
            val payloadVersionCode = extension.defaultConfig.versionCode
            val compileSdkLabel = pythonSdk?.version?.toString()
            buildTask.configure {
                pythonVersion = pythonVersionLabel
                pythonSdkRejection = pythonSdk?.rejection
                compileSdkVersion = compileSdkLabel
                versionName = payloadVersionName
                versionCode = payloadVersionCode
            }

            // Only wires the directory through today; it must already be a `pypackpack` package
            // (`pyproject.toml` + `src/{main,<platform>}`) for `BuildPythonArtifactTask` to bundle
            // it, which nothing in this DSL enforces or documents yet -- see this task's report for
            // why that is left as a follow-up rather than done here.
            //
            // `resolvePackageDir` also reads `sourceSets { commonMain { srcDirs(...) } }` as a
            // fallback when `localLibraryPath` is unset -- see its kdoc and `PythonPluginSourceSetTest`.
            val resolvedPackageDir =
                resolvePackageDir(project.projectDir, extension.localLibraryPath, extension.sourceSets.allSourceSets())
            // `metaDirs`/`libDirs` (`DSLBuild.kt`'s `SourceSetConfig`) reach `pypackpack`'s
            // `BundleRequest` the same way `commonMain.srcDirs` reaches `packageDir` above --
            // resolved once here and threaded into whichever build task(s) actually run below.
            val resolvedMetaDirs = resolveMetaDirs(project.projectDir, extension.sourceSets.allSourceSets())
            val resolvedLibDirs = resolveLibDirs(project.projectDir, extension.sourceSets.allSourceSets())
            // `metaDirs` is set per bundle task below, once its build type is known:
            // `buildFeatures { metaclass }` and that build type's `excludeMetaclass` decide whether
            // they are forwarded (`resolveBundledMetaDirs`).
            // `libDirs` is set per bundle task below: each one also takes its own dependency set's
            // `build/pythonDeps/<set>/` (`InstallTargetDependenciesTask`).
            buildTask.configure {
                packageDir = resolvedPackageDir
            }
            installTask.configure {
                packageDir = resolvedPackageDir
            }
            // Exactly the directory that gets bundled is what gets checked.
            typedpythonCheckTask.configure {
                packageDir = resolvedPackageDir
                // metaDirs/libDirs are bundled but deliberately not checked: typedpythonCheckedDirs.
                resolvedPackageDir?.let {
                    typedpythonCheckedDirs(it, resolvedMetaDirs, resolvedLibDirs)
                }.orEmpty().forEach { dir ->
                    sources.from(
                        project.fileTree(dir) {
                            include("**/*.py", "**/*.pyi")
                            exclude { it.isDirectory && typedpythonSourceExcluded(it.name) }
                        },
                    )
                }
            }

            // `python { }` platform (`DSLPlatforms.kt`) was read by nothing at all until now
            // -- `docs/ecosystem.md`'s gap list and this round's own prior report both name it
            // unwired. `validateDeclaredPlatforms` closes the mapping gap the prior round stopped at
            // ("declared Android variants ... have no entry in Platforms.SUPPORTED_TARGETS"): every
            // declared variant must now resolve to a real `pypackpack` target triple or the build
            // fails loudly, instead of the variant compiling and doing nothing.
            //
            // Validation runs first and independently of the graph below: an unmapped variant is a
            // configuration mistake with no valid task to register, so it must fail configuration
            // rather than produce a task that fails later.
            validateDeclaredPlatforms(extension.platforms)

            // "Check Kotlin-side enabled build target" (Issue #2's other `platforms` sub-item):
            // cross-references each declared variant's Kotlin target name (`PlatformTargetMapping.
            // kotlinTargetName`) against the targets the consumer's own `kotlin { }` block actually
            // registered. A mismatch is not failed outright -- unlike an unmapped variant, a target
            // Kotlin has not enabled yet is not necessarily a mistake (the DSL may be declared ahead
            // of the Kotlin target), so this only warns, but it is a real warning based on the
            // project's actual `KotlinMultiplatformExtension.targets`, not a decorative check.
            val kotlinExtension = project.extensions.findByType(KotlinMultiplatformExtension::class.java)
            if (kotlinExtension != null) {
                val enabledTargetNames = kotlinExtension.targets.names
                val mismatches = findPlatformsWithoutEnabledKotlinTarget(extension.platforms, enabledTargetNames)
                mismatches.forEach { variantName ->
                    project.logger.warn(
                        "python { } declares '$variantName', but Kotlin target " +
                            "'${PlatformTargetMapping.kotlinTargetName(variantName)}' is not enabled " +
                            "in this project's kotlin { } block.",
                    )
                }
            }
            // The naive copy-to-`build/pythonLibraries`-then-to-`src/main/assets/python` logic that
            // used to live here is gone: `docs/ecosystem.md`'s toolchain gap list ("Delete redundant
            // tasks ... and asset copy") named it directly, and it is now dead weight rather than a
            // second code path doing the same job -- `buildTask` (`BuildPythonArtifactTask`) already
            // delegates the real work to `pypackpack`'s `ResourceBundler` into `build/pythonBundle`
            // (this task's own report; `docs/ecosystem.md` §1, §5). Confirmed nothing depended on
            // it before deleting: no source under `usage-example/` reads `src/main/assets/python` or
            // `build/pythonLibraries`, `usage-example` itself never sets `python.localLibraryPath`
            // today, and `copyPythonLibrariesToAssets`/`preBuild` wiring existed only inside this
            // now-removed block, so nothing outside it could have depended on that task by name
            // either. Wiring the real bundle output into Android assets (or any other platform's
            // resource step) is a separate, not-yet-designed follow-up, not a like-for-like
            // replacement of this naive copy.

            // `buildFeatures { compose = true }`, Python half: `pythonx-compose` joins the install
            // list, a wheel directory joins pip's `find-links`, a missing property fails this task's
            // action only (`resolveComposePythonInstall`).
            val composePython = resolveComposePythonInstall(
                extension.buildFeatures.compose,
                project.findProperty(COMPOSE_PYTHON_PROPERTY)?.toString(),
                project.projectDir,
            )
            val pip = resolvePipSettings(extension.defaultConfig.pip, project.projectDir)
            val pipArgumentsWithCompose = mergeComposeFindLinks(pip.arguments.orEmpty(), composePython.findLinks)
            installTask.configure {
                dependenciesList = collectInstallDependencies(extension.sourceSets.allSourceSets()) +
                    composePython.requirements
                integrationsList = collectIntegrationDependencies(extension.sourceSets.allSourceSets())
                pipArguments = pipArgumentsWithCompose
                pipRejection = pip.rejection
                composeRejection = composePython.rejection
            }

            // Per-target installation (SPEC §1.10, #16). `installPythonDependencies` above stays: its
            // `uv add` records every source set's dependencies in the package's pyproject.toml and
            // leaves the `<package>/.venv` that `compileLevel = "bytecode"` compiles with. What reaches
            // a bundle is installed separately, per dependency set, for that set's own triple.
            val projectBuildDir = project.layout.buildDirectory.get().asFile
            val declaredSourceSets = extension.sourceSets.allSourceSets()
            val sourceSetRejection =
                unreachableSourceSetRejection(declaredSourceSets, extension.projectFlavors.all().map { it.name })
            val targetArguments = targetInstallArguments(pythonSdk?.version, pipArgumentsWithCompose)
            val hasPackage = resolvedPackageDir != null
            // docs/SPEC.md §1.18 (Decision (i), team lead 2026-11-27): the check resolves the app's dependencies from
            // what each dependency set installs for its target, so it waits for those installs.
            fun checkAgainstTargetInstall(dependencySet: String, install: TaskProvider<InstallTargetDependenciesTask>) {
                val dir = targetDependenciesDir(projectBuildDir, dependencySet)
                typedpythonCheckTask.configure {
                    targetSearchPaths = targetSearchPaths + dir
                    targetSearchSources.from(project.fileTree(dir) { include("**/*.py", "**/*.pyi") })
                    dependsOn(install)
                }
            }

            fun registerTargetInstall(
                taskSuffix: String,
                dependencySet: String,
                target: String,
                flavorName: String?,
            ): TaskProvider<InstallTargetDependenciesTask> {
                val platform = PythonStagingPlatform.forTarget(target)
                val setRequirements =
                    collectTargetDependencies(declaredSourceSets, platform, flavorName) + composePython.requirements
                return project.tasks.register<InstallTargetDependenciesTask>(INSTALL_TASK + taskSuffix) {
                    group = TASK_GROUP
                    description = "Installs the Python dependencies of " +
                        dependencySourceSetNames(platform, flavorName).joinToString(", ") +
                        " for $target into build/$TARGET_DEPENDENCIES_DIRECTORY/$dependencySet"
                    requirements = setRequirements.distinct()
                    pythonPlatform = target
                    installArguments = targetArguments
                    rejection = composePython.rejection ?: sourceSetRejection
                    pipRejection = pip.rejection
                    installDir = targetDependenciesDir(projectBuildDir, dependencySet)
                    jitRecipeDirs = pip.jitRecipeDirs
                    crossDir = File(projectBuildDir, CROSS_BUILD_DIRECTORY)
                    ndkPath = resolveAndroidNdk(System.getenv(), readAndroidSdkDir(project.rootDir))?.path
                    // No package means no bundle reads this directory (`BuildPythonArtifactTask` skips
                    // too), so nothing is downloaded for it.
                    onlyIf { hasPackage }
                }
            }

            // Kotlin half: see `resolveComposeKotlinDependency` for why a missing coordinate fails
            // configuration here and why a project without Kotlin Multiplatform only gets a warning.
            when (
                val composeKotlin = resolveComposeKotlinDependency(
                    extension.buildFeatures.compose,
                    kotlinExtension != null,
                    project.findProperty(COMPOSE_KOTLIN_PROPERTY)?.toString(),
                    project.findProperty(COMPOSE_KOTLIN_SOURCE_SET_PROPERTY)?.toString(),
                    kotlinExtension?.sourceSets?.names.orEmpty(),
                )
            ) {
                is ComposeKotlinDependency.Add ->
                    kotlinExtension!!.sourceSets.getByName(composeKotlin.sourceSet).dependencies {
                        implementation(composeKotlin.coordinate)
                    }
                is ComposeKotlinDependency.Skipped -> project.logger.warn(composeKotlin.reason)
                ComposeKotlinDependency.None -> Unit
            }

            // ---------------------------------------------------------------------------------
            // hotReload / codePush task registration.
            //
            // "성립하는 부분": DSL 검증 + 태스크 등록. 태스크가 하는 것과 못 하는 것을 태스크 자체가 말한다.
            //
            // hotReload: the changed staged .py files over the live channel to the running debug app's dev agent
            //   (docs/SPEC.md §1.14, toolchain#150 M2). Re-importing them is python-multiplatform's job.
            //
            // codePush: DSL validation only. Upload is NOT implemented -- there is no server.
            //   CodePushPendingTask prints this explicitly when run, matching pypackpack's
            //   UnimplementedDeployer pattern ("Result.failure, not TODO()").
            // ---------------------------------------------------------------------------------
            val anyBuildTypeEnablesHotReload = extension.buildTypes.all().any { it.enableHotReload }
            val anyBuildTypeEnablesCodePush = extension.buildTypes.all().any { it.enableCodePush }

            // Validate first; an invalid cert combination fails configuration before any task runs.
            val hotReloadConfig = validateHotReloadConfig(
                enabled = anyBuildTypeEnablesHotReload,
                ext = extension.packaging.hotReload,
            )
            val codePushConfig = validateCodePushConfig(
                enabled = anyBuildTypeEnablesCodePush,
                ext = extension.packaging.codePush,
            )

            val hotReloadTarget = (project.findProperty("python.hotReloadTarget") as? String)?.takeIf { it.isNotBlank() }
                ?: if (ANDROID_PLUGIN_IDS.any { project.plugins.hasPlugin(it) }) {
                    PythonStagingPlatform.ANDROID.directoryName
                } else {
                    "run"
                }
            val hotReloadPlatform = when (hotReloadTarget) {
                PythonStagingPlatform.ANDROID.directoryName -> PythonStagingPlatform.ANDROID
                PythonStagingPlatform.IOS.directoryName -> PythonStagingPlatform.IOS
                else -> PythonStagingPlatform.DESKTOP
            }
            project.tasks.register<HotReloadPushTask>(HOT_RELOAD_TASK) {
                group = TASK_GROUP
                description = if (anyBuildTypeEnablesHotReload) {
                    "Pushes the changed staged Python files to the running debug app's dev agent " +
                        "(-Ppython.hotReloadTarget=$hotReloadTarget; --continuous to watch)."
                } else {
                    "Hot reload is not enabled for any build type. " +
                        "Set enableHotReload = true in python { buildTypes { getByName(\"debug\") { } } }."
                }
                hotReloadEnabled = hotReloadConfig.enabled
                if (hotReloadConfig.enabled) {
                    val stage = stageTasks.getValue(hotReloadPlatform)
                    dependsOn(stage)
                    payloadDir = stage.get().let { File(it.destinationDir, it.payloadPath) }
                    connectionFile = File(project.layout.buildDirectory.get().asFile, "$DEV_AGENT_CONNECTION_DIRECTORY/$hotReloadTarget.json")
                    connectionHint = when (hotReloadPlatform) {
                        PythonStagingPlatform.ANDROID -> {
                            // Registered only when the active build type carries the agent; matching tolerates its absence.
                            dependsOn(project.tasks.matching { it.name == DEV_AGENT_CONNECT_ANDROID_TASK })
                            "Install and start the debug app; $DEV_AGENT_CONNECT_ANDROID_TASK (which this task runs first) forwards its port"
                        }
                        PythonStagingPlatform.IOS -> "Build, install and start the debug iOS app; its staging writes this file"
                        else -> "Start the app with its run task ('$hotReloadTarget'), which writes this file, or pass -Ppython.hotReloadTarget=<name>"
                    }
                }
            }

            project.tasks.register<CodePushPendingTask>(CODE_PUSH_TASK) {
                group = TASK_GROUP
                description = if (anyBuildTypeEnablesCodePush) {
                    "Code push is enabled but the upload client is not implemented yet. " +
                        "See CodePushPendingTask kdoc for the boundary explanation."
                } else {
                    "Code push is not enabled for any build type. " +
                        "Set enableCodePush = true in python { buildTypes { getByName(\"release\") { } } }."
                }
                codePushEnabled = codePushConfig.enabled
                serverHost = codePushConfig.serverHost
            }

            // ---------------------------------------------------------------------------------
            // The per-variant task graph. Everything above this point either validates a declared
            // value or rejects it; this is what finally *routes* one. See `resolveVariants` and
            // `PythonPluginVariantGraphTest` for the design and its grounds (one task per variant,
            // not one task looping variants; `<verb><PlatformVariant><BuildType>` naming; opt-in via
            // a declared platform variant so the existing chain is untouched).
            // ---------------------------------------------------------------------------------
            val variants = resolveVariants(extension.platforms, extension.buildTypes, extension.projectFlavors)
            val bundleRoot = File(project.layout.buildDirectory.get().asFile, "pythonBundle")
            // Hoisted out of the `variants.isEmpty()` branch it used to live in: staging has to know
            // which build type is active in *both* cases -- to pick a variant's bundle in one, and
            // to name the one it staged in the other.
            val requestedBuildType = (project.findProperty("python.buildType") as? String) ?: DEFAULT_BUILD_TYPE
            val activeBuildTypeName = resolveActiveBuildType(extension.buildTypes, requestedBuildType)
            val activeFlavorName = resolveActiveFlavor(extension.projectFlavors, project.findProperty("python.flavor") as? String)
            buildTask.configure { flavorRejection = flavorsWithoutVariantsRejection(extension.projectFlavors, variants) }
            configureDevAgent(project, stageTasks, devAgentEnabled(extension.buildTypes, activeBuildTypeName))

            if (variants.isEmpty()) {
                // No declared platform variant: exactly the pre-graph behavior, unchanged. One host
                // target, and the build type picked by a project property because there is no
                // variant task name to ask for -- `-Ppython.buildType=release`, defaulting to
                // `"debug"`. `resolveActiveBuildType` fails loudly on an undeclared name rather than
                // silently falling back, so a typo in `-P` surfaces immediately.
                val activeBuildType = extension.buildTypes.all().firstOrNull { it.name == activeBuildTypeName }
                // The host bundle carries the host triple's wheels: `commonMain` + `desktopMain`,
                // installed for `Platforms.detectHostTarget()` -- the triple `buildTask.target`
                // defaults to. Installed packages come first in `libDirs`, so a directory the
                // consumer declares with `libDirs(...)` (a vendored tree) overrides them.
                val hostInstall = registerTargetInstall("Host", HOST_DEPENDENCY_SET, Platforms.detectHostTarget(), null)
                checkAgainstTargetInstall(HOST_DEPENDENCY_SET, hostInstall)
                buildTask.configure {
                    pythonVersionRejection = pythonVersionRejectionFor(hostEmbedLevel, Platforms.detectHostTarget())
                    libDirs = listOf(targetDependenciesDir(projectBuildDir, HOST_DEPENDENCY_SET)) + resolvedLibDirs
                    dependsOn(hostInstall)
                    buildType = activeBuildTypeName
                    compileLevel = activeBuildType?.compileLevel ?: ""
                    metaDirs = resolveBundledMetaDirs(
                        resolvedMetaDirs,
                        extension.buildFeatures.metaclass,
                        activeBuildType?.excludeMetaclass ?: false,
                    )
                }

                // Every destination gets the one host bundle, because that is the only bundle that
                // exists. It carries the *host* family's `src/<family>` overlay, which is wrong for
                // Android and iOS -- so it is a warning, not silence: declaring a platform variant is
                // what makes each destination get a bundle built for it.
                val hostTarget = Platforms.detectHostTarget()
                stageTasks.forEach { (platform, stageTask) ->
                    stageTask.configure {
                        bundleDir = bundleRoot
                        variantName = "host-$activeBuildTypeName"
                        dependsOn(buildTask)
                    }
                    if (PythonStagingPlatform.forTarget(hostTarget) != platform) {
                        project.logger.info(
                            "Staging the host bundle ($hostTarget) into ${platform.name.lowercase()}'s " +
                                "packaging step: no platform variant is declared in python { }, so " +
                                "there is no ${platform.name.lowercase()} bundle to stage instead.",
                        )
                    }
                }
            } else {
                // One install per dependency set (platform variant x flavor), shared by its build types.
                val targetInstalls = mutableMapOf<String, TaskProvider<InstallTargetDependenciesTask>>()
                variants.forEach { variant ->
                    val variantBundleDir = File(bundleRoot, variant.dirName)
                    val targetInstall = targetInstalls.getOrPut(variant.dependencySetName) {
                        registerTargetInstall(
                            variant.dependencyTaskSuffix,
                            variant.dependencySetName,
                            variant.target,
                            variant.flavorName,
                        ).also { checkAgainstTargetInstall(variant.dependencySetName, it) }
                    }

                    val variantFamily = Platforms.getPlatformFamily(variant.target)
                    val (variantEmbedLevel, variantEmbedWarning) =
                        resolveEmbedLevel(extension.packaging.embedLevel, embedOverride, variantFamily)
                    variantEmbedWarning?.let { project.logger.warn("${variant.dirName}: $it") }

                    val variantBuildTask =
                        project.tasks.register<BuildPythonArtifactTask>(BUILD_TASK + variant.taskSuffix) {
                            group = TASK_GROUP
                            description =
                                "Builds the Python bundle for ${variant.platformVariantName} " +
                                    "(${variant.target}, ${variant.buildTypeName})"
                            pythonVersion = pythonVersionLabel
                            pythonSdkRejection = pythonSdk?.rejection
                            compileSdkVersion = compileSdkLabel
                            versionName = payloadVersionName
                            versionCode = payloadVersionCode
                            packageDir = resolvedPackageDir
                            metaDirs = resolveBundledMetaDirs(
                                resolvedMetaDirs,
                                extension.buildFeatures.metaclass,
                                extension.buildTypes.all()
                                    .firstOrNull { it.name == variant.buildTypeName }?.excludeMetaclass ?: false,
                            )
                            // Installed packages first, so a declared `libDirs(...)` overrides them.
                            libDirs = listOf(targetDependenciesDir(projectBuildDir, variant.dependencySetName)) +
                                resolvedLibDirs
                            target = variant.target
                            buildType = variant.buildTypeName
                            // Raw, not resolved: an unsupported level must fail this one task at
                            // execution, not configuration for every variant. See
                            // `BuildPythonArtifactTask.compileLevel`.
                            compileLevel = variant.compileLevel
                            minSdk = variant.minSdk
                            bundleDir = variantBundleDir
                            pythonVersionRejection = pythonVersionRejectionFor(variantEmbedLevel, variant.target)
                            dependsOn(targetInstall, typedpythonCheckTask)
                            // docs/SPEC.md §1.10 (Decision (a), team lead 2026-11-27): the host `uv add` leaves the
                            // `<package>/.venv` whose interpreter `bytecode`, `mixed` and `native` compile with; an
                            // `instant` variant reads nothing from it, so a dependency without a host wheel must not
                            // stop it. A level that is not one keeps the dependency; this task refuses it at execution.
                            if (runCatching { compilesBytecode(resolveBuildLevel(variant.compileLevel)) }.getOrDefault(true)) {
                                dependsOn(installTask)
                            }
                        }

                    val variantPackageTask =
                        project.tasks.register<AssemblePythonPackageTask>(PACKAGE_TASK + variant.taskSuffix) {
                            group = TASK_GROUP
                            description =
                                "Packages the Python bundle for ${variant.platformVariantName} " +
                                    "(${variant.buildTypeName})"
                            embedLevel = variantEmbedLevel
                            embedFamily = variantFamily
                            embedWarning = variantEmbedWarning
                            interpreterVersion = expectedInterpreterVersion(variantEmbedLevel, pythonSdk)
                            fileName = extension.packaging.fileName
                            bundleDir = variantBundleDir
                            variantName = variant.dirName
                            dependsOn(variantBuildTask)
                        }

                    buildTask.configure { dependsOn(variantBuildTask) }
                    packageTask.configure { dependsOn(variantPackageTask) }
                }

                // `buildPython`/`packagePython` become lifecycle tasks, the way AGP's `assemble` is
                // once `assembleDebug`/`assembleRelease` exist: they keep their names (nothing that
                // invokes them today has to change) but stop doing work of their own, because doing
                // it would mean bundling the *host* triple that no declared variant asked for. An
                // `onlyIf { false }` action is Gradle's own idiom for that; the task reports SKIPPED
                // and its per-variant dependencies still run.
                buildTask.configure {
                    onlyIf { false }
                }
                packageTask.configure {
                    onlyIf { false }
                }
                project.logger.lifecycle(
                    "Python variant graph: " + variants.joinToString(", ") { "${it.dirName} -> ${it.target}" },
                )

                // One destination takes one directory, so one variant per destination is chosen --
                // see `selectStagingVariants` and `PythonPluginStagingTest` for the two rules and
                // what they are grounded in. A destination with no eligible variant is left staging
                // nothing rather than being handed a bundle built for a different platform.
                val selected = selectStagingVariants(variants, activeBuildTypeName, Platforms.detectHostTarget(), activeFlavorName)
                project.tasks.named(
                    org.thisisthepy.python.multiplatform.toolchain.bundle.STAGE_ANDROID_RUNTIME_LIBRARIES_TASK,
                    org.thisisthepy.python.multiplatform.toolchain.bundle.StageAndroidRuntimeLibrariesTask::class.java,
                ).configure { target = selected[PythonStagingPlatform.ANDROID]?.target }
                stageTasks.forEach { (platform, stageTask) ->
                    val variant = selected[platform]
                    if (variant == null) {
                        project.logger.info(
                            "No python { } platform variant of build type " +
                                "'$activeBuildTypeName' maps to ${platform.name.lowercase()}, so " +
                                "${STAGE_TASK + platform.taskSuffix} stages nothing.",
                        )
                        stageTask.configure { bundleDir = File(bundleRoot, "unselected-${platform.directoryName}") }
                        return@forEach
                    }
                    stageTask.configure {
                        bundleDir = File(bundleRoot, variant.dirName)
                        variantName = variant.dirName
                        dependsOn(BUILD_TASK + variant.taskSuffix)
                    }
                }
                project.logger.lifecycle(
                    "Python staging: " + PythonStagingPlatform.values().joinToString(", ") { platform ->
                        "${platform.directoryName} <- ${selected[platform]?.dirName ?: "(nothing)"}"
                    },
                )
            }
        }
    }
}

/**
 * Registers the three destination staging tasks plus the lifecycle task that runs all of them.
 *
 * Called from `apply`, not from `afterEvaluate` -- see the call site for why that is forced by AGP's
 * source-set reading, and [PythonStagingPlatform.rootIn] for what it costs (the destination path
 * cannot depend on the DSL).
 */
private fun registerStagingTasks(project: Project): Map<PythonStagingPlatform, TaskProvider<StagePythonBundleTask>> {
    val buildDir = project.layout.buildDirectory.get().asFile
    val tasks = PythonStagingPlatform.values().associateWith { platform ->
        project.tasks.register<StagePythonBundleTask>(PythonPlugin.STAGE_TASK + platform.taskSuffix) {
            group = PythonPlugin.TASK_GROUP
            description = "Stages the built Python bundle where ${platform.directoryName} packaging reads it"
            destinationDir = platform.rootIn(buildDir)
            // The default the variant selection overrides; set here so the task never resolves it at execution
            // time (toolchain#186).
            bundleDir = File(buildDir, "pythonBundle")
        }
    }
    project.tasks.register(PythonPlugin.STAGE_TASK) {
        group = PythonPlugin.TASK_GROUP
        description = "Stages the built Python bundle into every platform destination this project has"
        dependsOn(tasks.values)
    }
    return tasks
}

/**
 * Hands each staged root to the packaging step that reads it.
 *
 * Three destinations, and they are not equally solved -- the honest summary of what each line below
 * achieves:
 *
 * - **Desktop is wired end to end.** The staged root is added to the JVM target's own
 *   `processResources`, so the payload is inside `desktopJar` and inside the `run` task's runtime
 *   classpath directory. `from(task)` carries the task dependency as well as the files, which is
 *   why no separate `dependsOn` is needed.
 * - **Android is wired end to end.** The staged root is registered as an extra asset source root on
 *   `main`, so it is merged into `assets/` in the APK -- without generating anything into `src/`,
 *   which is what the deleted `afterEvaluate` copy did.
 * - **iOS is staged but not attached.** A Kotlin/Native framework has no Gradle-side resource
 *   mechanism to add files to: resources reach an iOS app through an Xcode "Copy Bundle Resources"
 *   build phase, in a project file this plugin does not own (`usage-example`'s is
 *   `src/iosMain/app.xcodeproj`, hand-maintained). The staged directory is produced and its path is
 *   logged so the phase can point at it; automating the `.pbxproj` edit is a separate piece of work
 *   and is not pretended to be done here.
 *
 * AGP and the Kotlin Multiplatform plugin are reached through `plugins.withId`, not by assuming they
 * are already applied: this plugin may be applied before either, and `withId` fires whichever way
 * round it happens. AGP is additionally not on this plugin's own compile classpath -- only
 * `kotlin-gradle-plugin` is (`toolchain/build.gradle.kts`) -- so its source sets are reached
 * reflectively, with a message rather than a `ClassCastException` if that surface moves.
 */
private fun attachStagingToPackaging(
    project: Project,
    stageTasks: Map<PythonStagingPlatform, TaskProvider<StagePythonBundleTask>>,
) {
    val desktopStage = stageTasks.getValue(PythonStagingPlatform.DESKTOP)
    project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        val kotlin = project.extensions.findByType(KotlinMultiplatformExtension::class.java) ?: return@withId
        // A live view: `kotlin { jvm("desktop") }` is declared after `plugins { }`, so the target
        // does not exist yet at this point and `forEach` would see nothing.
        kotlin.targets.matching { it.platformType == KotlinPlatformType.jvm }.all {
            // `"<target>ProcessResources"` rather than `KotlinCompilation.processResourcesTaskName`:
            // that property is not on the `kotlin-gradle-plugin-api` interface (checked with
            // `javap` against 2.0.20 -- `KotlinCompilation` exposes `compileKotlinTaskName` and
            // `compileAllTaskName` and no resources equivalent), so reaching it would mean an
            // internal type. `tasks.matching` is also a live view, so it is unaffected by whether
            // the target's tasks exist yet, and matches nothing rather than failing if the naming
            // convention ever changes -- with the `warn` below saying so.
            val resourcesTaskName = "${name}ProcessResources"
            var found = false
            project.tasks.matching { it.name == resourcesTaskName }.configureEach {
                found = true
                val copy = this as? org.gradle.api.tasks.Copy
                if (copy == null) {
                    // Never observed; recorded rather than silently swallowed, because a
                    // `dependsOn` alone would make the task run and put nothing in the jar.
                    dependsOn(desktopStage)
                    project.logger.warn(
                        "$resourcesTaskName is not a Copy task, so the staged Python payload could " +
                            "not be added to its resources; the desktop artifact will contain no Python.",
                    )
                } else {
                    copy.from(desktopStage)
                }
            }
            project.gradle.taskGraph.whenReady {
                if (!found) {
                    project.logger.info(
                        "no '$resourcesTaskName' task exists, so the staged Python payload was not " +
                            "added to the '$name' JVM target's resources.",
                    )
                }
            }
        }
    }

    val androidStage = stageTasks.getValue(PythonStagingPlatform.ANDROID)
    val buildDir = project.layout.buildDirectory.get().asFile
    val androidRoot = PythonStagingPlatform.ANDROID.rootIn(buildDir)
    // toolchain#155: the NDK runtime libraries (libc++_shared.so) the staged extensions need, per ABI, in a
    // jniLibs root; the staged variant's triple is filled in with the staging selection below.
    val runtimeRoot = org.thisisthepy.python.multiplatform.toolchain.bundle.androidRuntimeLibrariesRoot(buildDir)
    val runtimeStage = project.tasks.register<org.thisisthepy.python.multiplatform.toolchain.bundle.StageAndroidRuntimeLibrariesTask>(
        org.thisisthepy.python.multiplatform.toolchain.bundle.STAGE_ANDROID_RUNTIME_LIBRARIES_TASK,
    ) {
        group = PythonPlugin.TASK_GROUP
        description = "Puts the NDK runtime libraries (libc++_shared.so) the staged Android extensions need into jniLibs"
        payloadDir = File(androidRoot, PythonStagingLayout.PAYLOAD_ROOT)
        destinationDir = runtimeRoot
        ndkPath = resolveAndroidNdk(System.getenv(), readAndroidSdkDir(project.rootDir))?.path
        dependsOn(androidStage)
    }
    ANDROID_SOURCE_SET_PLUGIN_IDS.forEach { pluginId ->
        project.plugins.withId(pluginId) {
            registerAndroidSourceDirectory(project, "getAssets", androidRoot, "the staged Python payload will not reach the APK")
            registerAndroidSourceDirectory(
                project, "getJniLibs", runtimeRoot,
                "the NDK runtime libraries the staged extensions need will not reach the APK",
            )
            // `assets.srcDir(File)` carries no task dependency, so the producing task has to be
            // named. `preBuild` is AGP's own documented anchor and is what the deleted copy used;
            // the merge tasks are added as well because they are what actually reads the directory
            // and `preBuild` being upstream of them is a convention, not a guarantee.
            project.tasks.matching {
                it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("Assets"))
            }.configureEach { dependsOn(androidStage) }
            // The same for jniLibs: `merge<Variant>JniLibFolders` reads the directory.
            project.tasks.matching {
                it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("JniLibFolders"))
            }.configureEach { dependsOn(runtimeStage) }
        }
    }
    // toolchain#193: AGP 9's Android target of a Kotlin Multiplatform library has no `android.sourceSets` and no
    // `preBuild`. Its one variant takes the two directories through the variant API, and the application that
    // depends on the module gets them with the library.
    project.plugins.withId(ANDROID_KOTLIN_MULTIPLATFORM_LIBRARY_PLUGIN_ID) {
        registerAndroidVariantSourceDirectories(
            project,
            listOf(
                Triple("getAssets", androidRoot, "the staged Python payload will not reach the APK"),
                Triple("getJniLibs", runtimeRoot, "the NDK runtime libraries the staged extensions need will not reach the APK"),
            ),
        )
        project.tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }
            .configureEach { dependsOn(androidStage) }
        project.tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }
            .configureEach { dependsOn(runtimeStage) }
        warnAboutApplicationsDroppingUnderscoreDirectories(project)
    }
}

/**
 * toolchain#193 (Decision A, team lead 2026-12-13): the staged payload is this library's assets, and the
 * application that packages them applies its own `ignoreAssetsPatterns` when it merges. This plugin is not
 * applied there, so it cannot remove [ANDROID_UNDERSCORE_DIRECTORY_PATTERN] as [keepUnderscoreAssetDirectories]
 * does in its own module: the application's build file has to. Once every project is evaluated, each
 * `com.android.application` module of the build whose patterns still hold that entry (AGP's default when it
 * sets none) gets one warning naming the line to write. Read only, and best effort: a pattern list that cannot
 * be read says nothing.
 */
private fun warnAboutApplicationsDroppingUnderscoreDirectories(project: Project) {
    project.gradle.projectsEvaluated {
        project.rootProject.allprojects.filter { it != project && it.plugins.hasPlugin("com.android.application") }.forEach { app ->
            val patterns = runCatching {
                val android = app.extensions.findByName("android") ?: return@runCatching null
                val resources = android.javaClass.methods.first { it.name == "getAndroidResources" && it.parameterCount == 0 }
                    .invoke(android)
                @Suppress("UNCHECKED_CAST")
                resources!!.javaClass.methods.first { it.name == "getIgnoreAssetsPatterns" && it.parameterCount == 0 }
                    .invoke(resources) as Collection<String>
            }.getOrNull() ?: return@forEach
            if (ignoreAssetsPatternsKeepingUnderscoreDirectories(patterns) != null) {
                project.logger.warn(androidApplicationIgnoreAssetsWarning(app.path, project.path))
            }
        }
    }
}

/** The line an application module needs: AGP's default pattern without [ANDROID_UNDERSCORE_DIRECTORY_PATTERN]. */
val ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES: String =
    ANDROID_DEFAULT_IGNORE_ASSETS_PATTERN.split(':').filter { it != ANDROID_UNDERSCORE_DIRECTORY_PATTERN }.joinToString(":")

/** What [warnAboutApplicationsDroppingUnderscoreDirectories] says about the application [appPath]. */
fun androidApplicationIgnoreAssetsWarning(appPath: String, libraryPath: String): String =
    "python: the Android application '$appPath' still ignores asset directories starting with `_` " +
        "(\"$ANDROID_UNDERSCORE_DIRECTORY_PATTERN\" in ignoreAssetsPatterns, AGP's default). If it packages the Python " +
        "payload of '$libraryPath', packages such as numpy (`_core`) will be missing from the APK. Add to its " +
        "android { } block: androidResources { ignoreAssetsPattern = " +
        "\"$ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES\" } (toolchain#166, #193)."

/** The Android plugins whose module holds `android.sourceSets`: an application or a library of its own. */
private val ANDROID_SOURCE_SET_PLUGIN_IDS = listOf("com.android.application", "com.android.library")

/** AGP 9's layout for a Kotlin Multiplatform module with an Android target (toolchain#193). */
const val ANDROID_KOTLIN_MULTIPLATFORM_LIBRARY_PLUGIN_ID = "com.android.kotlin.multiplatform.library"

/** Every Android plugin this plugin attaches to. */
private val ANDROID_PLUGIN_IDS = ANDROID_SOURCE_SET_PLUGIN_IDS + ANDROID_KOTLIN_MULTIPLATFORM_LIBRARY_PLUGIN_ID

/**
 * `androidComponents.onVariants { it.sources.<assets|jniLibs>?.addStaticSourceDirectory(directory) }`, reflectively
 * for the same reason as [registerAndroidSourceDirectory]. A static source directory has to exist when it is added,
 * so it is created here; the stage tasks fill it. `sources.assets` is null while the module's
 * `androidResources.enable` is false, which is this Android plugin's default: [keepUnderscoreAssetDirectories]
 * turns it on, and the warning below is what is left if that did not happen.
 */
private fun registerAndroidVariantSourceDirectories(project: Project, directories: List<Triple<String, File, String>>) {
    val components = project.extensions.findByName("androidComponents") ?: run {
        project.logger.warn(
            "the Android Kotlin Multiplatform library plugin is applied but there is no `androidComponents` " +
                "extension; ${directories.joinToString("; ") { it.third }}.",
        )
        return
    }
    runCatching {
        val selector = components.javaClass.methods.first { it.name == "selector" && it.parameterCount == 0 }.invoke(components)
        val all = selector!!.javaClass.methods.first { it.name == "all" && it.parameterCount == 0 }.invoke(selector)
        val onVariants = components.javaClass.methods.first {
            it.name == "onVariants" && it.parameterCount == 2 && it.parameterTypes[1] == org.gradle.api.Action::class.java
        }
        onVariants.invoke(
            components, all,
            object : org.gradle.api.Action<Any> {
                override fun execute(variant: Any) {
                    for ((accessor, directory, consequence) in directories) {
                        runCatching {
                            val sources = variant.javaClass.methods.first { it.name == "getSources" && it.parameterCount == 0 }
                                .invoke(variant)
                            val sourceDirectories = sources!!.javaClass.methods
                                .first { it.name == accessor && it.parameterCount == 0 }.invoke(sources)
                                ?: error(
                                    "the variant has no ${accessor.removePrefix("get").replaceFirstChar(Char::lowercase)} " +
                                        "(set androidResources { enable = true } on the Android target)",
                                )
                            directory.mkdirs()
                            sourceDirectories.javaClass.methods
                                .first { it.name == "addStaticSourceDirectory" && it.parameterCount == 1 }
                                .invoke(sourceDirectories, directory.absolutePath)
                        }.onFailure { error ->
                            project.logger.warn(
                                "could not add '$directory' to the Android variant through $accessor " +
                                    "(${error.cause?.message ?: error.message}); $consequence.",
                            )
                        }
                    }
                }
            },
        )
    }.onFailure { error ->
        project.logger.warn(
            "could not register an Android variant callback (${error.message}); " +
                "${directories.joinToString("; ") { it.third }}.",
        )
    }
}

/**
 * toolchain#162 (docs/SPEC.md §1.14; Decision (a), team lead 2026-11-27): Android refuses a socket, even on
 * loopback, to an app without `android.permission.INTERNET`, so the dev agent could not listen in the debug APK.
 * Every AGP variant whose build type is [agentBuildType]'s answer (the active Python build type, when it enables
 * hot reload) merges [devAgentAndroidManifest], which declares INTERNET and nothing else. Other variants, a
 * release among them, get nothing from this plugin; an app that declares INTERNET itself merges to one entry.
 *
 * `androidComponents.onVariants(selector().all(), Action)` and `variant.sources.manifests.addStaticManifestFile`
 * (AGP 8.3+), reflectively for the same reason as [registerAndroidSourceDirectory]: AGP is not on this plugin's
 * compile classpath. The callback is registered when AGP is applied and runs once the build script is evaluated,
 * so [agentBuildType] reads the finished `python { }` block whichever plugin is applied first.
 */
private fun attachDevAgentInternetPermission(project: Project, agentBuildType: () -> String?) {
    val consequence = "the debug APK gets no android.permission.INTERNET, so python-multiplatform's dev agent " +
        "cannot listen (declare the permission in the app's debug manifest)"
    ANDROID_PLUGIN_IDS.forEach { pluginId ->
        project.plugins.withId(pluginId) {
            val components = project.extensions.findByName("androidComponents") ?: run {
                project.logger.warn("an Android plugin is applied but there is no `androidComponents` extension; $consequence.")
                return@withId
            }
            val addDevAgentManifest = project.devAgentManifestAdder(agentBuildType, consequence)
            runCatching {
                val selector = components.javaClass.methods.first { it.name == "selector" && it.parameterCount == 0 }
                    .invoke(components)
                val all = selector!!.javaClass.methods.first { it.name == "all" && it.parameterCount == 0 }.invoke(selector)
                val onVariants = components.javaClass.methods.first {
                    it.name == "onVariants" && it.parameterCount == 2 &&
                        it.parameterTypes[1] == org.gradle.api.Action::class.java
                }
                onVariants.invoke(
                    components, all,
                    object : org.gradle.api.Action<Any> {
                        override fun execute(variant: Any) = addDevAgentManifest(variant)
                    },
                )
            }.onFailure { error ->
                project.logger.warn("could not register an Android variant callback (${error.message}); $consequence.")
            }
        }
    }
}

/**
 * AGP's built-in `ignoreAssetsPatterns` when an app sets none (sdk-common's `PatternBasedFileFilter`, AGP 8.5),
 * written out because AGP applies it only at merge time, after a plugin could edit it.
 */
const val ANDROID_DEFAULT_IGNORE_ASSETS_PATTERN = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"

/** The entry of [ANDROID_DEFAULT_IGNORE_ASSETS_PATTERN] that drops every asset directory whose name starts with `_`. */
const val ANDROID_UNDERSCORE_DIRECTORY_PATTERN = "<dir>_*"

/**
 * The app's `ignoreAssetsPatterns` without [ANDROID_UNDERSCORE_DIRECTORY_PATTERN]: every other entry kept in order,
 * AGP's default standing in for an empty list. Null when there is nothing to remove.
 */
fun ignoreAssetsPatternsKeepingUnderscoreDirectories(patterns: Collection<String>): List<String>? {
    val effective = patterns.ifEmpty { ANDROID_DEFAULT_IGNORE_ASSETS_PATTERN.split(':') }
    return if (ANDROID_UNDERSCORE_DIRECTORY_PATTERN in effective) effective.filter { it != ANDROID_UNDERSCORE_DIRECTORY_PATTERN } else null
}

/**
 * toolchain#166 (docs/SPEC.md §1.13; Decision (a), team lead 2026-11-27): AGP's default `ignoreAssetsPatterns`
 * holds [ANDROID_UNDERSCORE_DIRECTORY_PATTERN], so `merge*Assets` dropped every staged Python directory starting
 * with `_` (torch's `_dynamo`, numpy's `_core`) and the app failed with "No module named". Once the app's DSL is
 * final (`androidComponents.finalizeDsl`), that one entry is removed and every other pattern kept, the app's own
 * included. AGP applies the patterns to the whole app, so its own `_` asset directories are packaged too. One line
 * is logged when something was removed.
 */
private fun keepUnderscoreAssetDirectories(project: Project) {
    val consequence = "Python packages with a directory starting with `_` (numpy's `_core`) are missing from the APK; " +
        "remove \"$ANDROID_UNDERSCORE_DIRECTORY_PATTERN\" from android { androidResources { ignoreAssetsPatterns } } yourself"
    ANDROID_PLUGIN_IDS.forEach { pluginId ->
        project.plugins.withId(pluginId) {
            val components = project.extensions.findByName("androidComponents") ?: run {
                project.logger.warn("an Android plugin is applied but there is no `androidComponents` extension; $consequence.")
                return@withId
            }
            runCatching {
                val finalizeDsl = components.javaClass.methods.first {
                    it.name == "finalizeDsl" && it.parameterCount == 1 && it.parameterTypes[0] == org.gradle.api.Action::class.java
                }
                finalizeDsl.invoke(
                    components,
                    object : org.gradle.api.Action<Any> {
                        override fun execute(android: Any) = removeUnderscoreDirectoryPattern(project, android, consequence)
                    },
                )
            }.onFailure { error ->
                project.logger.warn("could not register an Android finalizeDsl callback (${error.message}); $consequence.")
            }
        }
    }
}

/** The `finalizeDsl` half of [keepUnderscoreAssetDirectories]: edits `android.androidResources.ignoreAssetsPatterns`. */
private fun removeUnderscoreDirectoryPattern(project: Project, android: Any, consequence: String) {
    runCatching {
        val resources = android.javaClass.methods.first { it.name == "getAndroidResources" && it.parameterCount == 0 }
            .invoke(android)
        enableAndroidResourcesOfAKotlinMultiplatformLibrary(project, resources!!)
        @Suppress("UNCHECKED_CAST")
        val patterns = resources!!.javaClass.methods.first { it.name == "getIgnoreAssetsPatterns" && it.parameterCount == 0 }
            .invoke(resources) as MutableCollection<String>
        val kept = ignoreAssetsPatternsKeepingUnderscoreDirectories(patterns) ?: return
        patterns.clear()
        patterns.addAll(kept)
        project.logger.lifecycle(
            "python: removed \"$ANDROID_UNDERSCORE_DIRECTORY_PATTERN\" from ignoreAssetsPatterns, which would drop the staged " +
                "Python directories starting with `_` (toolchain#166); the other patterns are kept.",
        )
    }.onFailure { error ->
        project.logger.warn("could not adjust android.androidResources.ignoreAssetsPatterns (${error.message}); $consequence.")
    }
}

/**
 * toolchain#193: assets are part of a Kotlin Multiplatform library's Android resources, which that plugin leaves
 * off by default, and the staged Python payload is assets. Turned on with one line logged, because the
 * alternative is an APK without Python. Other Android plugins have no such switch to turn.
 */
private fun enableAndroidResourcesOfAKotlinMultiplatformLibrary(project: Project, resources: Any) {
    if (!project.plugins.hasPlugin(ANDROID_KOTLIN_MULTIPLATFORM_LIBRARY_PLUGIN_ID)) return
    val getEnable = resources.javaClass.methods.firstOrNull { it.name == "getEnable" && it.parameterCount == 0 } ?: return
    if (getEnable.invoke(resources) == true) return
    resources.javaClass.methods.first { it.name == "setEnable" && it.parameterCount == 1 }.invoke(resources, true)
    project.logger.lifecycle(
        "python: set androidResources.enable = true on the Android target, which the staged Python payload " +
            "(assets) needs to reach the APK (toolchain#193).",
    )
}

/** The per-variant half of [attachDevAgentInternetPermission]; see there. */
private fun Project.devAgentManifestAdder(agentBuildType: () -> String?, consequence: String): (Any) -> Unit = { variant ->
    runCatching {
        val buildType = variant.javaClass.methods.first { it.name == "getBuildType" && it.parameterCount == 0 }
            .invoke(variant) as String?
        val wanted = agentBuildType() ?: return@runCatching
        // A Kotlin Multiplatform library's one variant has no build type (toolchain#193): it follows the active
        // Python build type alone. That plugin merges no manifest but its main one, so the permission is written
        // into the library's merged manifest, which the application that depends on the module merges.
        if (buildType == null) {
            transformMergedManifestForDevAgent(variant)
            return@runCatching
        }
        if (buildType != wanted) return@runCatching
        val sources = variant.javaClass.methods.first { it.name == "getSources" && it.parameterCount == 0 }
            .invoke(variant)
        val manifests = sources!!.javaClass.methods.first { it.name == "getManifests" && it.parameterCount == 0 }
            .invoke(sources)
        val manifest = devAgentAndroidManifest(layout.buildDirectory.get().asFile)
        manifests!!.javaClass.methods.first { it.name == "addStaticManifestFile" && it.parameterCount == 1 }
            .invoke(manifests, manifest.absolutePath)
    }.onFailure { error ->
        logger.warn("could not add the dev-agent manifest to an Android variant (${error.message}); $consequence.")
    }
}

/**
 * `variant.artifacts.use(task).wiredWithFiles(in, out).toTransform(SingleArtifact.MERGED_MANIFEST)`, reflectively
 * (AGP is not on this plugin's compile classpath; its classes are loaded through the variant's own class loader).
 */
private fun Project.transformMergedManifestForDevAgent(variant: Any) {
    val task = tasks.register(
        org.thisisthepy.python.multiplatform.toolchain.devagent.ADD_DEV_AGENT_INTERNET_PERMISSION_TASK,
        org.thisisthepy.python.multiplatform.toolchain.devagent.AddDevAgentInternetPermissionTask::class.java,
    ) {
        group = PythonPlugin.TASK_GROUP
        description = "Declares android.permission.INTERNET in the Android library's merged manifest, for the dev agent"
    }
    val artifacts = variant.javaClass.methods.first { it.name == "getArtifacts" && it.parameterCount == 0 }.invoke(variant)
    val use = artifacts!!.javaClass.methods.first {
        it.name == "use" && it.parameterCount == 1 && it.parameterTypes[0] == TaskProvider::class.java
    }.invoke(artifacts, task)
    val input: (org.thisisthepy.python.multiplatform.toolchain.devagent.AddDevAgentInternetPermissionTask) ->
    org.gradle.api.file.RegularFileProperty = { it.mergedManifest }
    val output: (org.thisisthepy.python.multiplatform.toolchain.devagent.AddDevAgentInternetPermissionTask) ->
    org.gradle.api.file.RegularFileProperty = { it.updatedManifest }
    val wired = use!!.javaClass.methods.first { it.name == "wiredWithFiles" && it.parameterCount == 2 }
        .invoke(use, input, output)
    val mergedManifest = variant.javaClass.classLoader
        .loadClass("com.android.build.api.artifact.SingleArtifact\$MERGED_MANIFEST").getField("INSTANCE").get(null)
    wired!!.javaClass.methods.first { it.name == "toTransform" && it.parameterCount == 1 }.invoke(wired, mergedManifest)
}

/**
 * `android.sourceSets.getByName("main").<assets|jniLibs>.srcDir(directory)`, reflectively ([accessor] is
 * `getAssets` or `getJniLibs`).
 *
 * AGP is not a dependency of this plugin, so there is no `AndroidSourceSet` type to call. Each hop
 * fails with a message naming what was not found rather than an NPE or a `ClassCastException`,
 * because the failure mode this replaces -- the payload silently not reaching the APK -- is the one
 * thing this whole change exists to stop.
 */
private fun registerAndroidSourceDirectory(project: Project, accessor: String, directory: File, consequence: String) {
    val android = project.extensions.findByName("android") ?: run {
        project.logger.warn(
            "an Android plugin is applied but there is no `android` extension, so '$directory' was " +
                "not added to android.sourceSets.main; $consequence.",
        )
        return
    }
    runCatching {
        val sourceSets = android.javaClass.methods.first { it.name == "getSourceSets" && it.parameterCount == 0 }
            .invoke(android)
        val main = sourceSets!!.javaClass.methods.first { it.name == "getByName" && it.parameterCount == 1 }
            .invoke(sourceSets, "main")
        val sourceDirectories = main!!.javaClass.methods.first { it.name == accessor && it.parameterCount == 0 }
            .invoke(main)
        sourceDirectories!!.javaClass.methods.first { it.name == "srcDir" && it.parameterCount == 1 }
            .invoke(sourceDirectories, directory)
    }.onFailure { error ->
        project.logger.warn(
            "could not add '$directory' to android.sourceSets.main through $accessor " +
                "(${error.message}); $consequence.",
        )
    }
}

/**
 * toolchain#105: a build whose active Python build type enables hot reload stages the dev-agent marker into
 * every destination, and its desktop run tasks start an agent ([DevAgentLaunchAction]). Compose's `run` and
 * the Kotlin JVM target's `<target>Run` are the run tasks; a packaged distribution is launched by the OS, not
 * by Gradle, so it gets the marker (it was built from this build type) but no variable from here.
 * Android and iOS stagings write the request into the marker, and `connectPythonAndroid` forwards its port.
 */
private fun configureDevAgent(
    project: Project,
    stageTasks: Map<PythonStagingPlatform, TaskProvider<StagePythonBundleTask>>,
    enabled: Boolean,
) {
    stageTasks.values.forEach { it.configure { devAgentMarker = enabled } }
    if (!enabled) return
    val connectionDir = File(project.layout.buildDirectory.get().asFile, DEV_AGENT_CONNECTION_DIRECTORY)
    // toolchain#150 M2/M3: the OS starts a mobile app, so its marker carries the request (Decision 15 (a)).
    listOf(PythonStagingPlatform.ANDROID, PythonStagingPlatform.IOS).forEach { platform ->
        stageTasks[platform]?.configure { devAgentConnectionFile = File(connectionDir, "${platform.directoryName}.json") }
    }
    if (stageTasks.containsKey(PythonStagingPlatform.ANDROID)) {
        project.tasks.register(DEV_AGENT_CONNECT_ANDROID_TASK, ConnectPythonDevAgentTask::class.java) {
            group = PythonPlugin.TASK_GROUP
            description = "Forwards the laptop's dev-agent port to the installed debug Android app (adb forward)."
            connectionFile = File(connectionDir, "${PythonStagingPlatform.ANDROID.directoryName}.json")
            sdkDir = readAndroidSdkDir(project.rootDir)
        }
    }
    val runTaskNames = mutableSetOf("run")
    project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        project.extensions.findByType(KotlinMultiplatformExtension::class.java)?.targets
            ?.matching { it.platformType == KotlinPlatformType.jvm }
            ?.all { runTaskNames += "${name}Run" }
    }
    project.tasks.withType(JavaExec::class.java).matching { it.name in runTaskNames }.configureEach {
        doFirst(DEV_AGENT_LAUNCH_ACTION, DevAgentLaunchAction(File(connectionDir, "$name.json")))
    }
}

/**
 * Picks the one variant each destination is staged from.
 *
 * Factored out of [PythonPlugin.apply] the same way [resolveActiveBuildType] and [resolveVariants]
 * were, so the rules can be exercised without a Gradle [Project] -- see `PythonPluginStagingTest`,
 * which carries the reasoning behind both of them.
 *
 * - Only variants of [activeBuildType] are eligible, because a destination that mixed build types
 *   would ship the release payload out of a debug build with nothing saying so.
 * - Among the eligible ones, desktop prefers the variant whose triple *is* [hostTarget] (three
 *   desktop families are three different `src/<family>` overlays and only one of them runs here),
 *   and falls back to the first declared. Android and iOS take the first declared, because at build
 *   level `instant` a resource bundle carries no per-ABI content for them to differ by.
 *
 * A destination with no eligible variant is absent from the result rather than filled in with
 * something built for another platform.
 */
fun selectStagingVariants(
    variants: List<PythonVariant>,
    activeBuildType: String,
    hostTarget: String,
    activeFlavor: String? = null,
): Map<PythonStagingPlatform, PythonVariant> {
    val eligible = variants.filter { it.buildTypeName == activeBuildType && (activeFlavor == null || it.flavorName == activeFlavor) }
    return PythonStagingPlatform.values().mapNotNull { platform ->
        val candidates = eligible.filter { PythonStagingPlatform.forTarget(it.target) == platform }
        val chosen = when (platform) {
            PythonStagingPlatform.DESKTOP -> candidates.firstOrNull { it.target == hostTarget } ?: candidates.firstOrNull()
            else -> candidates.firstOrNull()
        }
        chosen?.let { platform to it }
    }.toMap()
}

/** What `buildTypes { }` resolves to when a consumer declares none, matching the pre-graph default. */
const val DEFAULT_BUILD_TYPE = "debug"

/**
 * One node of the per-variant task graph: a declared `python { }` platform variant crossed
 * with a declared `python { buildTypes { ... } }` entry.
 *
 * Both dimensions are needed. The platform variant decides the `pypackpack` target triple and the
 * min SDK; the build type decides `BundleRequest.buildType` (which is `ppp`'s output path segment)
 * and, through [compileLevel], the build level. Issue #2 asks for "a different level per variant",
 * and `compileLevel` lives on `BuildType`, so a graph indexed only by platform could not express it.
 */
data class PythonVariant(
    val platformVariantName: String,
    val buildTypeName: String,
    /** The canonical `pypackpack` target triple, from [PlatformTargetMapping]. */
    val target: String,
    /** Raw `BuildType.compileLevel`; resolved (and possibly rejected) per task, not here. */
    val compileLevel: String,
    /** Declared platform min SDK, or `null` when the platform declares none. */
    val minSdk: Int?,
    /** The `projectFlavors` flavor, or `null` when none are declared. */
    val flavorName: String? = null,
) {
    /**
     * Appended to `buildPython`/`packagePython` to name this variant's tasks:
     * `buildPythonAndroidArm64Release`.
     *
     * AGP spells variant tasks `assemble<Flavor><BuildType>` and KMP spells target tasks
     * `compileKotlin<Target>`; both are "verb + capitalized dimensions" with the build type last,
     * and this is the same. The platform segment keeps the DSL's own spelling, which is also the KMP
     * target name (`androidArm64`, `iosSimulatorArm64`) `PlatformTargetMapping.kotlinTargetName`
     * cross-references.
     */
    val taskSuffix: String
        get() = platformVariantName.capitalizeFirst() + flavorName.orEmpty().capitalizeFirst() + buildTypeName.capitalizeFirst()

    /**
     * This variant's output directory name under `build/pythonBundle/`, and the suffix on its zip.
     * Lower-camel and hyphenated rather than [taskSuffix]'s concatenation, so a path stays readable:
     * `build/pythonBundle/androidArm64-release/`, `build/distributions/app-androidArm64-release.zip`.
     */
    val dirName: String
        get() = listOfNotNull(platformVariantName, flavorName, buildTypeName).joinToString("-")

    /**
     * The dependency set this variant's bundle takes its installed packages from: [dirName] without
     * the build type, because the build type changes neither the requirement list
     * (`collectTargetDependencies`) nor the triple. `build/pythonDeps/androidArm64-free/`, shared by
     * `androidArm64-free-debug` and `androidArm64-free-release`.
     */
    val dependencySetName: String
        get() = listOfNotNull(platformVariantName, flavorName).joinToString("-")

    /** Appended to `installPythonDependencies` to name the set's install task: `installPythonDependenciesAndroidArm64Free`. */
    val dependencyTaskSuffix: String
        get() = platformVariantName.capitalizeFirst() + flavorName.orEmpty().capitalizeFirst()
}

/**
 * Expands the `platforms` and `buildTypes` DSL blocks into the variant list `PythonPlugin.apply`
 * registers one `buildPython<Variant>`/`packagePython<Variant>` pair for -- see
 * `PythonPluginVariantGraphTest` for the design record, and `PythonPlugin.apply` for the wiring.
 *
 * Empty when no platform variant is declared, which is deliberately the case for every consumer
 * that exists today (`usage-example` declares no platform variant). The graph is opt-in: the
 * platform block is what creates more than one target, and without it there is exactly one -- the
 * host -- built by the single `buildPython` task exactly as before.
 *
 * Declaring platforms but no build types yields one [DEFAULT_BUILD_TYPE] variant per platform,
 * matching what `resolveActiveBuildType` already defaults to.
 *
 * Throws for a platform variant `pypackpack` has no triple for (via [PlatformTargetMapping]) or a
 * negative min SDK: both are configuration mistakes with no correct task to register. It does *not*
 * throw for an unsupported `compileLevel` -- that rejection is per variant, and belongs to that
 * variant's task action ([org.thisisthepy.python.multiplatform.toolchain.bundle.BuildPythonArtifactTask.compileLevel]).
 */
fun resolveVariants(
    platforms: PlatformsExtension,
    buildTypes: BuildTypesContainer,
    flavors: ProjectFlavorsContainer = ProjectFlavorsContainer(),
): List<PythonVariant> {
    val platformVariants = declaredPlatformVariantsWithMinSdk(platforms)
    if (platformVariants.isEmpty()) return emptyList()

    val declaredBuildTypes = buildTypes.all().toList()
    val buildTypeNames =
        if (declaredBuildTypes.isEmpty()) listOf(DEFAULT_BUILD_TYPE) else declaredBuildTypes.map { it.name }
    val compileLevels = declaredBuildTypes.associate { it.name to it.compileLevel }
    // No flavors is one `null` flavor, so the names stay exactly what they were before flavors.
    val flavorNames: List<String?> = flavors.all().map { it.name }.ifEmpty { listOf(null) }

    return platformVariants.flatMap { (variantName, minSdk) ->
        flavorNames.flatMap { flavorName ->
            buildTypeNames.map { buildTypeName ->
                PythonVariant(
                    platformVariantName = variantName,
                    buildTypeName = buildTypeName,
                    target = PlatformTargetMapping.canonicalTarget(variantName),
                    compileLevel = compileLevels[buildTypeName].orEmpty(),
                    minSdk = minSdk,
                    flavorName = flavorName,
                )
            }
        }
    }
}

/**
 * The flavor staging uses: `-Ppython.flavor=<name>`, else the first declared, else `null` (no
 * flavors). An undeclared name fails loudly, as [resolveActiveBuildType] does for build types.
 */
fun resolveActiveFlavor(
    flavors: ProjectFlavorsContainer,
    requestedName: String?,
): String? {
    val declared = flavors.all()
    if (declared.isEmpty()) return null
    if (requestedName == null) return declared.first().name
    return flavors.getByName(requestedName).name
}

/**
 * Flavors only name and select variants, so without a platform variant they can change nothing.
 * That is refused rather than ignored (AGENTS.md §14), as a reason the host `buildPython` fails with.
 */
fun flavorsWithoutVariantsRejection(
    flavors: ProjectFlavorsContainer,
    variants: List<PythonVariant>,
): String? =
    if (flavors.all().isNotEmpty() && variants.isEmpty()) {
        "python { projectFlavors { ${flavors.all().joinToString { it.name }} } } declares flavors but no " +
            "platform variant (androidArm64(), iosArm64(), macosArm64(), ...), so there is nothing for " +
            "a flavor to apply to."
    } else {
        null
    }

/**
 * Pairs each declared platform variant with the min SDK its platform block declares
 * (`android { androidSdk = 24 }`, `ios { iosSdk = 14 }`); desktop has no such property in the DSL,
 * so its variants carry `null`.
 *
 * `0` is the DSL default for both properties and means *undeclared*, so it maps to `null` rather
 * than being carried into a task as a real API level. A negative value is a mistake and is rejected
 * by name.
 */
private fun declaredPlatformVariantsWithMinSdk(platforms: PlatformsExtension): List<Pair<String, Int?>> =
    buildList {
        platforms.android?.let { android ->
            val minSdk = normalizeMinSdk(android.androidSdk, "androidSdk")
            android.variants.forEach { add(it.name to minSdk) }
        }
        platforms.ios?.let { ios ->
            val minSdk = normalizeMinSdk(ios.iosSdk, "iosSdk")
            ios.variants.forEach { add(it.name to minSdk) }
        }
        platforms.desktop?.variants?.forEach { add(it.name to null) }
    }

private fun normalizeMinSdk(
    declared: Int,
    propertyName: String,
): Int? {
    require(declared >= 0) {
        "python { } declares a negative $propertyName ($declared); " +
            "a min SDK must be zero (undeclared) or positive."
    }
    return declared.takeIf { it > 0 }
}

private fun String.capitalizeFirst(): String = replaceFirstChar { it.uppercaseChar() }

/**
 * Resolves which declared `python { buildTypes { ... } }` entry is active, factored out of
 * [PythonPlugin.apply] so it can be exercised without a Gradle [org.gradle.api.Project] -- see
 * `PythonPluginBuildTypeTest`.
 *
 * No declared build types at all (the common case today -- `usage-example` does not use the
 * `buildTypes { }` block) passes [requestedName] straight through, so `buildType` keeps behaving
 * exactly as it did before this DSL block was wired up. Once at least one build type is declared,
 * [requestedName] must name one of them; an unmatched name throws rather than silently defaulting,
 * since that is a configuration mistake and `bundleWithPackpack`'s `BundleRequest.buildType` value
 * only affects packpack's output path convention (`<package>/build/packpack/resource/<buildType>/...`),
 * not something that would otherwise fail loudly on its own.
 */
fun resolveActiveBuildType(
    buildTypes: BuildTypesContainer,
    requestedName: String,
): String {
    val declared = buildTypes.all()
    if (declared.isEmpty()) return requestedName

    return declared.firstOrNull { it.name == requestedName }?.name
        ?: throw IllegalArgumentException(
            "Unknown Python build type '$requestedName'. Declared build types: " +
                declared.joinToString(", ") { it.name },
        )
}

/**
 * Resolves `python.localLibraryPath` / `python { sourceSets { commonMain { srcDirs(...) } } }` to
 * the single package directory [BuildPythonArtifactTask.packageDir] /
 * [org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallDependenciesTask.packageDir]
 * take, factored out of [PythonPlugin.apply] the same way [resolveActiveBuildType] was -- see
 * `PythonPluginSourceSetTest`.
 *
 * `localLibraryPath` is the explicit override and wins whenever it is declared, matching its
 * existing pre-graph behavior exactly (`usage-example` sets only `localLibraryPath`, no
 * `sourceSets` block, and keeps resolving the same way). `commonMain.srcDirs` -- `DSLBuild.kt`'s
 * `SourceSetConfig.srcDirs`, declared but read by nothing until now -- is the fallback: its first
 * entry, resolved against [projectDir]. A [SourceSetConfig] carries a list because a Kotlin source
 * set can add more than one Gradle `srcDir`, but `BuildPythonArtifactTask`/`InstallDependenciesTask`
 * each take one package directory, so only the first is used -- the same single-value narrowing
 * [selectStagingVariants] already does for desktop's staging variant.
 *
 * `null` when neither is declared, matching `localLibraryPath == null`'s existing meaning: no
 * package configured yet, so `buildTask`/`installTask` skip `pypackpack` rather than failing.
 */
fun resolvePackageDir(
    projectDir: File,
    localLibraryPath: String?,
    sourceSets: List<SourceSetConfig>,
): File? {
    localLibraryPath?.let { return File(projectDir, it) }
    val commonMainSrcDir = sourceSets.firstOrNull { it.name == "commonMain" }?.srcDirs?.firstOrNull()
    return commonMainSrcDir?.let { File(projectDir, it) }
}

/**
 * Resolves `python { sourceSets { commonMain { metaDirs(...) } } }` (`DSLBuild.kt`'s
 * `SourceSetConfig.metaDirs`) to the `List<File>` `pypackpack`'s `BundleRequest.metaDirs` takes,
 * factored out the same way [resolvePackageDir] was -- see `PythonPluginSourceSetTest`.
 *
 * Unlike [resolvePackageDir], which narrows `commonMain.srcDirs` to a single package directory,
 * every declared entry is kept: `ResourceBundler` merges each `metaDirs` directory wholesale
 * (`ResourceBundler`'s KDoc, assumption 9), so there is no single value to pick here. Empty when
 * `commonMain` declares none, or when there is no `commonMain` source set at all -- both preserve
 * the pre-existing behavior of a bundle request with no `metaDirs`.
 */
fun resolveMetaDirs(
    projectDir: File,
    sourceSets: List<SourceSetConfig>,
): List<File> {
    val metaDirs = sourceSets.firstOrNull { it.name == "commonMain" }?.metaDirs.orEmpty()
    return metaDirs.map { File(projectDir, it) }
}

/**
 * Resolves `python { sourceSets { commonMain { libDirs(...) } } }` to the `List<File>`
 * `pypackpack`'s `BundleRequest.libDirs` takes -- the same wiring as [resolveMetaDirs], for the
 * sibling DSL list.
 */
fun resolveLibDirs(
    projectDir: File,
    sourceSets: List<SourceSetConfig>,
): List<File> {
    val libDirs = sourceSets.firstOrNull { it.name == "commonMain" }?.libDirs.orEmpty()
    return libDirs.map { File(projectDir, it) }
}

/**
 * Collects the flat dependency list handed to [InstallDependenciesTask.dependenciesList], factored
 * out of [PythonPlugin.apply] the same way [resolveActiveBuildType] was -- see
 * `PythonPluginDependencyTest`.
 *
 * Folds `python { sourceSets { <name> { dependencies { integration(...) } } } }`
 * (`DSLBuild.kt`'s `DependenciesExtension.integrations`) in alongside `implementation(...)`. Until
 * now only `implementations` was read here, so an `integration()` declaration compiled but had zero
 * effect -- it never reached [InstallDependenciesTask], so `installWithPackpack` never saw it and no
 * `uv add` for it ever ran.
 *
 * This makes an `integration()` dependency install exactly like an `implementation()` one, no more
 * and no less: `pypackpack`'s `uv` backend (`installWithPackpack` -> `DependencyBackend.addDependencies`)
 * takes one flat `List<String>` with no type parameter, so it cannot treat the two differently even if
 * asked to. The `KLIBDEPENS` check the example's comment describes runs after installation instead
 * (`findIntegrationsWithoutKlibDepens`, fed by [collectIntegrationDependencies]); it only warns.
 */
fun collectInstallDependencies(sourceSets: List<SourceSetConfig>): List<String> =
    sourceSets.flatMap { it.dependencies.implementations + it.dependencies.integrations }

/**
 * Only the `integration(...)` entries, handed to [InstallDependenciesTask.integrationsList] so that,
 * after the flat install, each can be checked for a `KLIBDEPENS` file (`findIntegrationsWithoutKlibDepens`).
 */
fun collectIntegrationDependencies(sourceSets: List<SourceSetConfig>): List<String> =
    sourceSets.flatMap { it.dependencies.integrations }

/**
 * Resolves `python { buildTypes { getByName(...) { compileLevel = ... } } }` to the `buildLevel`
 * value `bundleWithPackpack` hands `pypackpack`'s `BundleRequest`, factored out of
 * [PythonPlugin.apply] the same way [resolveActiveBuildType] was -- see `PythonPluginBuildLevelTest`.
 *
 * Called from [org.thisisthepy.python.multiplatform.toolchain.bundle.BuildPythonArtifactTask]'s
 * task action, **not** from configuration. It used to be called here in `afterEvaluate`, which was
 * correct while there was a single `buildPython` task and wrong the moment there were several: a
 * configuration-time throw fails every variant, and Issue #2 asks for the unsupported variant alone
 * to be refused. See that task's `compileLevel` kdoc.
 *
 * `pypackpack`'s `ResourceBundler` (`bundle/resource/ResourceBundler.kt`, its `SUPPORTED_BUILD_LEVELS`)
 * implements `instant`, `bytecode` and `mixed`, so all three pass through (Issues #15, #128). `bytecode`,
 * `mixed` and `native` run `compileall -b` with the interpreter at `<project>/.venv`; the task checks that
 * interpreter first ([org.thisisthepy.python.multiplatform.toolchain.bundle.bytecodeInterpreterRejection],
 * selected by [compilesBytecode]). `mixed` ships the developer's modules as bytecode and the libraries'
 * prebuilt extensions (`libDirs`) as they are. `native` (python-multiplatform#25) also passes: the
 * task then gathers TypedPython's generated C and the target's CPython headers, extension suffix and
 * `libpython` ([org.thisisthepy.python.multiplatform.toolchain.bundle.NativeLevelInputs]) and fails that
 * variant alone when one is missing (AGENTS.md §14). Anything else is refused rather than handed to
 * `ResourceBundler` to refuse in its own words.
 *
 * `BuildType.compileLevel` defaults to `""` for both `DebugBuildType` and `ReleaseBuildType`, which
 * is why blank resolves to `"instant"` -- that keeps `usage-example` (which never sets
 * `compileLevel`) building exactly as it did when this value was hard-coded.
 */
fun resolveBuildLevel(compileLevel: String): String {
    val normalized = compileLevel.ifBlank { "instant" }
    return when (normalized) {
        "instant", "bytecode", "mixed", "native" -> normalized
        else -> throw IllegalArgumentException(
            "Python compileLevel '$normalized' is not a build level; use 'instant', 'bytecode', " +
                "'mixed' or 'native'.",
        )
    }
}

/**
 * Whether [buildLevel] (a [resolveBuildLevel] result) runs `compileall`, so needs a matching `.venv` interpreter.
 * Every level but `instant`: `ResourceBundler` also compiles at `native`, where the modules TypedPython
 * produced no extension for (an empty `__init__.py` included) ship as bytecode.
 */
fun compilesBytecode(buildLevel: String): Boolean = buildLevel in setOf("bytecode", "mixed", "native")

/**
 * Validates every variant declared under `python { }` platform maps to a real `pypackpack`
 * target triple (via [org.thisisthepy.python.multiplatform.toolchain.dsl.PlatformTargetMapping]),
 * factored out of [PythonPlugin.apply] the same way [resolveActiveBuildType] and
 * [collectInstallDependencies] were -- see `PythonPluginPlatformsTest`.
 *
 * Throws on the first unsupported variant (via `PlatformTargetMapping.canonicalTarget`) rather than
 * collecting every problem and continuing: `platforms` was previously read by nothing at all, so
 * there is no existing behavior a partial validation would need to preserve, and failing on the first
 * bad variant is the same policy [resolveActiveBuildType] already uses for its own unsupported-value
 * case.
 *
 * This stays a *configuration-time* failure even now that [resolveVariants] exists, and deliberately
 * so: an unmapped variant has no target triple, so there is no task that could be registered for it
 * and then fail on its own. That is the opposite of an unsupported `compileLevel`, where a perfectly
 * valid task exists and only its level is out of reach -- which is why that one is rejected per task
 * instead. [resolveVariants] propagates this same rejection when it maps its variants.
 */
fun validateDeclaredPlatforms(platforms: PlatformsExtension): List<String> {
    val variantNames = declaredPlatformVariantNames(platforms)
    return variantNames.map { PlatformTargetMapping.canonicalTarget(it) }
}

/**
 * Cross-references declared `python { }` platform variants against a project's actually
 * enabled Kotlin Multiplatform targets ("Check Kotlin-side enabled build target", Issue #2's other
 * `platforms` sub-item), factored out of [PythonPlugin.apply] so it can run without a Gradle
 * [org.gradle.api.Project] -- see `PythonPluginPlatformsTest`.
 *
 * Returns the variant names with no matching entry in [enabledKotlinTargetNames], in declaration
 * order. [PythonPlugin.apply] logs these as warnings rather than failing the build: unlike an
 * unmapped variant (which [validateDeclaredPlatforms] rejects because no `pypackpack` triple exists
 * for it at all), a Kotlin target that is simply not enabled *yet* is not necessarily a mistake --
 * the DSL may be declared ahead of the `kotlin { }` block being filled in.
 */
fun findPlatformsWithoutEnabledKotlinTarget(
    platforms: PlatformsExtension,
    enabledKotlinTargetNames: Set<String>,
): List<String> =
    declaredPlatformVariantNames(platforms).filter { variantName ->
        PlatformTargetMapping.kotlinTargetName(variantName) !in enabledKotlinTargetNames
    }

private fun declaredPlatformVariantNames(platforms: PlatformsExtension): List<String> =
    buildList {
        platforms.android?.variants?.forEach { add(it.name) }
        platforms.ios?.variants?.forEach { add(it.name) }
        platforms.desktop?.variants?.forEach { add(it.name) }
    }

/** `sdk.dir` from [rootDir]'s `local.properties`, where Android Studio records the SDK; null when absent. */
internal fun readAndroidSdkDir(rootDir: File): File? {
    val file = File(rootDir, "local.properties")
    if (!file.isFile) return null
    val properties = java.util.Properties().apply { file.inputStream().use { load(it) } }
    return properties.getProperty("sdk.dir")?.let(::File)
}
