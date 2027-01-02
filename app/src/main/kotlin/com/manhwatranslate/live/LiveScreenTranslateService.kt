package com.manhwatranslate.live

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.manhwatranslate.MainActivity
import com.manhwatranslate.ManhwaTranslateApp
import com.manhwatranslate.R
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.data.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Foreground MediaProjection service that reads the current game screen, translates the
 * recognized blocks through the app's translation stack and paints them on a secure overlay.
 * The overlay and the small control strip are marked FLAG_SECURE so the next captured frame
 * only contains the game, never our own translation.
 */
class LiveScreenTranslateService : Service() {

    private val container get() = (application as ManhwaTranslateApp).container
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var ocr: LiveScreenOcr
    private lateinit var translator: LiveScreenTranslator
    private lateinit var serviceScope: CoroutineScope
    private lateinit var captureThread: HandlerThread
    private lateinit var captureHandler: Handler

    @Volatile private var settings = AppSettings()
    @Volatile private var settingsLoaded = false
    @Volatile private var sourceLanguage = SourceLanguage.AUTO
    @Volatile private var isRunning = false
    @Volatile private var isPaused = false
    @Volatile private var released = false
    @Volatile private var currentStatus = "Chưa bật"
    @Volatile private var currentBlockCount = 0
    @Volatile private var captureWidth = 0
    @Volatile private var captureHeight = 0
    @Volatile private var lastFrameAt = 0L
    @Volatile private var networkCheckedAt = 0L
    @Volatile private var networkAvailable = true
    @Volatile private var lastFingerprint: String? = null
    @Volatile private var pendingFingerprint: String? = null
    @Volatile private var lastSeenFingerprint: String? = null
    @Volatile private var lastSeenFingerprintAt = 0L
    @Volatile private var latestBlocks: List<LiveOcrBlock> = emptyList()
    @Volatile private var lastTranslated: List<LiveBlock> = emptyList()
    @Volatile private var appliedVariant: String? = null

    private val processing = AtomicBoolean(false)
    private val translationLock = Any()
    private var translationJob: Job? = null
    private val generation = AtomicInteger(0)
    private val captureScheduled = AtomicBoolean(false)

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var overlayView: LiveOverlayView? = null
    private var controlView: LiveControlView? = null
    private var controlParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        released = false
        windowManager = getSystemService(WindowManager::class.java)
        ocr = LiveScreenOcr()
        translator = LiveScreenTranslator(container)
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        captureThread = HandlerThread("LiveScreenCapture").apply { start() }
        captureHandler = Handler(captureThread.looper)
        createNotificationChannel()
        serviceScope.launch {
            runCatching {
                container.settingsRepository.settings.collect { latest ->
                    settings = latest
                    settingsLoaded = true
                }
            }
            if (!settingsLoaded) settingsLoaded = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> stopTranslation("Đã dừng")
            ACTION_PAUSE -> if (isRunning) setPaused(true) else stopSelf()
            ACTION_RESUME -> if (isRunning) setPaused(false) else stopSelf()
            else -> if (!isRunning) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleStart(intent: Intent) {
        startForegroundCompat("Đang chuẩn bị dịch màn hình…")
        if (isRunning) {
            isRunning = false
            isPaused = false
            generation.incrementAndGet()
            releaseProjection()
            removeOverlays()
        }
        released = false

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopTranslation("Không có quyền quay màn hình")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            stopTranslation("Chưa cấp quyền hiển thị trên ứng dụng khác")
            return
        }

        val languageName = intent.getStringExtra(EXTRA_SOURCE_LANGUAGE) ?: SourceLanguage.AUTO.name
        sourceLanguage = runCatching { SourceLanguage.valueOf(languageName) }.getOrDefault(SourceLanguage.AUTO)

        if (!addOverlays()) {
            stopTranslation("Không thêm được lớp phủ. Hãy kiểm tra quyền hiển thị trên ứng dụng khác.")
            return
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(resultCode, data)
        if (projection == null) {
            stopTranslation("Không thể bắt đầu quay màn hình")
            return
        }
        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    // A replaced projection must not stop the session that replaced it.
                    if (mediaProjection === projection && isRunning) {
                        stopTranslation("Đã dừng quay màn hình")
                    }
                }
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, mainHandler)

        val (width, height) = captureSize()
        captureWidth = width
        captureHeight = height
        val reader = createReader(width, height)
        imageReader = reader
        val display = projection.createVirtualDisplay(
            "LiveScreenTranslate",
            width,
            height,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler,
        )
        if (display == null) {
            stopTranslation("Không tạo được màn hình ảo")
            return
        }
        virtualDisplay = display
        cancelTranslation()
        isRunning = true
        isPaused = false
        lastFingerprint = null
        pendingFingerprint = null
        lastTranslated = emptyList()
        lastFrameAt = 0L
        processing.set(false)
        generation.incrementAndGet()
        controlView?.setPaused(false)
        currentStatus = "Đang dịch màn hình"
        currentBlockCount = 0
        publish()
        updateNotification("Đang dịch màn hình")
    }

    private fun setPaused(paused: Boolean) {
        if (!isRunning || released) return
        isPaused = paused
        cancelTranslation()
        lastFingerprint = null
        pendingFingerprint = null
        lastTranslated = emptyList()
        mainHandler.post {
            if (!isRunning || released) return@post
            controlView?.setPaused(paused)
            if (paused) overlayView?.setBlocks(emptyList(), captureWidth, captureHeight)
            updateNotification(if (paused) "Đã tạm dừng" else "Đang dịch màn hình")
        }
        if (!paused) {
            captureHandler.post { imageReader?.let { reader -> onImageAvailable(reader) } }
        }
        currentStatus = if (paused) "Đã tạm dừng" else "Đang dịch màn hình"
        if (paused) currentBlockCount = 0
        publish()
    }

    private fun stopTranslation(status: String) {
        if (released) return
        released = true
        isRunning = false
        isPaused = false
        generation.incrementAndGet()
        cancelTranslation()
        pendingFingerprint = null
        releaseProjection()
        removeOverlays()
        currentStatus = status
        currentBlockCount = 0
        publish()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseProjection() {
        imageReader?.let { reader ->
            reader.setOnImageAvailableListener(null, null)
            runCatching { reader.close() }
        }
        imageReader = null
        virtualDisplay?.let { display -> runCatching { display.release() } }
        virtualDisplay = null
        mediaProjection?.let { projection ->
            projectionCallback?.let { callback -> runCatching { projection.unregisterCallback(callback) } }
            runCatching { projection.stop() }
        }
        mediaProjection = null
        projectionCallback = null
    }

    private fun createReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, captureHandler)
        }

    private fun onImageAvailable(reader: ImageReader) {
        val now = SystemClock.elapsedRealtime()
        if (!isRunning || released) {
            runCatching { reader.acquireLatestImage()?.close() }
            return
        }
        if (isPaused) {
            // Keep the newest frame queued; resuming triggers another look at it.
            return
        }
        if (processing.get()) {
            // Leave the newest frame queued; handleNextFrame checks it when this frame finishes.
            return
        }
        val wait = FRAME_INTERVAL_MS - (now - lastFrameAt)
        if (wait > 0) {
            if (captureScheduled.compareAndSet(false, true)) {
                captureHandler.postDelayed({
                    captureScheduled.set(false)
                    if (isRunning && !isPaused && !released) {
                        imageReader?.let { active -> onImageAvailable(active) }
                    }
                }, wait)
            }
            return
        }
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        val bitmap = try {
            imageToBitmap(image)
        } catch (error: Throwable) {
            null
        } finally {
            runCatching { image.close() }
        }
        if (bitmap == null) return
        if (!isRunning || isPaused || released || bitmap.width != captureWidth || bitmap.height != captureHeight) {
            bitmap.recycle()
            return
        }
        lastFrameAt = now
        processBitmap(bitmap)
    }

    private fun processBitmap(bitmap: Bitmap) {
        if (!isRunning || isPaused || released) {
            bitmap.recycle()
            return
        }
        if (!processing.compareAndSet(false, true)) {
            bitmap.recycle()
            return
        }
        val job = serviceScope.launch {
            try {
                processFrame(bitmap)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                setStatus("Lỗi xử lý khung hình, đang thử lại…")
            } finally {
                bitmap.recycle()
                processing.set(false)
                handleNextFrame()
            }
        }
        if (job.isCancelled) {
            bitmap.recycle()
            processing.set(false)
        }
    }

    private fun handleNextFrame() {
        if (!isRunning || isPaused || released) return
        captureHandler.post { imageReader?.let { reader -> onImageAvailable(reader) } }
    }

    private suspend fun processFrame(bitmap: Bitmap) {
        if (!isRunning || isPaused || released || !settingsLoaded) return
        val frameGeneration = generation.get()
        val width = bitmap.width
        val height = bitmap.height

        // Our own screen is not a game: skip OCR and clear the overlay while the app is visible.
        if ((application as ManhwaTranslateApp).isAppVisible) {
            cancelTranslation()
            lastFingerprint = null
            pendingFingerprint = null
            lastTranslated = emptyList()
            postOverlay(emptyList(), width, height, frameGeneration)
            setStatus("Đang chờ màn hình game…", blockCount = 0)
            return
        }

        val settingsSnapshot = liveSettingsFor(settings)
        val script = LiveScreenText.scriptFor(sourceLanguage, settingsSnapshot.sourceScript)
        val variant = settingsSnapshot.translationVariant() + "|live|" + sourceLanguage.name + "|" + script.name
        if (variant != appliedVariant) {
            appliedVariant = variant
            cancelTranslation()
            translator.clearCache()
            lastFingerprint = null
            pendingFingerprint = null
            lastTranslated = emptyList()
            postOverlay(emptyList(), width, height, frameGeneration)
        }
        val raw = try {
            ocr.recognize(bitmap, script)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            setStatus("Lỗi nhận chữ, đang thử lại…")
            return
        }
        if (!isRunning || isPaused || released || frameGeneration != generation.get()) return

        val filtered = LiveScreenText.filterBlocks(raw, width, height, settingsSnapshot.target)
        val blocks = LiveScreenText.mergeWrappedBlocks(filtered, width, height)
        if (blocks.isEmpty()) {
            cancelTranslation()
            lastFingerprint = null
            pendingFingerprint = null
            lastTranslated = emptyList()
            postOverlay(emptyList(), width, height, frameGeneration)
            setStatus("Đang dịch màn hình", blockCount = 0)
            return
        }

        latestBlocks = blocks
        val fingerprint = LiveScreenText.fingerprint(blocks)
        if (fingerprint == lastFingerprint) {
            // Same words, possibly nudged by animation/OCR jitter: move the existing plates
            // without clearing them or calling the backend again.
            val remapped = translator.cachedBlocks(blocks)
            if (remapped.size == blocks.size) {
                lastTranslated = remapped
                postOverlay(remapped, width, height, frameGeneration)
                return
            }
        }
        if (fingerprint != pendingFingerprint) {
            // New screen content: replace stale boxes with only the cached translations that
            // still match the new layout, then translate after the screen settles.
            val cached = translator.cachedBlocks(blocks)
            lastFingerprint = null
            pendingFingerprint = fingerprint
            lastTranslated = cached
            postOverlay(cached, width, height, frameGeneration)
            val now = SystemClock.elapsedRealtime()
            val stable = fingerprint == lastSeenFingerprint && now - lastSeenFingerprintAt >= STABLE_SCREEN_MS
            lastSeenFingerprint = fingerprint
            lastSeenFingerprintAt = now
            scheduleTranslation(
                blocks = blocks,
                fingerprint = fingerprint,
                script = script,
                settings = settingsSnapshot,
                width = width,
                height = height,
                frameGeneration = frameGeneration,
                delayMs = if (stable) 0L else STABLE_DELAY_MS,
            )
        } else {
            val cached = translator.cachedBlocks(blocks)
            if (cached.isNotEmpty()) {
                lastTranslated = cached
                postOverlay(cached, width, height, frameGeneration)
            }
            val jobActive = synchronized(translationLock) { translationJob?.isActive == true }
            if (!jobActive) {
                val now = SystemClock.elapsedRealtime()
                val stable = fingerprint == lastSeenFingerprint && now - lastSeenFingerprintAt >= STABLE_SCREEN_MS
                lastSeenFingerprint = fingerprint
                lastSeenFingerprintAt = now
                scheduleTranslation(
                    blocks = blocks,
                    fingerprint = fingerprint,
                    script = script,
                    settings = settingsSnapshot,
                    width = width,
                    height = height,
                    frameGeneration = frameGeneration,
                    delayMs = if (stable) 0L else STABLE_DELAY_MS,
                )
            }
        }
    }

    private fun scheduleTranslation(
        blocks: List<LiveOcrBlock>,
        fingerprint: String,
        script: SourceScript,
        settings: AppSettings,
        width: Int,
        height: Int,
        frameGeneration: Int,
        delayMs: Long,
    ) {
        synchronized(translationLock) {
            translationJob?.cancel()
            translationJob = serviceScope.launch {
                if (delayMs > 0) delay(delayMs)
                if (!isRunning || isPaused || released || frameGeneration != generation.get()) return@launch
                if (fingerprint != pendingFingerprint) return@launch
                var outcome = safeTranslate(blocks, script, settings)
                while (true) {
                    if (!isRunning || isPaused || released || frameGeneration != generation.get()) return@launch
                    if (fingerprint != pendingFingerprint) return@launch
                    val current = latestBlocks.takeIf {
                        it.isNotEmpty() && LiveScreenText.fingerprint(it) == fingerprint
                    } ?: blocks
                    val mapped = translator.cachedBlocks(current).ifEmpty { outcome.blocks }
                    lastTranslated = mapped
                    if (outcome.complete) {
                        lastFingerprint = fingerprint
                        pendingFingerprint = null
                    } else {
                        lastFingerprint = null
                        pendingFingerprint = fingerprint
                    }
                    postOverlay(mapped, width, height, frameGeneration)
                    setStatus(outcome.warning ?: "Đang dịch màn hình", blockCount = mapped.size)
                    if (outcome.complete) return@launch
                    delay(RETRY_COOLDOWN_MS)
                    if (!isRunning || isPaused || released || frameGeneration != generation.get()) return@launch
                    if (fingerprint != pendingFingerprint) return@launch
                    outcome = safeTranslate(current, script, settings)
                }
            }
        }
    }

    private suspend fun safeTranslate(
        blocks: List<LiveOcrBlock>,
        script: SourceScript,
        settings: AppSettings,
    ): LiveTranslationResult = try {
        translator.translate(
            blocks = blocks,
            sourceLanguage = sourceLanguage,
            script = script,
            settings = settings,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        LiveTranslationResult(
            blocks = emptyList(),
            complete = false,
            warning = error.message?.take(140) ?: "Không dịch được màn hình",
        )
    }

    private fun cancelTranslation() {
        synchronized(translationLock) {
            translationJob?.cancel()
            translationJob = null
        }
        lastSeenFingerprint = null
        lastSeenFingerprintAt = 0L
        latestBlocks = emptyList()
    }

    private fun postOverlay(blocks: List<LiveBlock>, width: Int, height: Int, frameGeneration: Int) {
        mainHandler.post {
            if (!isRunning || isPaused || released || frameGeneration != generation.get()) return@post
            // A translation that finishes after the reader returned to our app must not cover it.
            if (blocks.isNotEmpty() && (application as ManhwaTranslateApp).isAppVisible) return@post
            overlayView?.setBlocks(blocks, width, height)
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        buffer.rewind()
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val rowPadding = (rowStride - pixelStride * image.width).coerceAtLeast(0)
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == image.width) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isRunning || released) return
        val (width, height) = captureSize()
        if (width == captureWidth && height == captureHeight) return
        generation.incrementAndGet()
        cancelTranslation()
        captureWidth = width
        captureHeight = height
        lastFingerprint = null
        pendingFingerprint = null
        lastTranslated = emptyList()
        overlayView?.setBlocks(emptyList(), width, height)
        controlParams?.let { params ->
            params.x = dp(16)
            params.y = dp(120)
            controlView?.let { view -> runCatching { windowManager.updateViewLayout(view, params) } }
        }
        val newReader = createReader(width, height)
        val oldReader = imageReader
        imageReader = newReader
        virtualDisplay?.resize(width, height, resources.displayMetrics.densityDpi)
        virtualDisplay?.setSurface(newReader.surface)
        oldReader?.setOnImageAvailableListener(null, null)
        runCatching { oldReader?.close() }
        setStatus("Đang dịch màn hình", blockCount = 0)
    }

    private fun addOverlays(): Boolean {
        if (overlayView == null) {
            val view = LiveOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT,
            )
            params.gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            runCatching { windowManager.addView(view, params) }.onSuccess { overlayView = view }
        }
        if (controlView == null) {
            val view = LiveControlView(
                context = this,
                onTogglePause = { setPaused(!isPaused) },
                onStop = { stopTranslation("Đã dừng") },
                onDragBy = { dx, dy -> moveControl(dx, dy) },
            )
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT,
            )
            params.gravity = Gravity.TOP or Gravity.START
            params.x = dp(16)
            params.y = dp(120)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            controlParams = params
            runCatching { windowManager.addView(view, params) }.onSuccess { controlView = view }
        }
        return overlayView != null
    }

    private fun moveControl(dx: Float, dy: Float) {
        val view = controlView ?: return
        val params = controlParams ?: return
        val (screenWidth, screenHeight) = screenSize()
        val viewWidth = view.width.takeIf { it > 0 } ?: dp(190)
        val viewHeight = view.height.takeIf { it > 0 } ?: dp(46)
        params.x = (params.x + dx.roundToInt()).coerceIn(0, maxOf(0, screenWidth - viewWidth))
        params.y = (params.y + dy.roundToInt()).coerceIn(0, maxOf(0, screenHeight - viewHeight))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun removeOverlays() {
        overlayView?.let { view -> runCatching { windowManager.removeViewImmediate(view) } }
        overlayView = null
        controlView?.let { view -> runCatching { windowManager.removeViewImmediate(view) } }
        controlView = null
        controlParams = null
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun screenSize(): Pair<Int, Int> {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    /** Full-resolution frames are slow to copy and read; cap the long side while keeping aspect. */
    private fun captureSize(): Pair<Int, Int> {
        val (width, height) = screenSize()
        return LiveScreenText.captureSize(width, height, MAX_CAPTURE_SIDE)
    }

    private fun startForegroundCompat(status: String) {
        val notification = buildNotification(status)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Dịch màn hình trực tiếp",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Điều khiển lớp dịch màn hình đang chạy"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(status: String): Notification {
        val stopIntent = Intent(this, LiveScreenTranslateService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live_translate)
            .setContentTitle("Dịch màn hình trực tiếp")
            .setContentText(status)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(R.drawable.ic_live_translate, "Dừng", stopPending)
            .build()
    }

    private fun updateNotification(status: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification(status)) }
    }

    /**
     * ML Kit on-device is the fastest fallback but produces short, literal phrases. When the
     * phone is online, live mode upgrades an explicit on-device pick to the free cloud chain
     * (Google Dịch → MyMemory → ML Kit) so game text reads naturally; offline stays on ML Kit.
     */
    private fun liveSettingsFor(settings: AppSettings): AppSettings {
        val online = isNetworkAvailable()
        return when {
            online && settings.provider == TranslationProviderType.ON_DEVICE ->
                settings.copy(provider = TranslationProviderType.FREE_AUTO)
            !online && settings.provider == TranslationProviderType.FREE_AUTO ->
                settings.copy(provider = TranslationProviderType.ON_DEVICE)
            else -> settings
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - networkCheckedAt < NETWORK_CHECK_INTERVAL_MS) return networkAvailable
        val manager = getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
        networkAvailable = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        networkCheckedAt = now
        return networkAvailable
    }

    private fun setStatus(status: String, blockCount: Int? = null) {
        val nextCount = blockCount ?: currentBlockCount
        if (currentStatus == status && currentBlockCount == nextCount) return
        currentStatus = status
        currentBlockCount = nextCount
        publish()
    }

    private fun publish() {
        _screenState.value = LiveScreenState(
            running = isRunning,
            paused = isPaused,
            status = currentStatus,
            blockCount = currentBlockCount,
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onDestroy() {
        released = true
        isRunning = false
        isPaused = false
        generation.incrementAndGet()
        cancelTranslation()
        pendingFingerprint = null
        serviceScope.cancel()
        releaseProjection()
        removeOverlays()
        runCatching { ocr.close() }
        runCatching { captureThread.quitSafely() }
        currentStatus = "Chưa bật"
        currentBlockCount = 0
        publish()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.manhwatranslate.live.action.START"
        const val ACTION_STOP = "com.manhwatranslate.live.action.STOP"
        const val ACTION_PAUSE = "com.manhwatranslate.live.action.PAUSE"
        const val ACTION_RESUME = "com.manhwatranslate.live.action.RESUME"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val EXTRA_SOURCE_LANGUAGE = "sourceLanguage"

        private const val CHANNEL_ID = "live_screen_translate"
        private const val NOTIFICATION_ID = 4201
        private const val REQUEST_STOP = 1
        private const val REQUEST_OPEN = 2
        private const val FRAME_INTERVAL_MS = 320L
        private const val MAX_CAPTURE_SIDE = 1920
        private const val NETWORK_CHECK_INTERVAL_MS = 15_000L
        private const val STABLE_SCREEN_MS = 300L
        private const val STABLE_DELAY_MS = 380L
        private const val RETRY_COOLDOWN_MS = 5_000L

        private val _screenState = MutableStateFlow(LiveScreenState.Idle)
        val screenState: StateFlow<LiveScreenState> = _screenState.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent, language: SourceLanguage) {
            val intent = Intent(context, LiveScreenTranslateService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_SOURCE_LANGUAGE, language.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LiveScreenTranslateService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun pause(context: Context) {
            val intent = Intent(context, LiveScreenTranslateService::class.java).setAction(ACTION_PAUSE)
            runCatching { context.startService(intent) }
        }

        fun resume(context: Context) {
            val intent = Intent(context, LiveScreenTranslateService::class.java).setAction(ACTION_RESUME)
            runCatching { context.startService(intent) }
        }
    }
}
