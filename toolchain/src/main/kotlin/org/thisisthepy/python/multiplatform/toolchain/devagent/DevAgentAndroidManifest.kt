package org.thisisthepy.python.multiplatform.toolchain.devagent

import java.io.File

/**
 * toolchain#162 (docs/SPEC.md §1.14; Decision (a), team lead 2026-11-27). Android refuses a socket, even on
 * loopback, to an app without `android.permission.INTERNET`, so the dev agent a debug staging asks for could
 * not listen (`[Errno 1] Operation not permitted`). python-multiplatform's AAR is one artifact for debug and
 * release, so it cannot declare a debug-only permission; this plugin knows which builds carry the agent, and
 * adds this manifest to those AGP variants only (`PythonPlugin`'s `attachDevAgentInternetPermission`).
 */
const val DEV_AGENT_ANDROID_MANIFEST_DIRECTORY = "pythonStaging/androidDevAgent"

/** The manifest merged into a variant that carries the dev agent: the permission and nothing else. */
const val DEV_AGENT_ANDROID_MANIFEST_XML =
    """<?xml version="1.0" encoding="utf-8"?>
<!-- Written by the toolchain plugin (toolchain#162): this build type carries python-multiplatform's dev agent,
     which listens on the device's loopback, and Android refuses a socket to an app without INTERNET. -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
</manifest>
"""

/** Writes [DEV_AGENT_ANDROID_MANIFEST_XML] under [buildDir] (unchanged content is not rewritten) and returns it. */
fun devAgentAndroidManifest(buildDir: File): File {
    val file = File(buildDir, "$DEV_AGENT_ANDROID_MANIFEST_DIRECTORY/AndroidManifest.xml")
    if (!file.isFile || file.readText() != DEV_AGENT_ANDROID_MANIFEST_XML) {
        file.parentFile.mkdirs()
        file.writeText(DEV_AGENT_ANDROID_MANIFEST_XML)
    }
    return file
}

/**
 * [manifest] with `android.permission.INTERNET` declared, unchanged when it already declares it.
 *
 * toolchain#193: a Kotlin Multiplatform Android library merges its main manifest only, so a manifest added to its
 * variant's `sources.manifests` never reaches the merged one (checked on AGP 9.2.0: `processAndroidMainManifest`
 * logged "Merging main manifest" and nothing else, and the application's debug manifest had no INTERNET). The
 * library's merged manifest is rewritten instead ([AddDevAgentInternetPermissionTask]).
 */
fun manifestDeclaringInternet(manifest: String): String {
    if ("\"$DEV_AGENT_ANDROID_PERMISSION\"" in manifest) return manifest
    val end = manifest.lastIndexOf("</manifest>")
    require(end >= 0) { "not an Android manifest: no closing </manifest>" }
    return manifest.substring(0, end) +
        "    <uses-permission android:name=\"$DEV_AGENT_ANDROID_PERMISSION\" />\n\n" +
        manifest.substring(end)
}

/** The permission the dev agent needs to listen (toolchain#162). */
const val DEV_AGENT_ANDROID_PERMISSION = "android.permission.INTERNET"

/** Transforms a library's merged manifest with [manifestDeclaringInternet]; wired through AGP's artifacts API. */
abstract class AddDevAgentInternetPermissionTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    abstract val mergedManifest: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val updatedManifest: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun add() {
        updatedManifest.get().asFile.writeText(manifestDeclaringInternet(mergedManifest.get().asFile.readText()))
    }
}

/** The name of the [AddDevAgentInternetPermissionTask] of a Kotlin Multiplatform Android library. */
const val ADD_DEV_AGENT_INTERNET_PERMISSION_TASK = "addPythonDevAgentInternetPermission"
