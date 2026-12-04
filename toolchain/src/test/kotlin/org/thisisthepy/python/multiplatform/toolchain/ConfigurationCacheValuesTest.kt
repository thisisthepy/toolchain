package org.thisisthepy.python.multiplatform.toolchain

import org.gradle.testfixtures.ProjectBuilder
import org.thisisthepy.python.multiplatform.toolchain.bundle.BuildPythonArtifactTask
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallDependenciesTask
import org.thisisthepy.python.multiplatform.toolchain.dependency.lang.python.InstallTargetDependenciesTask
import org.thisisthepy.python.multiplatform.toolchain.typedpython.TypedpythonCheckTask
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * #180: Gradle's configuration cache stores a task's plain `Map`/`List` field with its own codecs only when the value
 * is a JDK collection. A Kotlin `buildMap`/`buildList` result (`kotlin.collections.builders.MapBuilder`/`ListBuilder`)
 * falls back to Java serialization through `SerializedMap`, which the cache cannot read back ("Could not load the
 * value of field `map` of `SerializedMap` ... Index 60 out of bounds for length 4", Gemstone#42). Every such task
 * field therefore keeps a JDK copy of what it is given.
 */
class ConfigurationCacheValuesTest {
    private val project = ProjectBuilder.builder().build()
    private val kotlinMap: Map<String, String> = buildMap { put("find-links", "/wheels") }
    private val kotlinStrings: List<String> = buildList { add("numpy") }
    private val kotlinFiles: List<File> = buildList { add(File("/x")) }

    private fun assertJdk(value: Any?, field: String) {
        val type = value!!.javaClass
        assertEquals("java.util", type.packageName, "$field holds ${type.name}, which the configuration cache cannot reload")
    }

    @Test
    fun installTargetDependenciesKeepsJdkCollections() {
        val task = project.tasks.register("t1", InstallTargetDependenciesTask::class.java).get()
        task.installArguments = kotlinMap
        task.requirements = kotlinStrings
        task.jitRecipeDirs = kotlinFiles
        assertJdk(task.installArguments, "installArguments")
        assertJdk(task.requirements, "requirements")
        assertJdk(task.jitRecipeDirs, "jitRecipeDirs")
        assertEquals(kotlinMap, task.installArguments)
    }

    @Test
    fun installDependenciesKeepsJdkCollections() {
        val task = project.tasks.register("t2", InstallDependenciesTask::class.java).get()
        task.pipArguments = kotlinMap
        task.dependenciesList = kotlinStrings
        task.integrationsList = kotlinStrings
        assertJdk(task.pipArguments, "pipArguments")
        assertJdk(task.dependenciesList, "dependenciesList")
        assertJdk(task.integrationsList, "integrationsList")
    }

    @Test
    fun buildPythonArtifactAndTypedpythonCheckKeepJdkCollections() {
        val artifact = project.tasks.register("t3", BuildPythonArtifactTask::class.java).get()
        artifact.metaDirs = kotlinFiles
        artifact.libDirs = kotlinFiles
        assertJdk(artifact.metaDirs, "metaDirs")
        assertJdk(artifact.libDirs, "libDirs")
        val check = project.tasks.register("t4", TypedpythonCheckTask::class.java).get()
        check.targetSearchPaths = kotlinFiles
        assertJdk(check.targetSearchPaths, "targetSearchPaths")
    }

    /** The value #180 saw: what the plugin assigns to `installArguments`. */
    @Test
    fun targetInstallArgumentsIsAJdkMap() {
        assertJdk(targetInstallArguments(null, kotlinMap), "targetInstallArguments")
    }
}
