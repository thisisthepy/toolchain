package org.thisisthepy.python.multiplatform.toolchain

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import com.android.build.api.variant.KotlinMultiplatformAndroidVariant
import org.gradle.api.Project
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.api.plugins.ExtensionAware
import org.gradle.testfixtures.ProjectBuilder
import org.thisisthepy.python.multiplatform.toolchain.bundle.PythonStagingPlatform
import org.thisisthepy.python.multiplatform.toolchain.bundle.androidRuntimeLibrariesRoot
import org.thisisthepy.python.multiplatform.toolchain.devagent.ADD_DEV_AGENT_INTERNET_PERMISSION_TASK
import org.thisisthepy.python.multiplatform.toolchain.devagent.AddDevAgentInternetPermissionTask
import org.thisisthepy.python.multiplatform.toolchain.devagent.manifestDeclaringInternet
import org.thisisthepy.python.multiplatform.toolchain.dsl.PythonExtension
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * toolchain#193 (docs/SPEC.md §1.17; Decision A, team lead 2026-12-13): AGP 9's layout. The module that holds the
 * Python sources applies `com.android.kotlin.multiplatform.library` and the application is another module. The
 * plugin attaches to that library plugin: the staged payload and the runtime libraries are sources of its one
 * variant, its Android resources are turned on (assets belong to them), `<dir>_*` leaves its ignore patterns, and
 * the dev agent's INTERNET permission follows the active Python build type alone. Real AGP, as
 * `PythonPluginDevAgentManifestTest`.
 */
class PythonPluginKotlinMultiplatformAndroidTest {
    private val internet = "android.permission.INTERNET"

    private class Library(val project: Project, val target: KotlinMultiplatformAndroidLibraryTarget, val variant: KotlinMultiplatformAndroidVariant)

    private fun newProject(name: String, parent: Project? = null): ProjectInternal {
        val dir = parent?.let { File(it.projectDir, name).apply { mkdirs() } }
            ?: createTempDirectory("python-plugin-kmp-android").toFile()
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        if (sdk != null) File(dir, "local.properties").writeText("sdk.dir=${sdk.replace("\\", "\\\\")}\n")
        val builder = ProjectBuilder.builder().withProjectDir(dir).withName(name)
        return (if (parent != null) builder.withParent(parent) else builder).build() as ProjectInternal
    }

    /** The shared module after the plugin and AGP have run. */
    private fun library(
        pythonBuildType: String? = null,
        hotReloadDebug: Boolean = true,
        project: ProjectInternal = newProject("shared"),
    ): Library {
        pythonBuildType?.let { project.extensions.extraProperties["python.buildType"] = it }
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        project.pluginManager.apply("org.thisisthepy.python.multiplatform")
        project.pluginManager.apply("com.android.kotlin.multiplatform.library")
        val kotlin = project.extensions.getByName("kotlin") as ExtensionAware
        val target = kotlin.extensions.getByType(KotlinMultiplatformAndroidLibraryTarget::class.java).apply {
            namespace = "org.example.shared"
            compileSdk = 34
        }
        val variants = mutableListOf<KotlinMultiplatformAndroidVariant>()
        project.extensions.getByType(KotlinMultiplatformAndroidComponentsExtension::class.java).apply {
            onVariants(selector().all()) { variants += it }
        }
        project.extensions.getByType(PythonExtension::class.java).apply {
            packaging { hotReload { serverHost = "https://localhost:8080" } }
            buildTypes {
                getByName("debug") { enableHotReload = hotReloadDebug }
                getByName("release") { }
            }
        }
        project.evaluate()
        return Library(project, target, variants.single())
    }

    private fun KotlinMultiplatformAndroidVariant.manifests(): List<File> = sources.manifests.all.get().map { it.asFile }

    private fun File.declaresInternet() = isFile && readText().contains("\"$internet\"")

    @Test
    fun `the staged android root and the runtime libraries root are sources of the library's variant`() {
        val library = library()
        val buildDir = library.project.layout.buildDirectory.get().asFile

        val assets = assertNotNull(library.variant.sources.assets, "the variant has no assets: androidResources is off")
        val assetDirs = assets.all.get().flatten().map { it.asFile.canonicalFile }
        val stagedRoot = PythonStagingPlatform.ANDROID.rootIn(buildDir).canonicalFile
        assertTrue(stagedRoot in assetDirs, "the variant's assets do not contain $stagedRoot: $assetDirs")

        val jniLibs = assertNotNull(library.variant.sources.jniLibs)
        val jniLibDirs = jniLibs.all.get().flatten().map { it.asFile.canonicalFile }
        val runtimeRoot = androidRuntimeLibrariesRoot(buildDir).canonicalFile
        assertTrue(runtimeRoot in jniLibDirs, "the variant's jniLibs do not contain $runtimeRoot: $jniLibDirs")
    }

    @Test
    fun `the library's android resources are on and its ignore patterns have lost the underscore entry`() {
        val library = library()

        assertTrue(library.target.androidResources.enable, "androidResources.enable was left off, so no asset is packaged")
        val patterns = library.target.androidResources.ignoreAssetsPatterns
        assertFalse(ANDROID_UNDERSCORE_DIRECTORY_PATTERN in patterns, "the library still ignores `_` directories: $patterns")
        assertEquals(ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES.split(':'), patterns.toList())
    }

    /**
     * The variant has no build type and its plugin merges no manifest but the main one, so the permission is a
     * transform of the library's merged manifest. What the transform writes is checked below; that the merged
     * manifest of a real build has it (and a release Python build type's has not) is android-e2e's check.
     */
    @Test
    fun `a hot-reload python build type transforms the library's merged manifest`() {
        val library = library()
        assertNull(library.variant.buildType, "the Kotlin Multiplatform library's variant has a build type after all")
        val task = assertNotNull(
            library.project.tasks.findByName(ADD_DEV_AGENT_INTERNET_PERMISSION_TASK) as? AddDevAgentInternetPermissionTask,
            "no $ADD_DEV_AGENT_INTERNET_PERMISSION_TASK task was registered",
        )
        assertTrue(task.mergedManifest.isPresent && task.updatedManifest.isPresent, "the task is not wired to the merged manifest")
        val merged = library.variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST).get().asFile
        assertEquals(task.updatedManifest.get().asFile.canonicalFile, merged.canonicalFile, "the merged manifest is not the task's output")
        assertFalse(library.variant.manifests().any { it.declaresInternet() }, "a manifest this plugin does not merge was added")
    }

    @Test
    fun `the release python build type, or a debug one without hot reload, registers no transform`() {
        listOf(library(pythonBuildType = "release"), library(hotReloadDebug = false)).forEach { library ->
            assertNull(library.project.tasks.findByName(ADD_DEV_AGENT_INTERNET_PERMISSION_TASK))
            assertFalse(library.variant.manifests().any { it.declaresInternet() })
        }
    }

    @Test
    fun `the transform declares INTERNET once and leaves a manifest that has it alone`() {
        val plain = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"\n" +
            "    package=\"org.example.shared\" >\n\n    <uses-sdk android:minSdkVersion=\"26\" />\n\n</manifest>"
        val declared = manifestDeclaringInternet(plain)
        assertEquals(1, Regex(Regex.escape("<uses-permission android:name=\"$internet\" />")).findAll(declared).count(), declared)
        assertTrue(declared.trimEnd().endsWith("</manifest>") && "<uses-sdk android:minSdkVersion=\"26\" />" in declared, declared)
        assertEquals(declared, manifestDeclaringInternet(declared))
    }

    @Test
    fun `the warning for an application names the application, the library and the line to write`() {
        val warning = androidApplicationIgnoreAssetsWarning(":androidApp", ":shared")
        assertTrue("':androidApp'" in warning && "':shared'" in warning, warning)
        assertTrue("ignoreAssetsPattern = \"$ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES\"" in warning, warning)
        assertFalse(ANDROID_UNDERSCORE_DIRECTORY_PATTERN in ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES)
    }

    @Test
    fun `an application's patterns decide whether it is warned about`() {
        // What `warnAboutApplicationsDroppingUnderscoreDirectories` reads from each application module.
        fun patternsOf(configure: ApplicationExtension.() -> Unit): Collection<String> {
            val app = newProject("androidApp")
            app.pluginManager.apply("com.android.application")
            val android = app.extensions.getByType(ApplicationExtension::class.java).apply {
                namespace = "org.example.app"
                compileSdk = 34
                configure()
            }
            return android.androidResources.ignoreAssetsPatterns
        }
        assertNotNull(ignoreAssetsPatternsKeepingUnderscoreDirectories(patternsOf { }), "an application that sets no pattern is not warned about")
        assertNull(
            ignoreAssetsPatternsKeepingUnderscoreDirectories(
                patternsOf { androidResources.ignoreAssetsPattern = ANDROID_IGNORE_ASSETS_PATTERN_KEEPING_UNDERSCORE_DIRECTORIES },
            ),
            "an application that wrote the line is still warned about",
        )
    }
}
