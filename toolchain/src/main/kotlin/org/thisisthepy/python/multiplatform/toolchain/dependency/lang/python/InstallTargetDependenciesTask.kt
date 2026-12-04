package org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python

import org.thisisthepy.python.multiplatform.toolchain.deleteWithoutFollowingLinks
import kotlinx.coroutines.runBlocking
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.thisisthepy.python.multiplatform.packpack.dependency.backend.BackendType
import org.thisisthepy.python.multiplatform.packpack.dependency.backend.CrossTargetInstaller
import org.thisisthepy.python.multiplatform.toolchain.jitCrossInstaller
import java.io.File
import org.thisisthepy.python.multiplatform.packpack.dependency.backend.BackendInterface as DependencyBackend

/**
 * Installs one dependency set's requirements for one target triple into [installDir], through
 * `pypackpack`'s `UVBackend.installDependenciesToTarget` (`uv pip install <requirements…> --target
 * <dir> --python-platform <triple>`). docs/SPEC.md §1.10, issue #16.
 *
 * One task per *dependency set* -- a platform variant crossed with a flavor -- not per bundle variant:
 * the build type changes neither the requirement list nor the triple, so `debug` and `release` of
 * `androidArm64` share `installPythonDependenciesAndroidArm64` and `build/pythonDeps/androidArm64/`
 * instead of installing the same wheels twice. The host chain has `installPythonDependenciesHost`.
 *
 * [installDir] is a `libDirs` entry of every bundle task of the set, so `pypackpack`'s
 * `ResourceBundler` merges the installed packages into the payload's `python/`.
 *
 * Everything that decides the output is an `@Input`, so a changed requirement, triple, Python version
 * or pip option re-installs (AGENTS.md §15). Two things are not inputs, deliberately: the contents of a
 * `find-links` directory, and what an index serves for an unpinned requirement -- like any Gradle
 * task that downloads, a new upstream release does not make it out of date. `pip { autoUpdate = true }`
 * (`--upgrade`) is the DSL's way to ask for that, so it makes the task never up to date.
 */
open class InstallTargetDependenciesTask : DefaultTask() {
    /** Requirements in PEP 508 form, from `collectTargetDependencies` (plus compose's `pythonx-compose`). */
    @get:Input
    var requirements: List<String> = emptyList()
        set(value) { field = ArrayList(value) }

    /** The `--python-platform` value: the variant's canonical `pypackpack` triple, or the host's. */
    @get:Input
    var pythonPlatform: String = ""

    /** `uv pip install` options from `targetInstallArguments`: pip repositories, `python-version`, `only-binary`. */
    @get:Input
    var installArguments: Map<String, String> = emptyMap()
        set(value) { field = LinkedHashMap(value) }

    /**
     * A reason this set cannot be installed whatever it holds (a compose rejection, dependencies in a
     * source set no variant reads). Fails this task's action, not configuration (AGENTS.md §14).
     */
    @get:Input
    @get:Optional
    var rejection: String? = null

    /** Why the pip settings cannot be honoured; fails this task only when it has something to install. */
    @get:Input
    @get:Optional
    var pipRejection: String? = null

    /** `build/pythonDeps/<dependency set>/`. Cleared before every install, so a removed requirement leaves. */
    @get:OutputDirectory
    lateinit var installDir: File

    /**
     * `pip { jit { localRecipes } }`'s directories, or `null` without `jit` (#152). With `jit`, a dependency that
     * has no wheel for [pythonPlatform] is built in pypackpack's cross build environment under [crossDir].
     */
    @get:Internal
    var jitRecipeDirs: List<File>? = null
        set(value) { field = value?.let(::ArrayList) }

    /** Whether `jit` is declared: it changes how the set is installed. */
    @get:Input
    val jit: Boolean
        get() = jitRecipeDirs != null

    /** The recipe directories' contents: editing a recipe or a patch re-installs. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val jitRecipeFiles: List<File>
        get() = jitRecipeDirs.orEmpty()

    /** The NDK the jit cross build uses (`resolveAndroidNdk`, #181), an input so a different NDK re-installs. */
    @get:Input
    @get:Optional
    var ndkPath: String? = null

    /** Where the cross build environment and the wheels it built live (`build/pythonCross`). */
    @get:Internal
    lateinit var crossDir: File

    init {
        outputs.upToDateWhen { !(it as InstallTargetDependenciesTask).installArguments.containsKey("upgrade") }
    }

    @TaskAction
    fun install() {
        rejection?.let { throw GradleException(it) }
        if (requirements.isNotEmpty()) pipRejection?.let { throw GradleException(it) }

        val output = installDependenciesForTarget(
            requirements, pythonPlatform, installDir, temporaryDir, installArguments,
            jit = jitRecipeDirs?.let { JitBuild(it, crossDir, ndkPath?.let(::File)) },
        )
        if (requirements.isEmpty()) {
            logger.lifecycle("No Python dependencies for $pythonPlatform; $installDir is left empty.")
        } else {
            logger.lifecycle(
                "Installed ${requirements.size} Python requirement(s) for $pythonPlatform into $installDir " +
                    "via packpack's uv backend: $output",
            )
        }
    }
}

/**
 * The delegation to `pypackpack`, factored out of [InstallTargetDependenciesTask.install] so it runs
 * without a Gradle project -- `InstallTargetDependenciesTaskTest` drives a real install with it.
 *
 * [installDir] is emptied first (and created), so it holds exactly this call's packages: `uv pip
 * install --target` adds to a directory and never removes, and a requirement dropped from the DSL
 * must leave the bundle. An empty [requirements] stops there, without calling `uv`.
 *
 * Otherwise [requirements] go to `installDependenciesToTarget(requirements = …)` (pypackpack#36), which
 * passes them to `uv` as arguments; nothing is written. [requirementsDir] is only the directory `uv`
 * runs in, kept outside [installDir] so nothing `uv` might leave there is bundled.
 *
 * With [jit] (`pip { jit { localRecipes } }`, #152) the requirements go to pypackpack's [CrossTargetInstaller]
 * instead: it pins them for the target, installs the pins with `--only-binary :all:`, and builds each pin that has
 * no wheel for [pythonPlatform] in pypackpack's cross build environment under [JitBuild.crossDir], with its recipe
 * from [JitBuild.recipeDirs] when one exists. A recipe directory that does not exist fails before anything runs.
 *
 * A failure -- including a requirement with no wheel for [pythonPlatform] under `only-binary` --
 * becomes a [GradleException] carrying uv's message, which names the package.
 */
fun installDependenciesForTarget(
    requirements: List<String>,
    pythonPlatform: String,
    installDir: File,
    requirementsDir: File,
    extraArgs: Map<String, String> = emptyMap(),
    jit: JitBuild? = null,
    crossInstaller: CrossTargetInstaller = jitCrossInstaller(jit?.ndkRoot),
): String {
    require(!requirementsDir.canonicalPath.startsWith(installDir.canonicalPath + File.separator) &&
        requirementsDir.canonicalFile != installDir.canonicalFile) {
        "the requirements directory $requirementsDir must not be inside the install directory $installDir"
    }
    if (installDir.exists() && !installDir.deleteWithoutFollowingLinks()) {
        throw GradleException("could not clear $installDir before installing Python dependencies into it")
    }
    installDir.mkdirs()
    if (requirements.isEmpty()) return ""

    requirementsDir.mkdirs()

    if (jit != null) {
        jit.recipeDirs.firstOrNull { !it.isDirectory }?.let {
            throw GradleException("pip { jit { localRecipes } } names $it, which is not a directory.")
        }
        return crossInstaller.install(jit.crossDir, installDir, pythonPlatform, requirements, extraArgs, requirementsDir, jit.recipeDirs)
            .getOrElse { error ->
                throw GradleException(
                    "packpack could not install ${requirements.joinToString(", ")} for $pythonPlatform: ${error.message}",
                    error,
                )
            }
    }

    val backend = DependencyBackend.create(BackendType.UV)
    backend.initialize()
    return runBlocking {
        backend.installDependenciesToTarget(
            targetDir = installDir.absolutePath,
            pythonPlatform = pythonPlatform,
            extraArgs = extraArgs,
            workingDir = requirementsDir,
            requirements = requirements,
        )
    }.getOrElse { error ->
        throw GradleException(
            "packpack could not install ${requirements.joinToString(", ")} for $pythonPlatform: ${error.message}",
            error,
        )
    }
}

/** `pip { jit { localRecipes } }` for one target install (#152): the recipe directories and the cross build's directory. */
data class JitBuild(
    val recipeDirs: List<File>,
    val crossDir: File,
    /** The NDK the cross build compiles with (#181); `null` keeps pypackpack's own lookup. */
    val ndkRoot: File? = null,
)
