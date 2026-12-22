package io.github.imrkhn03.cathode.stick.camera

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import io.github.imrkhn03.cathode.vision.BodyPart
import io.github.imrkhn03.cathode.vision.HandSample
import io.github.imrkhn03.cathode.vision.HandShape
import io.github.imrkhn03.cathode.vision.Person
import io.github.imrkhn03.cathode.vision.Point
import io.github.imrkhn03.cathode.vision.Region
import io.github.imrkhn03.cathode.vision.eyesClosed
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.roundToInt

/**
 * The models, run on this phone and nowhere else. People are found in the whole picture; hands and eyes
 * are read from crops around them, because those models only see well close up. Not thread-safe: one
 * frame at a time.
 */
internal class Sight(private val context: Context, private val models: ModelStore) : AutoCloseable {
    private var pose: PoseLandmarker? = null
    private var hands: GestureRecognizer? = null
    private var face: FaceLandmarker? = null
    private var lastPoseAt = Long.MIN_VALUE

    /** Everyone in the picture, nearest first. */
    fun people(picture: Bitmap, timeMs: Long): List<Person> {
        val landmarker = pose ?: createPose().also { pose = it }
        val at = maxOf(timeMs, lastPoseAt + 1).also { lastPoseAt = it }
        val result = landmarker.detectForVideo(BitmapImageBuilder(picture).build(), at)
        val aspect = picture.width.toFloat() / picture.height
        return result.landmarks().map { person(it, aspect) }.sortedByDescending { it.shoulderWidth }
    }

    /** The hand inside [region], or null when the hand model finds none there. */
    fun hand(picture: Bitmap, region: Region): HandSample? {
        val recognizer = hands ?: createHands().also { hands = it }
        val crop = crop(picture, region)
        val result = try {
            recognizer.recognize(BitmapImageBuilder(crop).build())
        } finally {
            if (crop !== picture) crop.recycle()
        }
        val landmarks = result.landmarks().firstOrNull() ?: return null
        val shape = when (result.gestures().firstOrNull()?.firstOrNull()?.categoryName()) {
            "Open_Palm" -> HandShape.OPEN_PALM
            "Closed_Fist" -> HandShape.FIST
            "Pointing_Up" -> HandShape.POINTING
            else -> HandShape.OTHER
        }
        return HandSample(shape, landmarks.map { region.toPicture(Point(it.x(), it.y())) })
    }

    /** Whether the eyes in [region] are shut; null when no face is found there. */
    fun eyesShut(picture: Bitmap, region: Region): Boolean? {
        val landmarker = face ?: createFace().also { face = it }
        val crop = crop(picture, region)
        val result = try {
            landmarker.detect(BitmapImageBuilder(crop).build())
        } finally {
            if (crop !== picture) crop.recycle()
        }
        val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull() ?: return null
        val left = shapes.firstOrNull { it.categoryName() == "eyeBlinkLeft" }?.score() ?: return null
        val right = shapes.firstOrNull { it.categoryName() == "eyeBlinkRight" }?.score() ?: return null
        return eyesClosed(left, right)
    }

    override fun close() {
        pose?.close()
        hands?.close()
        face?.close()
        pose = null
        hands = null
        face = null
    }

    private fun createPose(): PoseLandmarker = withDelegate { delegate ->
        PoseLandmarker.createFromOptions(
            context,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(base(VisionModel.POSE, delegate))
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(MAX_PEOPLE)
                .setMinPoseDetectionConfidence(MIN_CONFIDENCE)
                .setMinPosePresenceConfidence(MIN_CONFIDENCE)
                .setMinTrackingConfidence(MIN_CONFIDENCE)
                .build(),
        )
    }

    private fun createHands(): GestureRecognizer = withDelegate { delegate ->
        GestureRecognizer.createFromOptions(
            context,
            GestureRecognizer.GestureRecognizerOptions.builder()
                .setBaseOptions(base(VisionModel.HANDS, delegate))
                .setRunningMode(RunningMode.IMAGE)
                .setNumHands(1)
                .setMinHandDetectionConfidence(MIN_CONFIDENCE)
                .build(),
        )
    }

    private fun createFace(): FaceLandmarker = withDelegate { delegate ->
        FaceLandmarker.createFromOptions(
            context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(base(VisionModel.FACE, delegate))
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(true)
                .build(),
        )
    }

    /** The GPU is far quicker, but not every phone's GPU runs every model; the CPU always does. */
    private fun <T> withDelegate(create: (Delegate) -> T): T = try {
        create(Delegate.GPU)
    } catch (_: RuntimeException) {
        create(Delegate.CPU)
    }

    private fun base(model: VisionModel, delegate: Delegate): BaseOptions =
        BaseOptions.builder().setModelAssetBuffer(mapped(models.file(model))).setDelegate(delegate).build()

    private fun mapped(file: File): ByteBuffer = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }

    private companion object {
        const val MAX_PEOPLE = 4
        const val MIN_CONFIDENCE = 0.5f
        const val MIN_VISIBILITY = 0.5f

        val PARTS = mapOf(
            0 to BodyPart.NOSE,
            2 to BodyPart.LEFT_EYE,
            5 to BodyPart.RIGHT_EYE,
            7 to BodyPart.LEFT_EAR,
            8 to BodyPart.RIGHT_EAR,
            11 to BodyPart.LEFT_SHOULDER,
            12 to BodyPart.RIGHT_SHOULDER,
            13 to BodyPart.LEFT_ELBOW,
            14 to BodyPart.RIGHT_ELBOW,
            15 to BodyPart.LEFT_WRIST,
            16 to BodyPart.RIGHT_WRIST,
        )

        fun person(landmarks: List<NormalizedLandmark>, aspect: Float): Person = Person(
            PARTS.mapNotNull { (index, part) ->
                val landmark = landmarks.getOrNull(index) ?: return@mapNotNull null
                if (landmark.visibility().orElse(0f) < MIN_VISIBILITY) return@mapNotNull null
                part to Point(landmark.x() * aspect, landmark.y())
            }.toMap(),
        )

        fun crop(picture: Bitmap, region: Region): Bitmap {
            val scale = picture.height.toFloat()
            val left = (region.left * scale).roundToInt().coerceIn(0, picture.width - 1)
            val top = (region.top * scale).roundToInt().coerceIn(0, picture.height - 1)
            val side = (region.size * scale).roundToInt().coerceAtMost(minOf(picture.width - left, picture.height - top)).coerceAtLeast(1)
            return Bitmap.createBitmap(picture, left, top, side, side)
        }
    }
}
