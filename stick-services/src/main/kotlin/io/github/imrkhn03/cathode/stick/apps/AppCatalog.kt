package io.github.imrkhn03.cathode.stick.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.stick.core.SystemAppCategory
import io.github.imrkhn03.cathode.stick.core.brandColor
import io.github.imrkhn03.cathode.stick.core.categorize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/** What a launcher tile shows: the app's 16:9 TV banner when it ships one, otherwise its icon. */
class TileArt(val bitmap: Bitmap, val banner: Boolean, val tint: Int)

class AppCatalog(private val context: Context, private val scope: CoroutineScope) {
    private val packages = context.packageManager
    private val state = MutableStateFlow<List<AppEntry>>(emptyList())
    private val art = LruCache<String, TileArt>(ART_CACHE_SIZE)

    val apps: StateFlow<List<AppEntry>> get() = state

    init {
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                art.evictAll()
                refresh()
            }
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    fun refresh() {
        scope.launch(Dispatchers.IO) { state.value = query() }
    }

    fun launchIntent(packageName: String): Intent? =
        packages.getLeanbackLaunchIntentForPackage(packageName) ?: packages.getLaunchIntentForPackage(packageName)

    fun tileArt(packageName: String): TileArt? {
        art.get(packageName)?.let { return it }
        val loaded = try {
            val banner = packages.getApplicationBanner(packageName)
            val bitmap = banner?.toBitmap(BANNER_WIDTH, BANNER_HEIGHT)
                ?: packages.getApplicationIcon(packageName).toBitmap(ICON_SIZE, ICON_SIZE)
            TileArt(bitmap, banner = banner != null, tint = tintOf(bitmap))
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        art.put(packageName, loaded)
        return loaded
    }

    fun iconPngBase64(packageName: String): String? {
        val icon = try {
            packages.getApplicationIcon(packageName).toBitmap(REMOTE_ICON_SIZE, REMOTE_ICON_SIZE)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val png = ByteArrayOutputStream().also { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
    }

    private fun query(): List<AppEntry> {
        val tvBuilds = launchable(Intent.CATEGORY_LEANBACK_LAUNCHER).map { it to true }
        val phoneBuilds = launchable(Intent.CATEGORY_LAUNCHER).map { it to false }
        return (tvBuilds + phoneBuilds)
            .distinctBy { (info, _) -> info.activityInfo.packageName }
            .filter { (info, _) -> info.activityInfo.packageName != context.packageName }
            .map { (info, tvBuild) ->
                val name = info.activityInfo.packageName
                AppEntry(
                    packageName = name,
                    label = info.loadLabel(packages).toString(),
                    category = categorize(name, systemCategory(info.activityInfo.applicationInfo)),
                    tvBuild = tvBuild,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun launchable(category: String): List<ResolveInfo> =
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)

    private fun systemCategory(app: ApplicationInfo): SystemAppCategory = when (app.category) {
        ApplicationInfo.CATEGORY_GAME -> SystemAppCategory.GAME
        ApplicationInfo.CATEGORY_AUDIO -> SystemAppCategory.AUDIO
        ApplicationInfo.CATEGORY_VIDEO -> SystemAppCategory.VIDEO
        else -> SystemAppCategory.OTHER
    }

    private fun tintOf(bitmap: Bitmap): Int {
        val small = bitmap.scale(SAMPLE_SIZE, SAMPLE_SIZE)
        val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
        small.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
        return brandColor(pixels)
    }

    private companion object {
        const val ART_CACHE_SIZE = 96
        const val BANNER_WIDTH = 480
        const val BANNER_HEIGHT = 270
        const val ICON_SIZE = 384
        const val REMOTE_ICON_SIZE = 144
        const val SAMPLE_SIZE = 32
    }
}
