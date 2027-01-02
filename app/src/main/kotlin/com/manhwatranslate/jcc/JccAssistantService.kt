package com.manhwatranslate.jcc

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
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.manhwatranslate.MainActivity
import com.manhwatranslate.ManhwaTranslateApp
import com.manhwatranslate.R
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.live.LiveOcrBlock
import com.manhwatranslate.live.LiveScreenOcr
import com.manhwatranslate.live.LiveScreenText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

data class JccAssistantState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val status: String = "Chưa bật",
    val detectedUnits: Int = 0,
    val augmentChoices: Int = 0,
    val shopMatches: Int = 0,
    val autoRoll: Boolean = false,
    val autoStatus: String = "",
) {
    companion object {
        val Idle = JccAssistantState()
    }
}

/**
 * Foreground MediaProjection service for the Golden Spatula assistant. It reads the Chinese game
 * screen with ML Kit, matches champions/augment choices against the selected meta comp and paints
 * pick badges plus a draggable board/augment panel over the game. It is separate from the live
 * translator service so the translation overlay stays untouched.
 */
class JccAssistantService : Service() {

    private val container get() = (application as ManhwaTranslateApp).container
    private val repository get() = container.jccMetaRepository
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var ocr: LiveScreenOcr
    private lateinit var serviceScope: CoroutineScope
    private lateinit var captureThread: HandlerThread
    private lateinit var captureHandler: Handler

    @Volatile private var isRunning = false
    @Volatile private var isPaused = false
    @Volatile private var released = false
    @Volatile private var currentStatus = "Chưa bật"
    @Volatile private var currentAnalysis: JccInMatchAnalysis = JccInMatchAnalysis.Empty
    @Volatile private var captureWidth = 0
    @Volatile private var captureHeight = 0
    @Volatile private var lastFrameAt = 0L
    @Volatile private var lastBlocks: List<LiveOcrBlock> = emptyList()
    @Volatile private var analyzer: JccScreenAnalyzer? = null
    @Volatile private var analyzerSnapshot: JccMetaSnapshot? = null
    @Volatile private var autoRoll = false
    @Volatile private var autoStatus = ""
    private var autoRollCount = 0
    private var lastAutoActionAt = 0L

    private val processing = AtomicBoolean(false)
    private val generation = AtomicInteger(0)
    private val captureScheduled = AtomicBoolean(false)

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var overlayView: JccAssistantOverlayView? = null
    private var panelView: JccAssistantPanelView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var stateJob: Job? = null
    private var selectionJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        released = false
        windowManager = getSystemService(WindowManager::class.java)
        ocr = LiveScreenOcr()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        captureThread = HandlerThread("JccAssistantCapture").apply { start() }
        captureHandler = Handler(captureThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> stopAssistant("Đã dừng")
            ACTION_PAUSE -> if (isRunning) setPaused(true) else stopSelf()
            ACTION_RESUME -> if (isRunning) setPaused(false) else stopSelf()
            ACTION_TOGGLE_AUTO -> if (isRunning) toggleAutoRoll() else stopSelf()
            else -> if (!isRunning) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleStart(intent: Intent) {
        startForegroundCompat("Đang chuẩn bị trợ lý…")
        if (isRunning) {
            isRunning = false
            isPaused = false
            generation.incrementAndGet()
            stopObservers()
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
            stopAssistant("Không có quyền quay màn hình")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            stopAssistant("Chưa cấp quyền hiển thị trên ứng dụng khác")
            return
        }
        if (!addOverlays()) {
            stopAssistant("Không thêm được lớp phủ trợ lý")
            return
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(resultCode, data)
        if (projection == null) {
            stopAssistant("Không thể bắt đầu quay màn hình")
            return
        }
        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    if (mediaProjection === projection && isRunning) {
                        stopAssistant("Đã dừng quay màn hình")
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
            "JccAssistant",
            width,
            height,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler,
        )
        if (display == null) {
            stopAssistant("Không tạo được màn hình ảo")
            return
        }
        virtualDisplay = display
        isRunning = true
        isPaused = false
        lastBlocks = emptyList()
        currentAnalysis = JccInMatchAnalysis.Empty
        analyzer = null
        analyzerSnapshot = null
        lastFrameAt = 0L
        processing.set(false)
        generation.incrementAndGet()
        currentStatus = "Đang quan sát màn hình game…"
        autoRoll = false
        autoStatus = ""
        autoRollCount = 0
        lastAutoActionAt = 0L
        publish()
        updateNotification("Đang quan sát màn hình game…")
        startObservers()
        repository.refreshIfStale()
        mainHandler.post { updatePanelNow(currentAnalysis) }
    }

    private fun startObservers() {
        stopObservers()
        stateJob = serviceScope.launch {
            repository.state.collect { meta ->
                val snapshot = meta.snapshot
                if (snapshot != null) {
                    analyzerFor(snapshot)
                    reanalyze()
                } else {
                    mainHandler.post { if (isRunning && !released) updatePanelNow(JccInMatchAnalysis.Empty) }
                }
            }
        }
        selectionJob = serviceScope.launch {
            repository.selectedCompId.collect { reanalyze() }
        }
    }

    private fun stopObservers() {
        stateJob?.cancel()
        stateJob = null
        selectionJob?.cancel()
        selectionJob = null
    }

    private fun setPaused(paused: Boolean) {
        if (!isRunning || released) return
        isPaused = paused
        if (paused) {
            if (autoRoll) autoStatus = "Đã tạm dừng tự động"
            autoRoll = false
            currentAnalysis = JccInMatchAnalysis.Empty
            mainHandler.post {
                if (!isRunning || released) return@post
                overlayView?.setAnalysis(JccInMatchAnalysis.Empty, captureWidth, captureHeight)
                updatePanelNow(JccInMatchAnalysis.Empty)
            }
            currentStatus = "Đã tạm dừng"
        } else {
            currentStatus = "Đang quan sát màn hình game…"
            captureHandler.post { imageReader?.let { reader -> onImageAvailable(reader) } }
            reanalyze()
        }
        publish()
        updateNotification(currentStatus)
    }

    private fun stopAssistant(status: String) {
        if (released) return
        released = true
        isRunning = false
        isPaused = false
        autoRoll = false
        autoStatus = ""
        generation.incrementAndGet()
        stopObservers()
        releaseProjection()
        removeOverlays()
        currentStatus = status
        currentAnalysis = JccInMatchAnalysis.Empty
        autoRoll = false
        autoStatus = ""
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
        if (isPaused) return
        if (processing.get()) return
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
        } catch (_: Throwable) {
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
            } catch (_: Throwable) {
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
        if (!isRunning || isPaused || released) return
        val frameGeneration = generation.get()
        val width = bitmap.width
        val height = bitmap.height
        val appVisible = (application as ManhwaTranslateApp).isAppVisible

        if (appVisible) {
            lastBlocks = emptyList()
            currentAnalysis = JccInMatchAnalysis.Empty
            mainHandler.post {
                if (!isRunning || released || frameGeneration != generation.get()) return@post
                overlayView?.setAnalysis(JccInMatchAnalysis.Empty, width, height)
                panelView?.visibility = View.GONE
            }
            setStatus("Đang chờ màn hình game…", 0)
            return
        }

        val snapshot = repository.state.value.snapshot
        if (snapshot == null) {
            setStatus("Đang tải dữ liệu meta…", 0)
            mainHandler.post {
                if (isRunning && !released) {
                    panelView?.visibility = View.VISIBLE
                    updatePanelNow(JccInMatchAnalysis.Empty)
                }
            }
            return
        }

        val raw = try {
            ocr.recognize(bitmap, SourceScript.CHINESE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            setStatus("Lỗi nhận chữ, đang thử lại…")
            return
        }
        if (!isRunning || isPaused || released || frameGeneration != generation.get()) return

        val blocks = raw.mapNotNull { block ->
            val text = LiveScreenText.clean(block.text)
            if (text.isEmpty()) return@mapNotNull null
            val box = block.box.clamped(width, height) ?: return@mapNotNull null
            if (box.width < 4 || box.height < 4) return@mapNotNull null
            LiveOcrBlock(text, box)
        }
        lastBlocks = blocks
        val result = if (blocks.isEmpty()) {
            JccInMatchAnalysis.Empty
        } else {
            analyzerFor(snapshot).analyze(
                blocks = blocks,
                selectedCompId = repository.selectedCompId.value,
                frameWidth = width,
                frameHeight = height,
            )
        }
        currentAnalysis = result
        mainHandler.post {
            if (!isRunning || released || isPaused || frameGeneration != generation.get()) return@post
            if ((application as ManhwaTranslateApp).isAppVisible) return@post
            overlayView?.setAnalysis(result, width, height)
            panelView?.visibility = View.VISIBLE
            updatePanelNow(result)
            setStatus(result.statusText, result.detectedCompUnits.size)
            maybeRunAutomation(result, width, height)
        }
    }

    private fun analyzerFor(snapshot: JccMetaSnapshot): JccScreenAnalyzer {
        val existing = analyzer
        if (existing != null && analyzerSnapshot === snapshot) return existing
        synchronized(this) {
            val current = analyzer
            if (current != null && analyzerSnapshot === snapshot) return current
            val created = JccScreenAnalyzer(snapshot, repository.nameDictionary)
            analyzerSnapshot = snapshot
            analyzer = created
            return created
        }
    }

    private fun reanalyze() {
        if (!isRunning || released) return
        val snapshot = repository.state.value.snapshot
        val compId = repository.selectedCompId.value
        val blocks = lastBlocks
        val result = if (snapshot != null && blocks.isNotEmpty() && !isPaused) {
            analyzerFor(snapshot).analyze(
                blocks = blocks,
                selectedCompId = compId,
                frameWidth = captureWidth,
                frameHeight = captureHeight,
            )
        } else {
            JccInMatchAnalysis.Empty
        }
        currentAnalysis = result
        mainHandler.post {
            if (!isRunning || released) return@post
            if (!isPaused && !(application as ManhwaTranslateApp).isAppVisible) {
                overlayView?.setAnalysis(result, captureWidth, captureHeight)
            }
            updatePanelNow(result)
            publish()
        }
    }

    private fun updatePanelNow(analysis: JccInMatchAnalysis) {
        val meta = repository.state.value
        val comp = meta.snapshot?.comp(repository.selectedCompId.value)
        panelView?.bind(comp, meta.snapshot, analysis, isPaused, autoRoll, autoStatus)
        panelView?.visibility = if ((application as ManhwaTranslateApp).isAppVisible) View.GONE else View.VISIBLE
    }

    private fun toggleAutoRoll() {
        if (!isRunning || released) return
        if (autoRoll) {
            autoRoll = false
            autoStatus = "Đã tắt tự roll/mua"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        if (isPaused) {
            autoStatus = "Đang tạm dừng trợ lý"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        if (!JccAutomationService.isEnabled(this)) {
            autoRoll = false
            autoStatus = "Cần bật quyền Trợ năng cho 金铲铲 để tự roll/mua"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        autoRoll = true
        autoRollCount = 0
        lastAutoActionAt = 0L
        autoStatus = if (JccAutomationService.isConnected()) {
            "Tự động: chờ màn hình shop…"
        } else {
            "Tự động: đang chờ dịch vụ Trợ năng kết nối…"
        }
        publish()
        updatePanelNow(currentAnalysis)
    }

    private fun maybeRunAutomation(result: JccInMatchAnalysis, width: Int, height: Int) {
        if (!autoRoll || !isRunning || isPaused || released) return
        if ((application as ManhwaTranslateApp).isAppVisible) return
        if (!JccAutomationService.isEnabled(this)) {
            autoRoll = false
            autoStatus = "Cần bật quyền Trợ năng cho 金铲铲 để tự roll/mua"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        if (!JccAutomationService.isConnected()) {
            if (autoStatus != "Tự động: đang chờ dịch vụ Trợ năng kết nối…") {
                autoStatus = "Tự động: đang chờ dịch vụ Trợ năng kết nối…"
                publish()
                updatePanelNow(currentAnalysis)
            }
            return
        }
        if (result.isAugmentScreen) return
        val now = SystemClock.elapsedRealtime()

        if (result.shopOffers.isNotEmpty()) {
            if (now - lastAutoActionAt < 650L) return
            val offer = result.shopOffers.first()
            val gold = result.shopGold
            if (gold != null && gold < offer.cost) {
                autoRoll = false
                autoStatus = "Không đủ vàng mua ${offer.display} ($gold/${offer.cost}) — dừng tự roll"
                publish()
                updatePanelNow(currentAnalysis)
                return
            }
            val ok = tapCapture(offer.box.centerX.toFloat(), offer.box.centerY.toFloat())
            lastAutoActionAt = now
            autoRoll = false
            autoStatus = if (ok) {
                "Đã tự mua ${offer.display} — dừng tự roll"
            } else {
                "Không chạm được màn hình — kiểm tra quyền Trợ năng"
            }
            publish()
            updatePanelNow(currentAnalysis)
            return
        }

        if (!result.shopVisible) return
        val gold = result.shopGold
        if (gold == null) {
            autoRoll = false
            autoStatus = "Không đọc được vàng — dừng tự roll"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        if (gold < REFRESH_COST) {
            autoRoll = false
            autoStatus = "Hết vàng ($gold) — dừng tự roll"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        if (now - lastAutoActionAt < 900L) return
        if (autoRollCount >= MAX_AUTO_ROLLS) {
            autoRoll = false
            autoStatus = "Đã roll $autoRollCount lần — dừng tự động"
            publish()
            updatePanelNow(currentAnalysis)
            return
        }
        val x = result.refreshBox?.centerX?.toFloat() ?: (width * 0.90f)
        val y = result.refreshBox?.centerY?.toFloat() ?: (height * 0.78f)
        val ok = tapCapture(x, y)
        lastAutoActionAt = now
        if (ok) {
            autoRollCount += 1
            autoStatus = "Đang tự roll lần $autoRollCount (vàng $gold)…"
        } else {
            autoRoll = false
            autoStatus = "Không chạm được nút làm mới — kiểm tra quyền Trợ năng"
        }
        publish()
        updatePanelNow(currentAnalysis)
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
        captureWidth = width
        captureHeight = height
        lastBlocks = emptyList()
        currentAnalysis = JccInMatchAnalysis.Empty
        overlayView?.setAnalysis(JccInMatchAnalysis.Empty, width, height)
        panelParams?.let { params ->
            params.x = dp(12)
            params.y = dp(90)
            panelView?.let { view -> runCatching { windowManager.updateViewLayout(view, params) } }
        }
        val newReader = createReader(width, height)
        val oldReader = imageReader
        imageReader = newReader
        virtualDisplay?.resize(width, height, resources.displayMetrics.densityDpi)
        virtualDisplay?.setSurface(newReader.surface)
        oldReader?.setOnImageAvailableListener(null, null)
        runCatching { oldReader?.close() }
        mainHandler.post { updatePanelNow(JccInMatchAnalysis.Empty) }
        setStatus("Đang quan sát màn hình game…", 0)
    }

    private fun addOverlays(): Boolean {
        if (overlayView == null) {
            val view = JccAssistantOverlayView(this)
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
        if (panelView == null) {
            val view = JccAssistantPanelView(
                context = this,
                onPrevComp = { repository.cycleComp(-1) },
                onNextComp = { repository.cycleComp(1) },
                onTogglePause = { setPaused(!isPaused) },
                onStop = { stopAssistant("Đã dừng") },
                onDragBy = { dx, dy -> movePanel(dx, dy) },
                onToggleAuto = { toggleAutoRoll() },
            )
            val panelWidth = minOf(dp(300), (screenSize().first - dp(16)).coerceAtLeast(dp(240)))
            val params = WindowManager.LayoutParams(
                panelWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT,
            )
            params.gravity = Gravity.TOP or Gravity.START
            params.x = dp(12)
            params.y = dp(90)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            panelParams = params
            runCatching { windowManager.addView(view, params) }.onSuccess { panelView = view }
        }
        return overlayView != null && panelView != null
    }

    private fun movePanel(dx: Float, dy: Float) {
        val view = panelView ?: return
        val params = panelParams ?: return
        val (screenWidth, screenHeight) = screenSize()
        val viewWidth = view.width.takeIf { it > 0 } ?: dp(300)
        val viewHeight = view.height.takeIf { it > 0 } ?: dp(260)
        params.x = (params.x + dx.roundToInt()).coerceIn(0, maxOf(0, screenWidth - viewWidth))
        params.y = (params.y + dy.roundToInt()).coerceIn(0, maxOf(0, screenHeight - viewHeight))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun removeOverlays() {
        overlayView?.let { view -> runCatching { windowManager.removeViewImmediate(view) } }
        overlayView = null
        panelView?.let { view -> runCatching { windowManager.removeViewImmediate(view) } }
        panelView = null
        panelParams = null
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
            "Trợ lý 金铲铲之战",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Điều khiển trợ lý meta và gợi ý lõi trong trận"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(status: String): Notification {
        val stopIntent = Intent(this, JccAssistantService::class.java).setAction(ACTION_STOP)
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
            .setContentTitle("Trợ lý 金铲铲之战")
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

    private fun setStatus(status: String, detectedUnits: Int = currentAnalysis.detectedCompUnits.size) {
        currentStatus = status
        publish()
    }

    private fun tapCapture(x: Float, y: Float): Boolean {
        val (screenWidth, screenHeight) = screenSize()
        val scaleX = if (captureWidth > 0) screenWidth.toFloat() / captureWidth.toFloat() else 1f
        val scaleY = if (captureHeight > 0) screenHeight.toFloat() / captureHeight.toFloat() else 1f
        return JccAutomationService.tap(x * scaleX, y * scaleY)
    }

    private fun publish() {
        _assistantState.value = JccAssistantState(
            running = isRunning,
            paused = isPaused,
            status = currentStatus,
            detectedUnits = currentAnalysis.detectedCompUnits.size,
            augmentChoices = currentAnalysis.augmentChoices.size,
            shopMatches = currentAnalysis.shopOffers.size,
            autoRoll = autoRoll,
            autoStatus = autoStatus,
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onDestroy() {
        released = true
        isRunning = false
        isPaused = false
        autoRoll = false
        autoStatus = ""
        generation.incrementAndGet()
        stopObservers()
        serviceScope.cancel()
        releaseProjection()
        removeOverlays()
        runCatching { ocr.close() }
        runCatching { captureThread.quitSafely() }
        currentStatus = "Chưa bật"
        publish()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.manhwatranslate.jcc.action.START"
        const val ACTION_STOP = "com.manhwatranslate.jcc.action.STOP"
        const val ACTION_PAUSE = "com.manhwatranslate.jcc.action.PAUSE"
        const val ACTION_RESUME = "com.manhwatranslate.jcc.action.RESUME"
        const val ACTION_TOGGLE_AUTO = "com.manhwatranslate.jcc.action.TOGGLE_AUTO"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        private const val CHANNEL_ID = "jcc_assistant"
        private const val NOTIFICATION_ID = 4202
        private const val REQUEST_STOP = 1
        private const val REQUEST_OPEN = 2
        private const val FRAME_INTERVAL_MS = 420L
        private const val MAX_CAPTURE_SIDE = 1600
        private const val REFRESH_COST = 2
        private const val MAX_AUTO_ROLLS = 50

        private val _assistantState = MutableStateFlow(JccAssistantState.Idle)
        val assistantState: StateFlow<JccAssistantState> = _assistantState.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, JccAssistantService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JccAssistantService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun pause(context: Context) {
            val intent = Intent(context, JccAssistantService::class.java).setAction(ACTION_PAUSE)
            runCatching { context.startService(intent) }
        }

        fun resume(context: Context) {
            val intent = Intent(context, JccAssistantService::class.java).setAction(ACTION_RESUME)
            runCatching { context.startService(intent) }
        }

        fun toggleAuto(context: Context) {
            val intent = Intent(context, JccAssistantService::class.java).setAction(ACTION_TOGGLE_AUTO)
            runCatching { context.startService(intent) }
        }
    }
}
