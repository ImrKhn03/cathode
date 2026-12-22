package io.github.imrkhn03.cathode.stick.camera

import android.content.Context
import android.util.Base64
import io.github.imrkhn03.cathode.stick.features.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Google's MediaPipe models, at fixed versions so a file never changes under the TV. [md5] is the checksum
 * Google's storage publishes for each file; it is pinned here so a file swapped at the same address is
 * refused.
 */
internal enum class VisionModel(val fileName: String, val path: String, val bytes: Long, val md5: String) {
    POSE("pose_landmarker_lite.task", "pose_landmarker/pose_landmarker_lite/float16/1", 5_777_746, "BKdd33yBGsehpFIyZt19iA=="),
    HANDS("gesture_recognizer.task", "gesture_recognizer/gesture_recognizer/float16/1", 8_373_440, "Tb9IXEcyB2URAKGJU0PzWg=="),
    FACE("face_landmarker.task", "face_landmarker/face_landmarker/float16/1", 3_758_596, "sOcnSQehZEQE/vZrKN1thQ=="),
    ;

    val url: String get() = "$MODEL_STORE/$path/$fileName"
}

enum class ModelState { MISSING, DOWNLOADING, READY, FAILED }

/** The models on this phone. Each is fetched once, when a feature that needs it is first switched on. */
internal class ModelStore(context: Context, private val net: Net) {
    private val folder = File(context.noBackupFilesDir, "vision")
    private val state = MutableStateFlow(ModelState.MISSING)

    val status: StateFlow<ModelState> = state.asStateFlow()

    fun file(model: VisionModel): File = File(folder, model.fileName)

    /** Throws [IOException] when a model cannot be fetched or is not the file Google published. */
    suspend fun ensure(models: Set<VisionModel>) {
        val missing = models.filterNot { file(it).length() == it.bytes }
        if (missing.isEmpty()) {
            state.value = ModelState.READY
            return
        }
        state.value = ModelState.DOWNLOADING
        try {
            missing.forEach { fetch(it) }
            state.value = ModelState.READY
        } catch (e: IOException) {
            state.value = ModelState.FAILED
            throw e
        }
    }

    private suspend fun fetch(model: VisionModel) {
        val part = File(folder, model.fileName + ".part")
        net.download(model.url, part, model.bytes)
        withContext(Dispatchers.IO) {
            if (part.length() != model.bytes || md5(part) != model.md5) {
                part.delete()
                throw IOException("The ${model.name.lowercase()} model did not match the published file")
            }
            if (!part.renameTo(file(model))) throw IOException("The model could not be saved")
        }
    }

    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}

private const val MODEL_STORE = "https://storage.googleapis.com/mediapipe-models"
