package io.github.imrkhn03.cathode.stick.recents

import io.github.imrkhn03.cathode.stick.core.YOUTUBE_PACKAGE
import io.github.imrkhn03.cathode.stick.core.PUTIO_PACKAGE
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.stick.apps.AppCatalog
import io.github.imrkhn03.cathode.stick.core.MAX_RECENT_APPS
import io.github.imrkhn03.cathode.stick.core.RecentShot
import io.github.imrkhn03.cathode.stick.core.recentsAfterLeaving
import io.github.imrkhn03.cathode.stick.display.DisplayController
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [shotFile] is the app's last picture, or null where Android gives none: the tile face stands in. */
data class RecentApp(val packageName: String, val label: String, val shotFile: File?, val atMs: Long)

/** The apps the switcher offers: each one as it looked when it was last left, newest first. */
class RecentApps(
    private val context: Context,
    private val scope: CoroutineScope,
    private val apps: AppCatalog,
    private val displays: DisplayController,
) {
    private val folder = File(context.cacheDir, FOLDER)
    private val state = MutableStateFlow<List<RecentApp>>(emptyList())
    private val writing = Mutex()
    private var shots = emptyList<RecentShot>()

    @Volatile
    private var lastCaptureAt = -DEBOUNCE_MS

    /** Which of Cathode's own app-like screens is in front, by the app it stands for, or null for none. */
    @Volatile
    var ownScreen: String? = null

    val recent: StateFlow<List<RecentApp>> get() = state

    init {
        scope.launch(Dispatchers.IO) {
            writing.withLock {
                val stored = folder.listFiles { file -> file.extension == EXTENSION }.orEmpty()
                    .map { RecentShot(it.nameWithoutExtension, it.lastModified()) }
                    .sortedByDescending { it.atMs }
                for (extra in stored.drop(MAX_RECENT_APPS)) fileOf(extra.packageName).delete()
                shots = stored.take(MAX_RECENT_APPS)
                publish()
            }
        }
    }

    /**
     * Remembers the app in front as it looks now. Two calls in quick succession are one leaving, and the
     * second would catch whatever came up in between, so it is dropped.
     */
    fun capture() {
        val leaving = CathodeAccessibilityService.foregroundApp.value ?: ownScreen ?: return
        if (leaving == context.packageName) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastCaptureAt < DEBOUNCE_MS) return
        lastCaptureAt = now
        val displayId = displays.targetDisplayId()
        scope.launch(Dispatchers.Main) {
            val shot = CathodeAccessibilityService.instance?.screenshot(displayId)
            withContext(Dispatchers.IO) { remember(leaving, shot) }
        }
    }

    fun forget(packageName: String) {
        scope.launch(Dispatchers.IO) {
            writing.withLock {
                fileOf(packageName).delete()
                shots = shots.filter { it.packageName != packageName }
                publish()
            }
        }
    }

    private suspend fun remember(packageName: String, shot: Bitmap?) = writing.withLock {
        val file = fileOf(packageName)
        if (shot != null) write(shot, file)
        val change = recentsAfterLeaving(shots, packageName, System.currentTimeMillis())
        for (evicted in change.evicted) fileOf(evicted).delete()
        shots = change.kept
        publish()
    }

    private fun write(shot: Bitmap, file: File) {
        val width = minOf(SHOT_WIDTH, shot.width)
        val sized = if (width == shot.width) shot else shot.scale(width, shot.height * width / shot.width)
        val draft = File(folder, "${file.name}.part")
        try {
            folder.mkdirs()
            draft.outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, SHOT_QUALITY, it) }
            if (!draft.renameTo(file)) draft.delete()
        } catch (_: IOException) {
            draft.delete()
        }
    }

    private fun publish() {
        val labels = apps.apps.value.associate { it.packageName to it.label }
        state.value = shots.mapNotNull { shot ->
            val label = labels[shot.packageName] ?: installedLabel(shot.packageName) ?: OWN_LABELS[shot.packageName] ?: return@mapNotNull null
            RecentApp(shot.packageName, label, fileOf(shot.packageName).takeIf { it.exists() }, shot.atMs)
        }
    }

    private fun installedLabel(packageName: String): String? = try {
        val packages = context.packageManager
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun fileOf(packageName: String) = File(folder, "$packageName.$EXTENSION")

    private companion object {
        const val FOLDER = "recents"
        const val EXTENSION = "jpg"
        const val SHOT_WIDTH = 960
        const val SHOT_QUALITY = 84
        const val DEBOUNCE_MS = 1_000L
        val OWN_LABELS = mapOf(YOUTUBE_PACKAGE to "YouTube", PUTIO_PACKAGE to "put.io")
    }
}
