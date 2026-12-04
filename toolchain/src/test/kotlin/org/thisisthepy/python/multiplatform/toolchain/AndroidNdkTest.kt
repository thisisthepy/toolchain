package org.thisisthepy.python.multiplatform.toolchain

import org.gradle.testfixtures.ProjectBuilder
import org.thisisthepy.python.multiplatform.toolchain.bundle.StageAndroidRuntimeLibrariesTask
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallTargetDependenciesTask
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * #181: the jit cross build and the runtime-library staging find the NDK the Android build uses, even when the
 * Gradle daemon or IDE has no ANDROID_NDK_HOME or ANDROID_HOME: the shell's NDK variables first, then the SDK
 * from ANDROID_HOME / ANDROID_SDK_ROOT, then `sdk.dir` in local.properties, taking the newest `ndk/<version>`.
 */
class AndroidNdkTest {
    private val root = createTempDirectory("ndk").toFile()

    private fun ndk(sdk: File, version: String): File =
        File(sdk, "ndk/$version").also { File(it, "toolchains/llvm/prebuilt").mkdirs() }

    @Test
    fun withoutAnyVariableTheSdkFromLocalPropertiesGivesItsNewestNdk() {
        val sdk = File(root, "sdk")
        ndk(sdk, "25.2.9519653")
        val newest = ndk(sdk, "27.1.12297006")
        assertEquals(newest.canonicalFile, resolveAndroidNdk(emptyMap(), sdk)?.canonicalFile)
    }

    @Test
    fun theShellsNdkVariablesWinOverTheSdk() {
        val sdk = File(root, "sdk")
        ndk(sdk, "27.1.12297006")
        val home = ndk(File(root, "other"), "26.0.0")
        assertEquals(home.canonicalFile, resolveAndroidNdk(mapOf("ANDROID_NDK_HOME" to home.path), sdk)?.canonicalFile)
        assertEquals(home.canonicalFile, resolveAndroidNdk(mapOf("ANDROID_NDK_ROOT" to home.path), sdk)?.canonicalFile)
    }

    @Test
    fun theShellsSdkVariableWinsOverLocalProperties() {
        val shellSdk = File(root, "shell-sdk")
        val shellNdk = ndk(shellSdk, "26.3.0")
        val localSdk = File(root, "local-sdk")
        ndk(localSdk, "27.1.12297006")
        assertEquals(shellNdk.canonicalFile, resolveAndroidNdk(mapOf("ANDROID_HOME" to shellSdk.path), localSdk)?.canonicalFile)
    }

    @Test
    fun noNdkAnywhereIsNull() {
        assertNull(resolveAndroidNdk(emptyMap(), null))
        assertNull(resolveAndroidNdk(emptyMap(), File(root, "empty-sdk")))
    }

    /** The packpack NDK the jit cross build uses is the resolved one, not packpack's own environment lookup. */
    @Test
    fun theJitCrossBuildUsesTheResolvedNdk() {
        val found = ndk(File(root, "sdk"), "27.1.12297006")
        assertEquals(found, jitNdk(found).ndkRoot())
    }

    /** Both tasks take the resolved path as an input, so a different NDK re-runs them. */
    @Test
    fun bothTasksCarryTheResolvedNdkAsAnInput() {
        val project = ProjectBuilder.builder().build()
        val install = project.tasks.register("i", InstallTargetDependenciesTask::class.java).get()
        install.ndkPath = "/ndk/27"
        assertEquals("/ndk/27", install.ndkPath)
        val stage = project.tasks.register("s", StageAndroidRuntimeLibrariesTask::class.java).get()
        stage.ndkPath = "/ndk/27"
        assertEquals("/ndk/27", stage.ndkPath)
    }
}
