package app.shilex.android.screen

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import app.shilex.android.Diag
import app.shilex.android.assistant.VoiceService
import app.shilex.android.control.ControlRules
import app.shilex.android.control.ControlService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

sealed interface CaptureState {
    data object Inactive : CaptureState
    data object RequestingConsent : CaptureState
    data class Active(val width: Int, val height: Int) : CaptureState
    data class Error(val message: String) : CaptureState
}

/**
 * Manages Android MediaProjection screen capture safely across Android 10–15+:
 * - Requires explicit user approval via Android's MediaProjection consent dialog per session.
 * - Starts/promotes VoiceService with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION *before* calling getMediaProjection.
 * - Registers MediaProjection.Callback before creating VirtualDisplay and stops cleanly on OS stop/lock.
 * - Captures on demand, downscales off the main thread, and never captures blocked banking/password apps.
 */
object ScreenCaptureManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameMutex = Mutex()

    private val _state = MutableStateFlow<CaptureState>(CaptureState.Inactive)
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    @Volatile private var pendingResultCode: Int = Activity.RESULT_CANCELED
    @Volatile private var pendingData: Intent? = null
    @Volatile private var projection: MediaProjection? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var captureWidth = 0
    @Volatile private var captureHeight = 0
    @Volatile private var captureDpi = 320
    @Volatile private var pendingConsentDeferred: CompletableDeferred<Boolean>? = null

    val isActive: Boolean get() = projection != null && _state.value is CaptureState.Active
    val hasMediaProjectionGrant: Boolean get() = projection != null || pendingData != null

    fun createConsentIntent(context: Context): Intent? =
        context.getSystemService(MediaProjectionManager::class.java)?.createScreenCaptureIntent()

    fun markRequesting() {
        if (!isActive) _state.value = CaptureState.RequestingConsent
    }

    /** Suspends until the user finishes Android's screen capture consent dialog, or returns false on timeout/deny. */
    suspend fun ensureSession(context: Context, timeoutMs: Long = CONSENT_TIMEOUT_MS): Boolean {
        if (isActive) return true
        val existing = pendingConsentDeferred
        val deferred = existing ?: CompletableDeferred<Boolean>().also {
            pendingConsentDeferred = it
            markRequesting()
            runCatching { ScreenProjectionConsentActivity.launch(context.applicationContext) }
                .onFailure { err ->
                    Diag.w("screen: failed to start consent activity (${err.javaClass.simpleName})")
                    onConsentCancelled("Unable to open Android's screen capture prompt.")
                }
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: run {
            pendingConsentDeferred = null
            if (!isActive) _state.value = CaptureState.Inactive
            false
        }
    }

    fun onConsentCancelled(reason: String = "Screen capture permission was cancelled.") {
        pendingResultCode = Activity.RESULT_CANCELED
        pendingData = null
        if (!isActive) _state.value = CaptureState.Error(reason)
        pendingConsentDeferred?.complete(false)
        pendingConsentDeferred = null
    }

    fun onConsentResult(context: Context, resultCode: Int, data: Intent?) {
        val app = context.applicationContext
        if (resultCode != Activity.RESULT_OK || data == null) {
            onConsentCancelled("Screen capture was not allowed.")
            return
        }
        pendingResultCode = resultCode
        pendingData = Intent(data)
        // Promote/start the foreground service with MEDIA_PROJECTION type first (required on Android 14+).
        VoiceService.startForMediaProjection(app) { ready ->
            if (!ready) {
                pendingResultCode = Activity.RESULT_CANCELED
                pendingData = null
                _state.value = CaptureState.Error("Foreground service could not start for screen capture.")
                pendingConsentDeferred?.complete(false)
                pendingConsentDeferred = null
            } else {
                activateProjection(app)
            }
        }
    }

    private fun activateProjection(context: Context) {
        val data = pendingData
        val code = pendingResultCode
        pendingData = null
        pendingResultCode = Activity.RESULT_CANCELED
        if (data == null || code != Activity.RESULT_OK) {
            _state.value = CaptureState.Error("Screen capture grant expired.")
            pendingConsentDeferred?.complete(false)
            pendingConsentDeferred = null
            return
        }
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            _state.value = CaptureState.Error("MediaProjectionManager unavailable.")
            pendingConsentDeferred?.complete(false)
            pendingConsentDeferred = null
            return
        }
        releaseProjectionResources()
        val proj = runCatching { manager.getMediaProjection(code, data) }
            .onFailure { Diag.w("screen: getMediaProjection failed (${it.javaClass.simpleName})") }
            .getOrNull()
        if (proj == null) {
            _state.value = CaptureState.Error("Android declined to start screen capture.")
            VoiceService.onMediaProjectionStopped(context)
            pendingConsentDeferred?.complete(false)
            pendingConsentDeferred = null
            return
        }

        val metrics = displaySize(context)
        captureWidth = metrics.first
        captureHeight = metrics.second
        captureDpi = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)

        projection = proj
        proj.registerCallback(projectionCallback, mainHandler)
        if (!createSurfaceAndDisplay(proj, captureWidth, captureHeight, captureDpi)) {
            stop("virtual display failed", context)
            pendingConsentDeferred?.complete(false)
            pendingConsentDeferred = null
            return
        }
        _state.value = CaptureState.Active(captureWidth, captureHeight)
        Diag.i("screen: MediaProjection active (${captureWidth}x$captureHeight)")
        pendingConsentDeferred?.complete(true)
        pendingConsentDeferred = null
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Diag.i("screen: MediaProjection stopped by system or user")
            releaseProjectionResources()
            _state.value = CaptureState.Inactive
            appContext?.let { VoiceService.onMediaProjectionStopped(it) }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            if (width == captureWidth && height == captureHeight) return
            Diag.i("screen: resized to ${width}x$height")
            captureWidth = width
            captureHeight = height
            resizeSurface(width, height)
            if (projection != null) {
                _state.value = CaptureState.Active(width, height)
            }
        }
    }

    @Volatile private var appContext: Context? = null

    @SuppressLint("WrongConstant")
    private fun createSurfaceAndDisplay(proj: MediaProjection, w: Int, h: Int, dpi: Int): Boolean {
        return runCatching {
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            val vd = proj.createVirtualDisplay(
                "RIKA_Screen_Assistant",
                w,
                h,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler,
            )
            imageReader = reader
            virtualDisplay = vd
            true
        }.onFailure {
            Diag.w("screen: createVirtualDisplay failed (${it.javaClass.simpleName})")
        }.getOrDefault(false)
    }

    @SuppressLint("WrongConstant")
    private fun resizeSurface(w: Int, h: Int) {
        val vd = virtualDisplay ?: return
        val oldReader = imageReader
        val newReader = runCatching { ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2) }.getOrNull() ?: return
        runCatching {
            vd.resize(w, h, captureDpi)
            vd.setSurface(newReader.surface)
            imageReader = newReader
            oldReader?.close()
        }.onFailure {
            Diag.w("screen: resize failed (${it.javaClass.simpleName})")
            newReader.close()
        }
    }

    /**
     * Captures the current screen cleanly off the main thread, scaled so its longest side is at most [maxSidePx].
     * Never captures blocked banking, UPI, password, or Settings packages.
     */
    suspend fun captureBitmap(
        context: Context,
        maxSidePx: Int = DEFAULT_MAX_SIDE_PX,
        allowAccessibilityFallback: Boolean = true,
    ): CaptureFrame? {
        appContext = context.applicationContext
        val fgPkg = ControlService.instance?.foregroundPackage().orEmpty()
        if (fgPkg.isNotEmpty() && ControlRules.blocked(fgPkg)) {
            return CaptureFrame.Blocked(fgPkg)
        }
        return frameMutex.withLock {
            val projected = if (projection != null && imageReader != null) {
                grabFromReader(maxSidePx)
            } else {
                null
            }
            if (projected != null) {
                return@withLock CaptureFrame.Captured(projected, source = CaptureSource.MediaProjection, foregroundPackage = fgPkg)
            }
            if (allowAccessibilityFallback) {
                val a11yShot = ControlService.instance?.screenshot()
                if (a11yShot != null) {
                    val scaled = withContext(Dispatchers.Default) {
                        val resized = downscale(a11yShot, maxSidePx)
                        if (resized !== a11yShot) a11yShot.recycle()
                        resized
                    }
                    return@withLock CaptureFrame.Captured(scaled, source = CaptureSource.Accessibility, foregroundPackage = fgPkg)
                }
            }
            null
        }
    }

    private suspend fun grabFromReader(maxSidePx: Int): Bitmap? = withContext(Dispatchers.Default) {
        val reader = imageReader ?: return@withContext null
        // Drain stale buffer if one exists, wait briefly for a fresh frame if needed.
        var image = reader.acquireLatestImage()
        if (image == null) {
            kotlinx.coroutines.delay(FRAME_WAIT_MS)
            image = reader.acquireLatestImage()
        }
        if (image == null) return@withContext null
        image.use { img ->
            val plane = img.planes.firstOrNull() ?: return@withContext null
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * img.width).coerceAtLeast(0)
            val paddedWidth = img.width + rowPadding / pixelStride.coerceAtLeast(1)
            val raw = Bitmap.createBitmap(paddedWidth, img.height, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(buffer)
            val cropped = if (paddedWidth != img.width) {
                Bitmap.createBitmap(raw, 0, 0, img.width, img.height).also { raw.recycle() }
            } else {
                raw
            }
            val scaled = downscale(cropped, maxSidePx)
            if (scaled !== cropped) cropped.recycle()
            scaled
        }
    }

    fun encodeJpeg(bitmap: Bitmap, quality: Int = DEFAULT_JPEG_QUALITY): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 95), out)
        return out.toByteArray()
    }

    fun stop(reason: String = "stopped", context: Context? = null) {
        (context?.applicationContext ?: appContext)?.let { app ->
            appContext = app
            VoiceService.onMediaProjectionStopped(app)
        }
        pendingResultCode = Activity.RESULT_CANCELED
        pendingData = null
        pendingConsentDeferred?.complete(false)
        pendingConsentDeferred = null
        releaseProjectionResources()
        _state.value = CaptureState.Inactive
        Diag.i("screen: capture stopped ($reason)")
    }

    private fun releaseProjectionResources() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        val p = projection
        projection = null
        if (p != null) {
            runCatching { p.unregisterCallback(projectionCallback) }
            runCatching { p.stop() }
        }
    }

    private fun displaySize(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.maximumWindowMetrics.bounds
            // Cap capture surface itself to 1080p-ish dimensions to save RAM & GPU bandwidth.
            capDimensions(bounds.width().coerceAtLeast(720), bounds.height().coerceAtLeast(1280), MAX_SURFACE_SIDE)
        } else {
            val dm = context.resources.displayMetrics
            capDimensions(dm.widthPixels.coerceAtLeast(720), dm.heightPixels.coerceAtLeast(1280), MAX_SURFACE_SIDE)
        }
    }

    private fun capDimensions(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        val longest = maxOf(w, h)
        if (longest <= maxSide) return w to h
        val scale = maxSide.toFloat() / longest.toFloat()
        return (w * scale).toInt().coerceAtLeast(360) to (h * scale).toInt().coerceAtLeast(360)
    }

    private fun downscale(source: Bitmap, maxSidePx: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxSidePx) return source
        val scale = maxSidePx.toFloat() / longest.toFloat()
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    enum class CaptureSource { MediaProjection, Accessibility }

    sealed interface CaptureFrame {
        data class Captured(
            val bitmap: Bitmap,
            val source: CaptureSource,
            val foregroundPackage: String,
        ) : CaptureFrame

        data class Blocked(val packageName: String) : CaptureFrame
    }

    private const val DEFAULT_MAX_SIDE_PX = 1080
    private const val MAX_SURFACE_SIDE = 1280
    private const val DEFAULT_JPEG_QUALITY = 76
    private const val FRAME_WAIT_MS = 180L
    private const val CONSENT_TIMEOUT_MS = 60_000L
}
