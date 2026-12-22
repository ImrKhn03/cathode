package io.github.imrkhn03.cathode.stick.system

import android.content.Context
import android.os.UserManager
import io.github.imrkhn03.cathode.stick.core.describeStoredFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PrivacyState(val cameraOff: Boolean, val microphoneOff: Boolean)

data class StoredFile(val path: String, val holds: String, val bytes: Long)

class PrivacyControl(private val context: Context, private val owner: OwnerPolicy) {
    private val users = context.getSystemService(UserManager::class.java)

    fun state(): PrivacyState = PrivacyState(
        cameraOff = owner.manager.getCameraDisabled(null),
        microphoneOff = users.hasUserRestriction(UserManager.DISALLOW_UNMUTE_MICROPHONE),
    )

    /** Android refuses this unless the admin declaration lists the disable-camera policy. */
    fun setCameraOff(off: Boolean): String? = owner.attempt { admin -> setCameraDisabled(admin, off) }

    fun setMicrophoneOff(off: Boolean): String? = owner.attempt { admin ->
        if (off) {
            addUserRestriction(admin, UserManager.DISALLOW_UNMUTE_MICROPHONE)
        } else {
            clearUserRestriction(admin, UserManager.DISALLOW_UNMUTE_MICROPHONE)
        }
    }

    suspend fun stored(): List<StoredFile> = withContext(Dispatchers.IO) {
        val root = context.filesDir
        root.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                StoredFile(path, describeStoredFile(path), file.length())
            }
            .sortedByDescending { it.bytes }
            .take(MAX_FILES)
            .toList()
    }

    suspend fun temporaryBytes(): Long = withContext(Dispatchers.IO) {
        context.cacheDir.walkTopDown().filter(File::isFile).sumOf { it.length() }
    }

    private companion object {
        const val MAX_FILES = 24
    }
}
