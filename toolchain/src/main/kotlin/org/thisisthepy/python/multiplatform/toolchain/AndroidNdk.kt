package org.thisisthepy.python.multiplatform.toolchain

import org.thisisthepy.python.multiplatform.packpack.compile.backend.external.CargoEnvironment
import org.thisisthepy.python.multiplatform.packpack.compile.backend.external.MesonCross
import org.thisisthepy.python.multiplatform.packpack.compile.backend.external.NDK
import org.thisisthepy.python.multiplatform.packpack.dependency.backend.CrossSdistBuilder
import org.thisisthepy.python.multiplatform.packpack.dependency.backend.CrossTargetInstaller
import org.thisisthepy.python.multiplatform.packpack.utils.Platforms
import java.io.File

/**
 * The NDK the Android build uses (#181), found even when the Gradle daemon or IDE has no NDK variable:
 * `ANDROID_NDK_HOME` / `ANDROID_NDK_ROOT` first, then the newest `ndk/<version>` of the SDK named by
 * `ANDROID_HOME` / `ANDROID_SDK_ROOT`, then of [sdkDir] (`sdk.dir` in local.properties). The lookup itself
 * is pypackpack's `CargoEnvironment.locateNdk`; this only fills in the variables it reads. `null` when none.
 */
fun resolveAndroidNdk(env: Map<String, String>, sdkDir: File?): File? {
    val effective = env.toMutableMap()
    if (effective["ANDROID_NDK_HOME"] == null) {
        effective["ANDROID_NDK_ROOT"]?.let { effective["ANDROID_NDK_HOME"] = it }
    }
    if (effective["ANDROID_HOME"] == null && effective["ANDROID_SDK_ROOT"] == null && sdkDir != null) {
        effective["ANDROID_HOME"] = sdkDir.path
    }
    return CargoEnvironment.locateNdk(effective)
}

/** pypackpack's [NDK] pinned to [root] (the resolved one), instead of its own environment lookup. */
fun jitNdk(root: File?): NDK = NDK(locateNdk = { root })

/** The jit cross build's installer, whose Meson cross files use the NDK at [ndkRoot]; with none, pypackpack's own lookup. */
fun jitCrossInstaller(ndkRoot: File?): CrossTargetInstaller = if (ndkRoot == null) CrossTargetInstaller() else CrossTargetInstaller(
    CrossSdistBuilder(
        crossFor = { dir, target ->
            MesonCross.forTarget(dir, target, Platforms.detectHostTarget(), ndk = jitNdk(ndkRoot))
                ?: throw IllegalArgumentException("$target is this machine's own target; uv builds its sdists itself.")
        },
    ),
)
