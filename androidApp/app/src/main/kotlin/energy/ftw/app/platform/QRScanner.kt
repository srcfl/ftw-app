package energy.ftw.app.platform

import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import energy.ftw.kit.identity.PairingImage
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads a pairing QR, or an assistant's consent QR, through the camera.
 * The first code that looks like an FTW link is handed over once; the
 * camera stops at that moment.
 *
 * The twin of appleApp/FTW/Platform/QRScanner.swift. The iPhone runs an
 * AVFoundation capture session; Android runs CameraX: a preview, and
 * frames whose brightness plane `PairingImage` reads with the same ZXing
 * reader that reads a picture. Nothing leaves the phone. The screen asks
 * for the camera before it shows this.
 */
internal object QRScanner {
    fun looksLikePairing(text: String): Boolean = text.contains("ftw.energy") || text.contains("/p#")

    /** Whether the phone has a camera to scan with at all. */
    fun hasCamera(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
}

/**
 * The camera's preview, filling [modifier], reading frames until one holds
 * an FTW link. [onCode] gets it once, on the main thread; [onPicture] says
 * that frames reach the screen; [onUnavailable] is a camera that would not
 * open. Leaving the screen closes the camera.
 */
@Composable
internal fun QRScannerView(onCode: (String) -> Unit, onPicture: () -> Unit, onUnavailable: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val code by rememberUpdatedState(onCode)
    val picture by rememberUpdatedState(onPicture)
    val unavailable by rememberUpdatedState(onUnavailable)
    val view = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // A TextureView, so the preview clips to the frame's rounded corners.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    AndroidView(factory = { view }, modifier = modifier)

    // The preview says itself when frames reach the screen.
    DisposableEffect(lifecycle) {
        val streaming = Observer<PreviewView.StreamState> { if (it == PreviewView.StreamState.STREAMING) picture() }
        view.previewStreamState.observe(lifecycle, streaming)
        onDispose { view.previewStreamState.removeObserver(streaming) }
    }

    LaunchedEffect(lifecycle) {
        val provider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (_: Exception) {
            unavailable()
            return@LaunchedEffect
        }
        val frames = Executors.newSingleThreadExecutor()
        val reader = FrameReader { text -> context.mainExecutor.execute { code(text) } }
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(FRAME, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
            .build()
            .also { it.setAnalyzer(frames, reader) }
        val bound = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).any { selector ->
            try {
                provider.unbind(preview, analysis)
                provider.bindToLifecycle(lifecycle, selector, preview, analysis)
                true
            } catch (_: Exception) {
                false
            }
        }
        if (!bound) {
            frames.shutdown()
            unavailable()
            return@LaunchedEffect
        }
        try {
            awaitCancellation()
        } finally {
            reader.stop()
            provider.unbind(preview, analysis)
            frames.shutdown()
        }
    }
}

/**
 * One camera frame at a time, on the camera's own thread: its brightness
 * plane copied into one reused buffer and read for codes. The first FTW
 * link goes to [found], once.
 */
private class FrameReader(private val found: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val done = AtomicBoolean(false)
    private var buffer = ByteArray(0)

    fun stop() = done.set(true)

    override fun analyze(image: ImageProxy) {
        image.use { frame ->
            if (done.get()) return
            val plane = frame.planes[0]
            val bytes = plane.buffer
            bytes.rewind()
            val size = bytes.remaining()
            if (buffer.size < size) buffer = ByteArray(size)
            bytes.get(buffer, 0, size)
            val text = PairingImage.codes(buffer, frame.width, frame.height, plane.rowStride).firstOrNull(QRScanner::looksLikePairing) ?: return
            if (done.compareAndSet(false, true)) found(text)
        }
    }
}

/** Large enough for a QR held at arm's length, small enough to read each frame quickly. */
private val FRAME = Size(1280, 720)
