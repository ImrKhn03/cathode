package io.github.imrkhn03.cathode.stick.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.github.imrkhn03.cathode.vision.CameraFacing
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/** One upright picture of the room. [release] hands its memory back and asks for the next one. */
internal class RoomFrame(val picture: Bitmap, val timeMs: Long, private val done: () -> Unit) {
    fun release() {
        picture.recycle()
        done()
    }
}


/**
 * The phone's camera, pointed at the room. Frames come one at a time: the next is only taken once the last
 * is released, and no sooner than [minGapMs] after it, so a slow phone never builds a queue. The picture is
 * turned upright by gravity rather than by the screen, which is off or sideways while the phone is a TV.
 */
internal class RoomCamera(private val context: Context) {
    fun frames(facing: CameraFacing, minGapMs: () -> Long): Flow<RoomFrame> = callbackFlow {
        val provider = withContext(Dispatchers.Main) { ProcessCameraProvider.awaitInstance(context) }
        val selector = choose(provider, facing) ?: throw CameraUnavailableException("This phone has no camera Cathode can use")
        val executor = Executors.newSingleThreadExecutor()
        val wanted = AtomicBoolean(true)
        var lastAt = 0L
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(executor) { image ->
            image.use {
                val now = SystemClock.uptimeMillis()
                if (now - lastAt < minGapMs() || !wanted.compareAndSet(true, false)) return@use
                lastAt = now
                val upright = it.toBitmap().turned(it.imageInfo.rotationDegrees)
                if (trySend(RoomFrame(upright, now) { wanted.set(true) }).isFailure) {
                    upright.recycle()
                    wanted.set(true)
                }
            }
        }
        val gravity = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) analysis.targetRotation = surfaceRotation(degrees)
            }
        }
        val owner = CameraOwner()
        withContext(Dispatchers.Main) {
            gravity.enable()
            provider.bindToLifecycle(owner, selector, analysis)
            owner.start()
        }
        awaitClose {
            ContextCompat.getMainExecutor(context).execute {
                gravity.disable()
                provider.unbind(analysis)
                owner.stop()
            }
            executor.shutdown()
        }
    }

    private fun choose(provider: ProcessCameraProvider, facing: CameraFacing): CameraSelector? {
        val preferred = if (facing == CameraFacing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val other = if (facing == CameraFacing.FRONT) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        return listOf(preferred, other).firstOrNull { provider.hasCamera(it) }
    }

    private class CameraOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun start() {
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        val ANALYSIS_SIZE = Size(1280, 720)
    }
}

class CameraUnavailableException(message: String) : Exception(message)

private fun Bitmap.turned(degrees: Int): Bitmap {
    if (degrees == 0) return this
    val turned = Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(degrees.toFloat()) }, false)
    recycle()
    return turned
}

/** The phone's tilt as the screen rotation that would keep a picture upright. */
private fun surfaceRotation(degrees: Int): Int = when (degrees) {
    in 45 until 135 -> Surface.ROTATION_270
    in 135 until 225 -> Surface.ROTATION_180
    in 225 until 315 -> Surface.ROTATION_90
    else -> Surface.ROTATION_0
}
