package org.thisisthepy.python.multiplatform.toolchain.example

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import python.multiplatform.compose.PythonAppView
import python.multiplatform.ffi.Python3
import python.multiplatform.ffi.pythonx.PythonxAdapter
import python.multiplatform.ffi.upcall.PythonProxySource
import python.multiplatform.ffi.upcall.UpcallBootstrap
import python.multiplatform.generated.FunctionTable
import python.multiplatform.generated.artifacts.ArtifactTable
import python.multiplatform.reflection.UpcallTable
import kotlin.system.exitProcess


fun main(args: Array<String>) {
    // Headless check of the packaged app's Python (toolchain#22); see PythonSmoke.kt.
    if (PYTHON_SMOKE_FLAG in args) exitProcess(runPythonSmoke())

    // The app's Python starts with the app, not on first use. python-multiplatform starts its dev
    // agent from Python3.initialize() (a debug launch with PYTHON_MULTIPLATFORM_DEV_AGENT set, its
    // SPEC L-12), so an app that never initialised Python could not be reached by a notebook
    // (live connection M1, docs/design/live-connection.md).
    Python3.initialize()
    installPythonCompose()

    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Toolchain",
        ) {
            Column {
                App()
                // The root `main.py` declares with pythonx-compose's `@app` (toolchain#150 M1): a notebook cell
                // that writes its state, or declares a new root, changes this part of the window.
                PythonAppView(module = "pythonx.compose.runtime", attribute = "app_root")
            }
        }
    }
}

/**
 * Binds the Compose composables pythonx-compose calls into Python (the walker's [ArtifactTable], KSP's
 * [FunctionTable]), as python-multiplatform's notebook-e2e host does, then imports `main`, which declares the
 * root the window draws.
 */
private fun installPythonCompose() {
    UpcallTable.install(FunctionTable.fragments + ArtifactTable.fragments)
    check(UpcallBootstrap.publishToGlobals()) { "UpcallBootstrap.publishToGlobals() failed" }
    PythonProxySource.install()
    PythonxAdapter.install(setOf("androidx.compose.ui.unit.Dp"))
    Python3.exec("import main")
}
