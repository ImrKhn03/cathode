package io.github.imrkhn03.cathode.stick.display

import android.annotation.SuppressLint
import android.os.Process
import java.lang.reflect.InvocationTargetException

/**
 * The window manager calls behind `wm size` and `wm density`. They are not in the public SDK, so they are
 * reached by reflection, which needs WRITE_SECURE_SETTINGS and the hidden-API policy relaxed. Each call
 * returns null on success or a sentence saying what stopped it.
 */
internal object WindowManagerShim {
    private val int = Int::class.javaPrimitiveType

    fun forceSize(displayId: Int, width: Int, height: Int): String? =
        call("setForcedDisplaySize", arrayOf(int, int, int), displayId, width, height)

    fun clearSize(displayId: Int): String? = call("clearForcedDisplaySize", arrayOf(int), displayId)

    fun forceDensity(displayId: Int, density: Int): String? =
        call("setForcedDisplayDensityForUser", arrayOf(int, int, int), displayId, density, userId())

    fun clearDensity(displayId: Int): String? =
        call("clearForcedDisplayDensityForUser", arrayOf(int, int), displayId, userId())

    private fun userId(): Int = Process.myUserHandle().hashCode()

    @SuppressLint("PrivateApi")
    private fun call(name: String, types: Array<Class<*>?>, vararg arguments: Any): String? = try {
        val service = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
        checkNotNull(service).javaClass.getMethod(name, *types).invoke(service, *arguments)
        null
    } catch (e: InvocationTargetException) {
        "The system refused $name: ${e.targetException.message}"
    } catch (e: ReflectiveOperationException) {
        "This Android build hides $name (${e.javaClass.simpleName})"
    }
}
