package com.manhwatranslate.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.manhwatranslate.core.web.WebAutoSkill
import com.manhwatranslate.core.web.WebAutoTool
import com.manhwatranslate.core.web.WebAutoTools
import com.manhwatranslate.ui.components.ManhwaModalBottomSheet
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import com.manhwatranslate.web.AdBlocker
import com.manhwatranslate.web.PageImage
import com.manhwatranslate.web.ReaderStyle
import com.manhwatranslate.web.WebImageBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.SwitchDefaults
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import com.manhwatranslate.R

/**
 * A reader for manhwa sites: an always-visible address bar in the top bar, the page underneath,
 * a settings sheet for the ad blocker and the reader layout, and a button that translates every
 * chapter image in place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebReaderScreen(
    viewModel: WebReaderViewModel,
    onBack: () -> Unit,
    onOpenEditor: (String) -> Unit = {},
    startUrl: String? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val darkPage = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val blocker = viewModel.adBlocker
    var webView by remember { mutableStateOf<WebView?>(null) }
    var addressBar by rememberSaveable { mutableStateOf("") }
    var pageLoaded by remember { mutableStateOf(false) }
    var lastPageUrl by remember { mutableStateOf("") }
    var pageLoadTick by remember { mutableIntStateOf(0) }
    // Advances when the document changes, so an apply retry from an old chapter cannot land on
    // an image at the same index in the next one.
    val documentGeneration = remember { mutableIntStateOf(0) }
    // A manual clear stops the automatic pass for this page; the next load or press starts it again.
    var autoPaused by remember { mutableStateOf(false) }
    var lastScanAt by remember { mutableLongStateOf(0L) }
    var settingsOpen by remember { mutableStateOf(false) }
    // The sheet answers the everyday toggles; the long list lives one tap away.
    var showAllSettings by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    var skillsDialogOpen by remember { mutableStateOf(false) }
    val currentPolicy by rememberUpdatedState(state.autoPolicy)
    // The reading page stays in view: the sheet opens at its half height and expands on a drag,
    // instead of covering the whole chapter the moment it is opened.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is WebReaderEvent.Share -> context.startActivity(
                    Intent.createChooser(event.intent, "Xuất chương"),
                )
                is WebReaderEvent.OpenEditor -> onOpenEditor(event.pageId)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.onApplyImage = { index, url ->
            val view = webView
            if (view != null) {
                val generation = documentGeneration.intValue
                val script = "window.__mtApply && window.__mtApply($index, ${JSONObject.quote(url)})"
                fun apply(attempt: Int) {
                    if (webView !== view || documentGeneration.intValue != generation) return
                    view.evaluateJavascript(script) { result ->
                        // The image node can be re-created by a lazy loader just as the result
                        // lands. Retry briefly instead of waiting for the next whole-page scan.
                        if (result == "false" && attempt < 4 &&
                            webView === view && documentGeneration.intValue == generation
                        ) {
                            view.postDelayed({ apply(attempt + 1) }, 250L)
                        }
                    }
                }
                apply(0)
            }
        }
        viewModel.onApplyFailed = { index ->
            webView?.evaluateJavascript("window.__mtFail && window.__mtFail($index)", null)
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let { text ->
            val action = when {
                state.exportReady && !state.exporting -> "Xuất ZIP"
                state.details.isNotEmpty() -> "Chi tiết"
                else -> null
            }
            val result = snackbar.showSnackbar(
                message = text,
                actionLabel = action,
                withDismissAction = action == null,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                if (state.exportReady) exportOpen = true else detailsOpen = true
            }
            viewModel.consumeMessage()
        }
    }

    LaunchedEffect(darkPage, state.readerMode, state.autoPolicy) {
        webView?.let { view ->
            injectReaderScripts(view, view.url.orEmpty(), viewModel, blocker, darkPage)
        }
    }

    LaunchedEffect(state.clearSignal) {
        if (state.clearSignal > 0) {
            webView?.evaluateJavascript("window.__mtReset && window.__mtReset()", null)
        }
    }

    var appliedDesktopMode by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state.desktopMode) {
        val previous = appliedDesktopMode
        appliedDesktopMode = state.desktopMode
        if (previous != null && previous != state.desktopMode) {
            webView?.let { view ->
                view.settings.userAgentString = userAgentFor(state.desktopMode)
                view.reload()
            }
        }
    }

    KeepScreenOn(state.keepAwake)

    fun open(input: String) {
        val url = normalizeUrl(input)
        if (url == null) {
            viewModel.showMessage("Link không hợp lệ")
            return
        }
        addressBar = url
        pageLoaded = false
        focusManager.clearFocus()
        webView?.loadUrl(url)
    }

    /**
     * The strip at the middle of the screen is what the reader wants next. The periodic scan can
     * be a second away, so a scroll asks for that strip immediately and lets the bridge promote
     * it over the pages that were already waiting.
     */
    fun scanVisible(target: WebView? = webView) {
        val view = target ?: return
        if (view !== webView || !pageLoaded || !viewModel.state.value.autoTranslate) return
        // The page's own scroll watcher and the WebView's scroll listener both ask for a scan a
        // few milliseconds apart; the second one finds nothing new and only costs two more
        // round trips into the page on every scroll.
        val now = System.currentTimeMillis()
        if (now - lastScanAt < SCAN_THROTTLE_MS) return
        lastScanAt = now
        view.evaluateJavascript("window.__mtFocusImage ? window.__mtFocusImage() : ''") { raw ->
            val focused = unwrapJavascriptJson(raw)
            if (focused.startsWith("http")) viewModel.focusImage(focused)
            view.evaluateJavascript("window.__mtScan ? window.__mtScan() : '[]'") { found ->
                val images = parseScannedImages(found)
                if (images.isNotEmpty()) {
                    viewModel.translatePageImages(images, view.url.orEmpty(), focus = true)
                }
            }
        }
    }

    fun pasteAndOpen() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val text = clipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
        if (text.isNullOrBlank()) {
            viewModel.showMessage("Bộ nhớ tạm không có link")
        } else {
            open(text)
        }
    }

    fun translatePage() {
        autoPaused = false
        val view = webView
        if (view == null) {
            viewModel.showMessage("Chưa có trang nào để dịch")
            return
        }
        view.evaluateJavascript("typeof window.__mtScan === 'function'") { present ->
            if (present?.trim('"') == "true") {
                // A press asks for the images the automatic pass gave up on as well.
                view.evaluateJavascript("window.__mtScan(true)") { raw ->
                    viewModel.translatePageImages(parseScannedImages(raw), view.url.orEmpty())
                }
            } else {
                injectReaderScripts(view, view.url.orEmpty(), viewModel, blocker, darkPage)
                view.postDelayed({
                    view.evaluateJavascript("window.__mtScan ? window.__mtScan(true) : '[]'") { raw ->
                        viewModel.translatePageImages(parseScannedImages(raw), view.url.orEmpty())
                    }
                }, 300)
            }
        }
    }

    /**
     * Automatic translation. A chapter page loads its strips lazily, so one scan finds a handful
     * of them and the rest arrive as the reader scrolls; the loop keeps asking for new images and
     * queues whatever appeared, which is what turns the page over strip by strip instead of
     * leaving most of the chapter in the original language.
     */
    LaunchedEffect(state.clearSignal) {
        if (state.clearSignal > 0) autoPaused = true
    }
    LaunchedEffect(pageLoadTick) {
        if (pageLoadTick > 0) autoPaused = false
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(pageLoadTick, state.autoTranslate, autoPaused, state.enabledAutoSkills, lifecycleOwner) {
        if (pageLoadTick == 0 || autoPaused || !state.autoTranslate) return@LaunchedEffect
        if (WebAutoSkill.DOM_HARVEST_SYNC !in currentPolicy.enabledSkills) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        // Let the page settle: the first strips and the site's own scripts land just after
        // onPageFinished, and scanning before that finds the wrong images.
        delay(currentPolicy.autoStartPauseMs)
        injectReaderScripts(view, view.url.orEmpty(), viewModel, blocker, darkPage)
        var quietRounds = 0
        // The scan only runs while the reader is actually looking at the page. A WebView in the
        // background keeps its DOM, so the loop used to keep calling into it every couple of
        // seconds for as long as the app stayed alive, burning battery on a page nobody sees.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                if (WebAutoSkill.DOM_HARVEST_SYNC !in currentPolicy.enabledSkills) break
                visibleImage(view)?.let { src -> viewModel.focusImage(src) }
                val found = scanImages(view)
                if (found.isEmpty()) {
                    quietRounds++
                } else {
                    quietRounds = 0
                    viewModel.translatePageImages(found, view.url.orEmpty())
                }
                // A settled page is checked less often, but never stops: the next strip the reader
                // scrolls to still needs translating.
                delay(
                    if (quietRounds > QUIET_SCANS_BEFORE_SLOWING) currentPolicy.slowRescanIntervalMs
                    else currentPolicy.rescanIntervalMs,
                )
            }
        }
    }

    // Once the chapter's images are done, read the page's own links and offer the next chapter
    // for a background pass. Waiting for the batch keeps the scan off every intermediate load.
    LaunchedEffect(state.translating, state.translatedCount, state.prefetchEnabled, pageLoadTick) {
        if (state.translating || state.translatedCount <= 0 || !state.prefetchEnabled) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        delay(700)
        val pageUrl = view.url.orEmpty()
        view.evaluateJavascript("window.__mtLinks ? window.__mtLinks() : '[]'") { raw ->
            if (view.url.orEmpty() == pageUrl) {
                viewModel.onPageLinks(unwrapJavascriptJson(raw), pageUrl)
            }
        }
    }

    if (detailsOpen) {
        AlertDialog(
            onDismissRequest = { detailsOpen = false },
            title = { Text("Chi tiết dịch") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.details.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detailsOpen = false }) { Text("Đóng") }
            },
        )
    }

    if (diagnosticsOpen) {
        val diagnostics = remember(state.translatedCount, state.failedCount, state.phase) {
            viewModel.diagnosticsText()
        }
        AlertDialog(
            onDismissRequest = { diagnosticsOpen = false },
            title = { Text("Chẩn đoán web") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = diagnostics,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("Chẩn đoán web", diagnostics),
                    )
                    diagnosticsOpen = false
                }) { Text("Sao chép") }
            },
            dismissButton = {
                TextButton(onClick = { diagnosticsOpen = false }) { Text("Đóng") }
            },
        )
    }

    if (skillsDialogOpen) {
        WebAutoSkillsCatalogDialog(
            state = state,
            onToggleSkill = { viewModel.toggleAutoSkill(it) },
            onEnableAll = { viewModel.enableAllAutoSkills() },
            onDismiss = { skillsDialogOpen = false },
        )
    }

    if (exportOpen) {
        ChapterExportDialog(
            initial = viewModel.suggestedIdentity(),
            pageCount = state.draftPageCount,
            exporting = state.exporting,
            onDismiss = { exportOpen = false },
            onExport = { options ->
                viewModel.exportChapter(options)
                exportOpen = false
            },
        )
    }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onBack()
    }

    val host = remember(state.url) {
        runCatching { Uri.parse(state.url).host }.getOrNull()?.removePrefix("www.").orEmpty()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column {
                WebReaderTopBar(
                    host = host,
                    subtitle = subtitle(state),
                    translating = state.translating,
                    autoTranslate = state.autoTranslate,
                    onBack = onBack,
                    onRefresh = { webView?.reload() },
                    onOpenPanel = {
                        showAllSettings = false
                        settingsOpen = true
                    },
                )
                AddressBar(
                    value = addressBar,
                    onValueChange = { addressBar = it },
                    onOpen = { open(addressBar) },
                    onPaste = { pasteAndOpen() },
                )
            }
        },
        bottomBar = {
            TranslateDock(
                state = state,
                pageLoaded = pageLoaded,
                onTranslate = { translatePage() },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding)) {
            AnimatedVisibility(
                visible = state.loading,
                enter = fadeIn(Motion.fade(Motion.Fast)),
                exit = fadeOut(Motion.fade(Motion.Panel)),
            ) {
                val loadProgress by animateFloatAsState(
                    targetValue = state.progress / 100f,
                    animationSpec = tween(Motion.Screen, easing = Motion.Standard),
                    label = "loadProgress",
                )
                LinearProgressIndicator(
                    progress = { loadProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                )
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { view ->
                    WebView(view).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.loadsImagesAutomatically = true
                        settings.blockNetworkImage = false
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.offscreenPreRaster = true
                        settings.userAgentString = userAgentFor(viewModel.state.value.desktopMode)
                        overScrollMode = android.view.View.OVER_SCROLL_NEVER
                        // No forced hardware layer: the WebView is already GPU-composited, and an
                        // extra layer on top of the Compose overlays costs memory on every frame
                        // of a long webtoon page without changing how it looks.
                        setBackgroundColor(pageBackground(darkPage))

                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                val url = request.url
                                if (url.host == WebImageBridge.LOCAL_HOST) {
                                    val token = url.lastPathSegment
                                    val body = token?.let { viewModel.bridge.serve(it) }
                                    return if (body == null) {
                                        emptyResponse()
                                    } else {
                                        WebResourceResponse("image/jpeg", null, ByteArrayInputStream(body))
                                    }
                                }
                                val current = viewModel.state.value
                                if (current.adBlockEnabled && blocker.shouldBlock(url.toString())) {
                                    return blockedResponse()
                                }
                                return null
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                documentGeneration.intValue++
                                pageLoaded = false
                                lastPageUrl = url.orEmpty()
                                addressBar = url.orEmpty()
                                viewModel.onUrlChanged(url.orEmpty())
                                viewModel.onLoadStarted()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                val loadedUrl = url.orEmpty()
                                pageLoaded = true
                                lastPageUrl = loadedUrl
                                viewModel.onUrlChanged(loadedUrl)
                                viewModel.onLoadFinished()
                                viewModel.onPageUrl(loadedUrl)
                                viewModel.onPageTitle(view.title.orEmpty())
                                injectReaderScripts(view, loadedUrl, viewModel, blocker, darkPage)
                                val saved = viewModel.savedScroll(loadedUrl)
                                if (saved > 0) {
                                    view.postDelayed({
                                        if (view.url == loadedUrl) view.scrollTo(0, saved)
                                    }, 450L)
                                }
                                pageLoadTick += 1
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                val nextUrl = url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: return
                                if (!isReload && pageLoaded && nextUrl != lastPageUrl) {
                                    documentGeneration.intValue++
                                    lastPageUrl = nextUrl
                                    addressBar = nextUrl
                                    viewModel.onUrlChanged(nextUrl)
                                    viewModel.onLoadStarted()
                                    viewModel.onLoadFinished()
                                    viewModel.onPageUrl(nextUrl)
                                    view.evaluateJavascript(
                                        "window.__mtReset && window.__mtReset(); window.__mtReader = false;",
                                        null,
                                    )
                                    injectReaderScripts(view, nextUrl, viewModel, blocker, darkPage)
                                    pageLoadTick += 1
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean = !request.url.toString().startsWith("http")
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                viewModel.onProgress(newProgress)
                            }
                        }

                        webView = this
                        val host = this
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun focus(src: String?) {
                                    host.post {
                                        if (webView !== host) return@post
                                        viewModel.focusImage(src)
                                        scanVisible(host)
                                    }
                                }
                            },
                            "MTFocus",
                        )
                        var scrollScanToken = 0
                        setOnScrollChangeListener { _, _, scrollY, _, _ ->
                            viewModel.onScroll(scrollY)
                            scrollScanToken++
                            val token = scrollScanToken
                            postDelayed({
                                if (token == scrollScanToken) scanVisible(this)
                            }, 140L)
                        }
                        val initial = startUrl?.takeIf { it.isNotBlank() }
                            ?: viewModel.lastSessionUrl()
                        if (!initial.isNullOrBlank()) {
                            addressBar = initial
                            post { loadUrl(initial) }
                        }
                    }
                },
                update = { view ->
                    webView = view
                    view.setBackgroundColor(pageBackground(darkPage))
                },
            )
            AnimatedVisibility(
                visible = !pageLoaded && !state.loading,
                enter = fadeIn(Motion.fade(Motion.Panel)) +
                    slideInVertically(tween(Motion.Panel, easing = Motion.Emphasized)) { it / 12 },
                exit = fadeOut(Motion.fade(Motion.Fast)) +
                    slideOutVertically(tween(Motion.Fast, easing = Motion.Decelerate)) { it / 12 },
            ) {
                EmptyReader(
                    onPaste = { pasteAndOpen() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.prefetch?.takeIf { it.running && it.total > 0 }?.let { prefetch ->
                    val ratio = (prefetch.done.toFloat() / prefetch.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    ReaderGlassCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ReaderGradientTile(icon = Icons.Outlined.Download, size = 38.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Đang dịch trước",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = prefetch.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "${prefetch.done}/${prefetch.total}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        ReaderGradientProgress(progress = ratio)
                    }
                }
                state.nextChapter?.let { suggestion ->
                    ReaderGlassCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ReaderGradientTile(icon = Icons.Outlined.AutoFixHigh, size = 38.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Dịch trước chương tiếp theo?",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = suggestion.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderGhostPill(text = "Để sau", onClick = { viewModel.dismissNextChapter() })
                            ReaderGradientPill(
                                text = "Dịch trước",
                                onClick = { viewModel.acceptNextChapter() },
                                busy = state.nextChapterBusy,
                            )
                        }
                    }
                }
            }
        }
    }

    if (settingsOpen) {
        ManhwaModalBottomSheet(
            onDismissRequest = { settingsOpen = false },
            sheetState = sheetState,
        ) {
            AnimatedContent(
                targetState = showAllSettings,
                transitionSpec = { Motion.horizontalTabSlide(forward = targetState) },
                label = "readerSheetSlide",
                modifier = Modifier.navigationBarsPadding(),
            ) { all ->
                if (all) {
                    WebSettingsSheet(
                        state = state,
                        onClose = { settingsOpen = false },
                        onBack = { showAllSettings = false },
                        onToggleAds = { viewModel.toggleAdBlock() },
                        onToggleSource = { viewModel.toggleBlockerSource(it) },
                        onToggleAuto = { viewModel.setAutoTranslate(it) },
                        onToggleSkill = { viewModel.toggleAutoSkill(it) },
                        onEnableAllSkills = { viewModel.enableAllAutoSkills() },
                        onInspectAllTools = { skillsDialogOpen = true },
                        onToggleReader = { viewModel.setReaderMode(it) },
                        onToggleDesktop = { viewModel.setDesktopMode(it) },
                        onToggleKeepAwake = { viewModel.setKeepAwake(it) },
                        onTogglePrefetch = { viewModel.setPrefetchEnabled(it) },
                        onClearTranslations = { viewModel.clearTranslated() },
                        onClearCookies = { viewModel.clearCookies() },
                        onOpenExternal = {
                            val target = webView?.url ?: addressBar
                            if (target.isNotBlank()) {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                            }
                            settingsOpen = false
                        },
                    )
                } else {
                    ReaderQuickPanel(
                        state = state,
                        onClose = { settingsOpen = false },
                        onToggleAds = { viewModel.toggleAdBlock() },
                        onToggleAuto = { viewModel.setAutoTranslate(it) },
                        onToggleReader = { viewModel.setReaderMode(it) },
                        onToggleDesktop = { viewModel.setDesktopMode(it) },
                        onToggleKeepAwake = { viewModel.setKeepAwake(it) },
                        onTogglePrefetch = { viewModel.setPrefetchEnabled(it) },
                        onInspectAllTools = { skillsDialogOpen = true },
                        onAllSettings = { showAllSettings = true },
                        onOpenDetails = {
                            settingsOpen = false
                            detailsOpen = true
                        },
                        onOpenExport = {
                            settingsOpen = false
                            exportOpen = true
                        },
                        onOpenDiagnostics = {
                            settingsOpen = false
                            diagnosticsOpen = true
                        },
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.persistProgress()
            viewModel.onApplyImage = null
            viewModel.onApplyFailed = null
            webView?.let {
                it.loadUrl("about:blank")
                it.destroy()
            }
            webView = null
        }
    }
}

private fun subtitle(state: WebReaderUiState): String = when {
    state.translating -> buildString {
        append(state.activity.ifBlank { "Đang dịch" })
        append(" · ${state.translatedCount}/${state.totalImages} ảnh")
    }
    state.totalImages > 0 && state.elapsedSeconds > 0 ->
        "Đã dịch ${state.translatedCount} ảnh · ${state.elapsedSeconds}s"
    state.totalImages > 0 -> "Đã dịch ${state.translatedCount} ảnh"
    state.autoTranslate -> "${state.autoPolicy.activeSkillCount} Skill · ${state.autoPolicy.activeToolCount} công cụ"
    state.adBlockEnabled -> "Chặn quảng cáo: bật"
    else -> "Chặn quảng cáo: tắt"
}

private fun hint(state: WebReaderUiState, pageLoaded: Boolean): String = when {
    state.translating -> state.activity.ifBlank {
        "Đang chạy ${state.autoPolicy.activeSkillCount} Skill đồng bộ (${state.autoPolicy.activeToolCount} công cụ)"
    }
    state.totalImages > 0 && state.autoTranslate ->
        "Đã dịch ${state.totalImages} ảnh · tự dò thêm khi cuộn"
    state.totalImages > 0 && state.timing.isNotBlank() ->
        "Đã dịch xong · ${state.timing}"
    state.totalImages > 0 -> "Đã dịch xong · vuốt để đọc"
    pageLoaded && state.autoTranslate &&
        WebAutoSkill.DOM_HARVEST_SYNC !in state.autoPolicy.enabledSkills ->
        "Skill 1 đang tắt — bật lại để tự quét ảnh"
    pageLoaded && state.autoTranslate -> "6 Skill tự động (${state.autoPolicy.activeToolCount}/50 công cụ) đang chờ trang"
    pageLoaded -> "Dịch mọi ảnh trong trang"
    else -> "Dán link rồi bấm Mở"
}

/**
 * How long the reader waits after a page reports itself loaded before it starts translating, and
 * how often it looks for strips that appeared afterwards.
 */
private const val QUIET_SCANS_BEFORE_SLOWING = 10

/** Shortest gap between two scroll-triggered scans, in milliseconds. */
private const val SCAN_THROTTLE_MS = 120L

/** Asks the page for the strips it has not handed over yet. */
private suspend fun scanImages(view: WebView): List<PageImage> = suspendCancellableCoroutine { continuation ->
    view.evaluateJavascript("window.__mtScan ? window.__mtScan() : '[]'") { raw ->
        continuation.resume(parseScannedImages(raw))
    }
}

/** The source URL of the strip nearest the middle of the viewport, if the page reports one. */
private suspend fun visibleImage(view: WebView): String? = suspendCancellableCoroutine { continuation ->
    view.evaluateJavascript("window.__mtFocusImage ? window.__mtFocusImage() : ''") { raw ->
        val value = unwrapJavascriptJson(raw)
        continuation.resume(value.takeIf { it.startsWith("http") })
    }
}

/** evaluateJavascript returns a JSON-encoded string; the page's JSON is inside it. */
private fun unwrapJavascriptJson(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return "[]"
    return runCatching {
        when (val value = JSONTokener(raw).nextValue()) {
            is String -> value
            is JSONArray -> value.toString()
            else -> "[]"
        }
    }.getOrDefault("[]")
}

private fun parseScannedImages(raw: String?): List<PageImage> {
    if (raw.isNullOrBlank() || raw == "null") return emptyList()
    return runCatching {
        val value = JSONTokener(raw).nextValue()
        val array = when (value) {
            is JSONArray -> value
            is String -> JSONArray(value)
            else -> return emptyList()
        }
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val src = item.optString("src").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PageImage(
                index = item.optInt("i", index),
                src = src,
                width = item.optInt("w", 0),
                height = item.optInt("h", 0),
                top = item.optInt("y", 0),
                visible = item.optBoolean("v", false),
                dpr = item.optDouble("dpr", 1.0).toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f,
            )
        }
    }.getOrDefault(emptyList())
}

@Composable
internal fun EmptyReader(onPaste: () -> Unit, modifier: Modifier = Modifier) {
    val accents = LocalAccents.current
    Box(modifier.padding(horizontal = 28.dp, vertical = 20.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(300.dp)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    accents.glowEnd.copy(alpha = 0.30f),
                                    accents.accentStart.copy(alpha = 0.14f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
                Image(
                    painter = painterResource(R.drawable.reader_mascot),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth(0.86f)
                        .widthIn(max = 320.dp),
                )
            }
            Surface(
                shape = CircleShape,
                color = accents.chipBg.copy(alpha = 0.8f),
                border = BorderStroke(1.dp, accents.hairline),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = accents.accentStart,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Đọc web tự động",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Text(
                text = "Chưa mở trang nào",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Dán link chương truyện để đọc và dịch ảnh ngay trên trang.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .shadow(
                        elevation = 12.dp,
                        shape = CircleShape,
                        ambientColor = accents.accentPink.copy(alpha = 0.55f),
                        spotColor = accents.accentPink.copy(alpha = 0.55f),
                    )
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)),
                        CircleShape,
                    )
                    .clickable(onClick = onPaste),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = Color.White,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Dán link và mở",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmptyReaderChip("Tự động dịch ảnh")
                EmptyReaderChip("Chặn quảng cáo")
                EmptyReaderChip("Lưu tiến độ")
            }
        }
    }
}

@Composable
private fun EmptyReaderChip(text: String) {
    val accents = LocalAccents.current
    Surface(
        shape = CircleShape,
        color = accents.chipBg.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, accents.hairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = accents.accentStart,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun WebReaderTopBar(
    host: String,
    subtitle: String,
    translating: Boolean,
    autoTranslate: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenPanel: () -> Unit,
) {
    val accents = LocalAccents.current
    val palette = readerSheetPalette()
    val pillShape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReaderCircleButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Quay lại",
            onClick = onBack,
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .shadow(
                    elevation = 10.dp,
                    shape = pillShape,
                    ambientColor = accents.accentStart.copy(alpha = 0.28f),
                    spotColor = accents.accentEnd.copy(alpha = 0.20f),
                )
                .clip(pillShape)
                .background(palette.CardSurface.copy(alpha = 0.94f))
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            accents.glowStart.copy(alpha = 0.55f),
                            accents.glowEnd.copy(alpha = 0.40f),
                            accents.hairline,
                        ),
                    ),
                    pillShape,
                )
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = host.ifBlank { "Đọc trên web" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            // A live dot: it breathes while images are being translated and rests when idle.
            val pulse by rememberInfiniteTransition(label = "readerPulse").animateFloat(
                initialValue = 1f,
                targetValue = 0.3f,
                animationSpec = infiniteRepeatable(
                    animation = tween(700, easing = Motion.Standard),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "readerPulseAlpha",
            )
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(
                        if (translating) {
                            accents.accentPink.copy(alpha = pulse)
                        } else {
                            accents.statusSuccessText
                        },
                    ),
            )
        }
        ReaderCircleButton(
            icon = Icons.Outlined.Refresh,
            contentDescription = "Tải lại",
            onClick = onRefresh,
        )
        ReaderCircleButton(
            icon = Icons.Rounded.Tune,
            contentDescription = "Điều khiển nhanh",
            onClick = onOpenPanel,
            gradient = autoTranslate,
        )
    }
}

@Composable
private fun ReaderCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    gradient: Boolean = false,
) {
    val accents = LocalAccents.current
    val palette = readerSheetPalette()
    Box(
        modifier = Modifier
            .size(40.dp)
            .then(
                if (gradient) {
                    Modifier
                        .shadow(
                            elevation = 10.dp,
                            shape = CircleShape,
                            ambientColor = accents.accentPink.copy(alpha = 0.55f),
                            spotColor = accents.accentPink.copy(alpha = 0.55f),
                        )
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd)))
                } else {
                    Modifier
                        .clip(CircleShape)
                        .background(palette.CardSurface.copy(alpha = 0.94f))
                        .border(1.dp, accents.hairline, CircleShape)
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (gradient) Color.White else palette.TextPrimary,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
internal fun TranslateDock(
    state: WebReaderUiState,
    pageLoaded: Boolean,
    onTranslate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(26.dp)
    val progress by animateFloatAsState(
        targetValue = if (state.totalImages == 0) 0f
        else state.translatedCount.toFloat() / state.totalImages,
        animationSpec = tween(Motion.Screen, easing = Motion.Emphasized),
        label = "translateProgress",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 16.dp,
                    shape = shape,
                    ambientColor = accents.accentStart.copy(alpha = 0.35f),
                    spotColor = accents.accentEnd.copy(alpha = 0.28f),
                )
                .clip(shape)
                .background(palette.CardSurface.copy(alpha = 0.95f))
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            accents.glowStart.copy(alpha = 0.55f),
                            accents.glowEnd.copy(alpha = 0.45f),
                            accents.hairline,
                        ),
                    ),
                    shape,
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = state.translating,
                enter = expandVertically(tween(Motion.Panel, easing = Motion.Emphasized)) +
                    fadeIn(Motion.fade(Motion.Panel)),
                exit = shrinkVertically(tween(Motion.Item, easing = Motion.Standard)) +
                    fadeOut(Motion.fade(Motion.Fast)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Đang dịch ${state.translatedCount}/${state.totalImages} ảnh",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.TextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = accents.accentStart,
                        )
                    }
                    ReaderGradientProgress(progress = progress)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ReaderGradientTile(icon = Icons.Outlined.AutoFixHigh, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = hint(state, pageLoaded),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = palette.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (state.autoTranslate) "Tự động dịch đang bật" else "Tự động dịch đang tắt",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ReaderGradientPill(
                    text = if (state.translating) "${state.translatedCount}/${state.totalImages}" else "Dịch ảnh",
                    onClick = onTranslate,
                    busy = state.translating,
                    enabled = !state.translating,
                )
            }
        }
    }
}

@Composable
private fun ReaderGlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val accents = LocalAccents.current
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = accents.accentStart.copy(alpha = 0.30f),
                spotColor = accents.accentEnd.copy(alpha = 0.24f),
            )
            .clip(shape)
            .background(palette.CardSurface.copy(alpha = 0.95f))
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        accents.glowStart.copy(alpha = 0.55f),
                        accents.glowEnd.copy(alpha = 0.45f),
                        accents.hairline,
                    ),
                ),
                shape,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun ReaderGradientTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 40.dp,
) {
    val accents = LocalAccents.current
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.32f))
            .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.48f),
        )
    }
}

@Composable
private fun ReaderGradientProgress(progress: Float, modifier: Modifier = Modifier) {
    val accents = LocalAccents.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(accents.chipBg),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd))),
        )
    }
}

@Composable
private fun ReaderGradientPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    enabled: Boolean = true,
) {
    val accents = LocalAccents.current
    val active = enabled && !busy
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    if (active) {
                        listOf(accents.accentStart, accents.accentEnd)
                    } else {
                        listOf(accents.accentStart.copy(alpha = 0.5f), accents.accentEnd.copy(alpha = 0.5f))
                    },
                ),
            )
            .clickable(enabled = active, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            }
            Text(
                text = text,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ReaderGhostPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = readerSheetPalette()
    Box(
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = palette.TextSecondary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
internal fun AddressBar(
    value: String,
    onValueChange: (String) -> Unit,
    onOpen: () -> Unit,
    onPaste: () -> Unit,
) {
    val accents = LocalAccents.current
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp)
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = accents.accentStart.copy(alpha = 0.22f),
                spotColor = accents.accentEnd.copy(alpha = 0.16f),
            )
            .clip(shape)
            .background(palette.CardSurface.copy(alpha = 0.94f))
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        accents.glowStart.copy(alpha = 0.45f),
                        accents.glowEnd.copy(alpha = 0.35f),
                        accents.hairline,
                    ),
                ),
                shape,
            )
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            accents.accentStart.copy(alpha = 0.22f),
                            accents.accentEnd.copy(alpha = 0.18f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = null,
                tint = accents.accentStart,
                modifier = Modifier.size(18.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.TextPrimary),
            cursorBrush = SolidColor(accents.accentStart),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onOpen() }),
            decorationBox = { inner ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) {
                            Text(
                                text = "Dán link truyện",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.TextSecondary,
                            )
                        }
                        inner()
                    }
                    IconButton(onClick = onPaste, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPaste,
                            contentDescription = "Dán link",
                            tint = palette.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
        )
        Box(
            modifier = Modifier
                .height(42.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)))
                .clickable(onClick = onOpen)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Mở",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
        }
    }
}

// --- Bảng màu thống nhất theo MaterialTheme & LocalAccents (Dark/Light Mode) ---
private class ReaderSheetPalette(
    val Background: Color,
    val CardSurface: Color,
    val CardBorder: Color,
    val Divider: Color,
    val IconBg: Color,
    val Primary: Color,
    val PrimaryContainer: Color,
    val TextPrimary: Color,
    val TextSecondary: Color,
    val Destructive: Color,
    val DestructiveContainer: Color,
    val AccentStart: Color,
    val AccentEnd: Color,
    val AccentPink: Color,
    val Highlight: Color,
    val ChipBg: Color,
)

@Composable
private fun readerSheetPalette(): ReaderSheetPalette {
    val scheme = MaterialTheme.colorScheme
    val accents = LocalAccents.current
    return remember(scheme, accents) {
        ReaderSheetPalette(
            Background = accents.sheetBg,
            CardSurface = scheme.surface,
            CardBorder = scheme.outlineVariant,
            Divider = accents.hairline,
            IconBg = accents.iconTileBg,
            Primary = scheme.primary,
            PrimaryContainer = scheme.primaryContainer,
            TextPrimary = scheme.onSurface,
            TextSecondary = scheme.onSurfaceVariant,
            Destructive = scheme.error,
            DestructiveContainer = scheme.errorContainer,
            AccentStart = accents.accentStart,
            AccentEnd = accents.accentEnd,
            AccentPink = accents.accentPink,
            Highlight = accents.cardTopHighlight,
            ChipBg = accents.chipBg,
        )
    }
}

/**
 * The everyday switches as a compact control board: two columns of toggle cards, the auto-skill
 * engine as one card with a live progress bar, and a row of page tools. The reading page stays
 * visible because the panel is only as tall as its content.
 */
@Composable
internal fun ReaderQuickPanel(
    state: WebReaderUiState,
    onClose: () -> Unit,
    onToggleAds: () -> Unit,
    onToggleAuto: (Boolean) -> Unit,
    onToggleReader: (Boolean) -> Unit,
    onToggleDesktop: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onTogglePrefetch: (Boolean) -> Unit,
    onInspectAllTools: () -> Unit,
    onAllSettings: () -> Unit,
    onOpenDetails: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val palette = readerSheetPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .background(palette.Background)
            .padding(horizontal = 16.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReaderGradientTile(icon = Icons.Rounded.Tune, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Điều khiển nhanh",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                    color = palette.TextPrimary,
                )
                Text(
                    text = "Chạm để bật/tắt khi đang đọc",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.TextSecondary,
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(palette.IconBg),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Đóng",
                    tint = palette.TextPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        val toggles = listOf(
            QuickToggle(
                label = "Tự động dịch",
                subtitle = "Dịch ngay khi trang tải xong",
                icon = Icons.Rounded.Translate,
                active = state.autoTranslate,
                onClick = { onToggleAuto(!state.autoTranslate) },
            ),
            QuickToggle(
                label = "Chế độ đọc",
                subtitle = "Ảnh vừa khung, nền theo app",
                icon = Icons.Rounded.AutoStories,
                active = state.readerMode,
                onClick = { onToggleReader(!state.readerMode) },
            ),
            QuickToggle(
                label = "Chặn quảng cáo",
                subtitle = "Lọc quảng cáo và theo dõi",
                icon = Icons.Rounded.Shield,
                active = state.adBlockEnabled,
                onClick = onToggleAds,
            ),
            QuickToggle(
                label = "Máy tính",
                subtitle = "Giả lập trình duyệt desktop",
                icon = Icons.Rounded.Computer,
                active = state.desktopMode,
                onClick = { onToggleDesktop(!state.desktopMode) },
            ),
            QuickToggle(
                label = "Sáng màn hình",
                subtitle = "Không tắt màn hình khi đọc",
                icon = Icons.Rounded.WbSunny,
                active = state.keepAwake,
                onClick = { onToggleKeepAwake(!state.keepAwake) },
            ),
            QuickToggle(
                label = "Dịch trước chương sau",
                subtitle = "Dịch ngầm chương kế tiếp",
                icon = Icons.Rounded.Translate,
                active = state.prefetchEnabled,
                onClick = { onTogglePrefetch(!state.prefetchEnabled) },
            ),
        )
        toggles.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { toggle -> QuickToggleCard(toggle, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        QuickToolsCard(state = state, onClick = onInspectAllTools)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.details.isNotEmpty()) {
                QuickActionChip(
                    label = "Chi tiết",
                    icon = Icons.Outlined.Info,
                    onClick = onOpenDetails,
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.exportReady) {
                QuickActionChip(
                    label = "Xuất ZIP",
                    icon = Icons.Outlined.Archive,
                    onClick = onOpenExport,
                    modifier = Modifier.weight(1f),
                )
            }
            QuickActionChip(
                label = "Chẩn đoán",
                icon = Icons.Outlined.Info,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.CardSurface)
                .border(1.dp, palette.CardBorder, RoundedCornerShape(16.dp))
                .clickable(onClick = onAllSettings)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                tint = palette.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Cài đặt khác",
                color = palette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = palette.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private data class QuickToggle(
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val active: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun QuickToggleCard(toggle: QuickToggle, modifier: Modifier = Modifier) {
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(
                if (toggle.active) {
                    Brush.linearGradient(
                        listOf(
                            palette.AccentStart.copy(alpha = 0.22f),
                            palette.AccentEnd.copy(alpha = 0.16f),
                        ),
                    )
                } else {
                    SolidColor(palette.CardSurface)
                },
            )
            .border(
                1.dp,
                if (toggle.active) {
                    Brush.linearGradient(
                        listOf(
                            palette.AccentStart.copy(alpha = 0.85f),
                            palette.AccentEnd.copy(alpha = 0.70f),
                        ),
                    )
                } else {
                    SolidColor(palette.CardBorder)
                },
                shape,
            )
            .clickable(onClick = toggle.onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (toggle.active) {
                            Brush.linearGradient(listOf(palette.AccentStart, palette.AccentEnd))
                        } else {
                            SolidColor(palette.IconBg)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = toggle.icon,
                    contentDescription = null,
                    tint = if (toggle.active) Color.White else palette.TextSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (toggle.active) {
                            Brush.linearGradient(listOf(palette.AccentStart, palette.AccentEnd))
                        } else {
                            SolidColor(Color.Transparent)
                        },
                    )
                    .border(
                        1.dp,
                        if (toggle.active) Color.Transparent else palette.CardBorder,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (toggle.active) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        Text(
            text = toggle.label,
            color = palette.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = toggle.subtitle,
            color = palette.TextSecondary,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun QuickToolsCard(state: WebReaderUiState, onClick: () -> Unit) {
    val palette = readerSheetPalette()
    val policy = state.autoPolicy
    val shape = RoundedCornerShape(20.dp)
    val ratio = (policy.activeToolCount.toFloat() / WebAutoTools.TOTAL_TOOLS.coerceAtLeast(1))
        .coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.AccentStart.copy(alpha = 0.20f),
                        palette.AccentEnd.copy(alpha = 0.14f),
                    ),
                ),
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        palette.AccentStart.copy(alpha = 0.80f),
                        palette.AccentEnd.copy(alpha = 0.60f),
                    ),
                ),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReaderGradientTile(icon = Icons.Rounded.AutoAwesome, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = "50 Công cụ & 6 Skill tự động",
                    color = palette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${policy.activeSkillCount}/6 Skill · ${policy.activeToolCount}/50 công cụ đang bật",
                    color = palette.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = palette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        ReaderGradientProgress(progress = ratio)
    }
}

@Composable
private fun QuickActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.CardSurface)
            .border(1.dp, palette.CardBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = palette.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun WebSettingsSheet(
    state: WebReaderUiState,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onToggleAds: () -> Unit,
    onToggleSource: (String) -> Unit,
    onToggleAuto: (Boolean) -> Unit,
    onToggleSkill: (WebAutoSkill) -> Unit,
    onEnableAllSkills: () -> Unit,
    onInspectAllTools: () -> Unit,
    onToggleReader: (Boolean) -> Unit,
    onToggleDesktop: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onTogglePrefetch: (Boolean) -> Unit,
    onClearTranslations: () -> Unit,
    onClearCookies: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val palette = readerSheetPalette()
    val filterSources = AdBlocker.SOURCES
    val activeFilterCount = remember(state.blockerSources) {
        filterSources.count { it.id in state.blockerSources }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .background(palette.Background)
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Tiêu đề thay cho TopAppBar vì đây là ModalBottomSheet
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 0.dp, bottom = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReaderGradientTile(icon = Icons.Rounded.Tune, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Cài đặt trình đọc",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                    color = palette.TextPrimary,
                )
                Text(
                    text = "Hiển thị, bộ lọc và 50 công cụ tự động",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.IconBg),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Quay lại",
                    tint = palette.TextPrimary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        // 1. NHÓM HIỂN THỊ & TRẢI NGHIỆM
        ReaderSettingsSectionHeader(title = "Hiển thị & Trải nghiệm")
        ReaderSettingsGroupCard {
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.Translate,
                title = "Tự động dịch",
                subtitle = "Bắt đầu sau khi trang tải xong, dò thêm ảnh mới",
                checked = state.autoTranslate,
                onCheckedChange = onToggleAuto,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.AutoStories,
                title = "Chế độ đọc",
                subtitle = "Ảnh vừa khung, nền và chữ theo ứng dụng",
                checked = state.readerMode,
                onCheckedChange = onToggleReader,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.Computer,
                title = "Giao diện máy tính",
                subtitle = "Giả lập trình duyệt desktop",
                checked = state.desktopMode,
                onCheckedChange = onToggleDesktop,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.WbSunny,
                title = "Giữ màn hình sáng",
                subtitle = "Không tự động tắt màn hình khi đang đọc",
                checked = state.keepAwake,
                onCheckedChange = onToggleKeepAwake,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.Translate,
                title = "Dịch trước chương tiếp theo",
                subtitle = "Dịch ngầm khi đọc xong chương, mở chương sau là đọc ngay",
                checked = state.prefetchEnabled,
                onCheckedChange = onTogglePrefetch,
            )
        }

        // 2. NHÓM CHẶN QUẢNG CÁO & NGUỒN BỘ LỌC (gom logic & tự thu gọn)
        ReaderSettingsSectionHeader(
            title = "Chặn quảng cáo & Bộ lọc",
            badgeText = if (state.adBlockEnabled) {
                "$activeFilterCount/${filterSources.size} đang bật"
            } else {
                "Đang tắt"
            },
            badgeActive = state.adBlockEnabled,
        )
        ReaderSettingsGroupCard {
            ReaderSettingsSwitchRow(
                icon = Icons.Rounded.Shield,
                title = "Chặn quảng cáo",
                subtitle = "Lọc tên miền quảng cáo và trình theo dõi",
                checked = state.adBlockEnabled,
                onCheckedChange = { onToggleAds() },
            )

            AnimatedVisibility(
                visible = state.adBlockEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    HorizontalDivider(color = palette.Divider, thickness = 1.dp)
                    filterSources.forEachIndexed { index, source ->
                        ReaderFilterSourceRow(
                            name = source.label,
                            domainCount = if (state.blockerReady) {
                                state.blockerCounts[source.id] ?: 0
                            } else {
                                null
                            },
                            hint = source.hint,
                            checked = source.id in state.blockerSources,
                            onCheckedChange = { checked -> onToggleSource(source.id) },
                        )
                        if (index < filterSources.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 20.dp, end = 16.dp),
                                color = palette.Divider,
                                thickness = 0.8.dp,
                            )
                        }
                    }
                }
            }
        }

        // 3. NHÓM 50 CÔNG CỤ & 6 SKILL TỰ ĐỘNG ĐỒNG BỘ
        ReaderSettingsSectionHeader(
            title = "50 Công cụ & Skill tự động",
            badgeText = "${state.autoPolicy.activeSkillCount}/6 Skill · ${state.autoPolicy.activeToolCount}/50",
            badgeActive = state.autoPolicy.activeSkillCount > 0,
        )
        ReaderSettingsGroupCard {
            state.skillSummaries.forEachIndexed { index, summary ->
                ReaderSettingsSwitchRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Skill ${summary.skill.number}: ${summary.skill.title}",
                    subtitle = "${summary.activeToolCount}/${summary.totalToolCount} công cụ · ${summary.skill.summary}",
                    checked = summary.enabled,
                    onCheckedChange = { onToggleSkill(summary.skill) },
                )
                if (index < state.skillSummaries.lastIndex) {
                    ReaderSettingsInsetDivider()
                }
            }
            ReaderSettingsInsetDivider()
            ReaderSettingsActionRow(
                icon = Icons.Rounded.Tune,
                title = "Xem chi tiết 50 công cụ đồng bộ",
                subtitle = if (state.autoPolicy.activeSkillCount < WebAutoTools.TOTAL_SKILLS) {
                    "Bấm để xem hoặc kích hoạt đồng bộ lại cả 6 Skill"
                } else {
                    "Tất cả 6 Skill & 50 công cụ đang phối hợp tự động"
                },
                isDestructive = false,
                onClick = onInspectAllTools,
            )
            if (state.autoPolicy.activeSkillCount < WebAutoTools.TOTAL_SKILLS) {
                ReaderSettingsInsetDivider()
                ReaderSettingsActionRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Kích hoạt lại toàn bộ 50 công cụ",
                    subtitle = "Đồng bộ đủ 6 nhóm Skill tự động dịch web",
                    isDestructive = false,
                    onClick = onEnableAllSkills,
                )
            }
        }

        // 4. NHÓM TÁC VỤ TRANG & DỮ LIỆU
        ReaderSettingsSectionHeader(title = "Tác vụ & Dữ liệu trang")
        ReaderSettingsGroupCard {
            ReaderSettingsActionRow(
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                title = "Mở bằng trình duyệt ngoài",
                subtitle = "Chuyển trang hiện tại sang Chrome hoặc trình duyệt mặc định",
                isDestructive = false,
                onClick = onOpenExternal,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsActionRow(
                icon = Icons.Rounded.DeleteSweep,
                title = "Xoá bản dịch trên trang",
                subtitle = "Khôi phục lại nội dung ngôn ngữ gốc",
                isDestructive = true,
                onClick = onClearTranslations,
            )
            ReaderSettingsInsetDivider()
            ReaderSettingsActionRow(
                icon = Icons.Rounded.CleaningServices,
                title = "Xoá cookie của trang",
                subtitle = "Đăng xuất và làm mới dữ liệu lưu trữ cục bộ",
                isDestructive = true,
                onClick = onClearCookies,
            )
        }
    }
}

@Composable
private fun ReaderSettingsSectionHeader(
    title: String,
    badgeText: String? = null,
    badgeActive: Boolean = false,
) {
    val palette = readerSheetPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 4.dp, height = 15.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(palette.AccentStart, palette.AccentPink))),
        )
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = palette.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        if (badgeText != null) {
            Surface(
                shape = CircleShape,
                color = if (badgeActive) palette.PrimaryContainer else palette.ChipBg,
                border = BorderStroke(1.dp, palette.Divider),
            ) {
                Text(
                    text = badgeText,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = if (badgeActive) palette.Primary else palette.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun ReaderSettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = palette.AccentStart.copy(alpha = 0.22f),
                spotColor = palette.AccentEnd.copy(alpha = 0.16f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.CardSurface,
                        palette.AccentStart.copy(alpha = 0.10f),
                        palette.CardSurface,
                    ),
                ),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(palette.Highlight, Color.Transparent),
                        startY = 0f,
                        endY = 26.dp.toPx(),
                    ),
                )
            }
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        palette.AccentStart.copy(alpha = 0.70f),
                        palette.AccentEnd.copy(alpha = 0.45f),
                        palette.CardBorder,
                    ),
                ),
                shape,
            ),
        content = content,
    )
}

@Composable
private fun ReaderSettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = readerSheetPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (checked) {
                        Brush.linearGradient(listOf(palette.AccentStart, palette.AccentEnd))
                    } else {
                        SolidColor(palette.IconBg)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) Color.White else palette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                ),
                color = palette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                    color = palette.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        ReaderSettingsSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun ReaderFilterSourceRow(
    name: String,
    domainCount: Int?,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = readerSheetPalette()
    val formattedCount = remember(domainCount) {
        domainCount?.let {
            NumberFormat.getNumberInstance(Locale("vi", "VN")).format(it)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Chấm chỉ báo trạng thái bộ lọc
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (checked) palette.Primary
                    else palette.TextSecondary.copy(alpha = 0.35f),
                ),
        )

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                ),
                color = palette.TextPrimary,
            )
            Text(
                text = if (formattedCount != null) "$formattedCount tên miền" else hint,
                style = MaterialTheme.typography.bodySmall,
                color = palette.TextSecondary,
            )
        }

        ReaderSettingsSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun ReaderSettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    isDestructive: Boolean,
    onClick: () -> Unit,
) {
    val palette = readerSheetPalette()
    val accentColor = if (isDestructive) palette.Destructive else palette.Primary
    val containerColor = if (isDestructive) palette.DestructiveContainer else palette.PrimaryContainer

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (isDestructive) {
                        SolidColor(containerColor)
                    } else {
                        Brush.linearGradient(
                            listOf(
                                palette.AccentStart.copy(alpha = 0.24f),
                                palette.AccentEnd.copy(alpha = 0.18f),
                            ),
                        )
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                ),
                color = if (isDestructive) palette.Destructive else palette.TextPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                    color = palette.TextSecondary,
                )
            }
        }

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = palette.TextSecondary.copy(alpha = 0.6f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ReaderSettingsSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = readerSheetPalette()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = palette.Primary,
            uncheckedThumbColor = palette.TextSecondary,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            uncheckedBorderColor = palette.CardBorder,
        ),
    )
}

@Composable
private fun ReaderSettingsInsetDivider() {
    val palette = readerSheetPalette()
    HorizontalDivider(
        modifier = Modifier.padding(start = 68.dp, end = 16.dp),
        color = palette.Divider,
        thickness = 0.8.dp,
    )
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(enabled) {
        val activity = context as? Activity
        if (enabled) {
            activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

private fun pageBackground(dark: Boolean): Int = if (dark) 0xFF090611.toInt() else 0xFFFAF6F3.toInt()

private fun injectReaderScripts(
    view: WebView,
    url: String,
    viewModel: WebReaderViewModel,
    blocker: AdBlocker,
    dark: Boolean,
) {
    val state = viewModel.state.value
    val configJson = viewModel.domConfigJson()
    view.evaluateJavascript("window.__mtAutoConfig = $configJson;", null)
    view.evaluateJavascript(blocker.imageBridgeScript, null)
    viewModel.primeScript(url)?.let { prime -> view.evaluateJavascript(prime, null) }
    view.evaluateJavascript("window.__mtWatchScroll && window.__mtWatchScroll()", null)
    if (state.adBlockEnabled) {
        val css = JSONObject.quote(blocker.cssFor(url))
        view.evaluateJavascript(
            "(function(){var s=document.getElementById('mt-guard');" +
                "if(!s){s=document.createElement('style');s.id='mt-guard';" +
                "document.documentElement.appendChild(s);}s.textContent=$css;})()",
            null,
        )
        view.evaluateJavascript(blocker.pageScript, null)
    }
    if (state.readerMode) {
        val readerCss = JSONObject.quote(ReaderStyle.css(dark))
        view.evaluateJavascript(
            "(function(){var s=document.getElementById('mt-reader');" +
                "if(!s){s=document.createElement('style');s.id='mt-reader';" +
                "document.documentElement.appendChild(s);}" +
                "s.textContent=$readerCss;})()",
            null,
        )
    } else {
        view.evaluateJavascript(
            "(function(){var s=document.getElementById('mt-reader');" +
                "if(s){s.remove();}})()",
            null,
        )
    }
}

private fun userAgentFor(desktop: Boolean): String =
    if (desktop) DESKTOP_AGENT else MOBILE_AGENT

private const val MOBILE_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"

private const val DESKTOP_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Safari/537.36"

private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

private fun emptyResponse(): WebResourceResponse =
    WebResourceResponse("image/png", null, ByteArrayInputStream(ByteArray(0)))

private fun normalizeUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = when {
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
        else -> return null
    }
    return withScheme.takeIf { runCatching { Uri.parse(it).host }.getOrNull() != null }
}

@Composable
internal fun WebAutoSkillsCatalogDialog(
    state: WebReaderUiState,
    onToggleSkill: (WebAutoSkill) -> Unit,
    onEnableAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.padding(horizontal = 16.dp)) {
            WebAutoSkillsCatalogContent(
                state = state,
                onToggleSkill = onToggleSkill,
                onEnableAll = onEnableAll,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
internal fun WebAutoSkillsCatalogContent(
    state: WebReaderUiState,
    onToggleSkill: (WebAutoSkill) -> Unit,
    onEnableAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = readerSheetPalette()
    val policy = state.autoPolicy
    val activeSet = remember(policy.activeTools) { policy.activeTools.toSet() }
    val shape = RoundedCornerShape(28.dp)
    run {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 20.dp,
                    shape = shape,
                    ambientColor = palette.AccentStart.copy(alpha = 0.40f),
                    spotColor = palette.AccentEnd.copy(alpha = 0.35f),
                )
                .clip(shape)
                .background(palette.Background)
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            palette.AccentStart.copy(alpha = 0.65f),
                            palette.AccentEnd.copy(alpha = 0.50f),
                            palette.Divider,
                        ),
                    ),
                    shape,
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ReaderGradientTile(icon = Icons.Rounded.AutoAwesome, size = 38.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "50 Công cụ & 6 Skill tự động",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                        color = palette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${policy.activeToolCount}/50 công cụ · ${policy.activeSkillCount}/6 Skill đang bật",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(palette.IconBg),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Đóng",
                        tint = palette.TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CatalogStatTile(
                    label = "Skill bật",
                    value = "${policy.activeSkillCount}/6",
                    modifier = Modifier.weight(1f),
                )
                CatalogStatTile(
                    label = "Công cụ bật",
                    value = "${policy.activeToolCount}/50",
                    modifier = Modifier.weight(1f),
                )
                CatalogStatTile(
                    label = "Trạng thái",
                    value = if (state.translating) "Đang dịch" else "Chờ trang",
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.memoryPressureActive || state.rateLimitShieldActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.AccentStart.copy(alpha = 0.14f))
                        .border(1.dp, palette.AccentStart.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = palette.AccentStart,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = buildString {
                            append("Trạng thái thích ứng: ")
                            if (state.memoryPressureActive) append("Đang giảm tải RAM (<6MP) ")
                            if (state.rateLimitShieldActive) append("Đang giới hạn luồng tải chống 429/403")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.TextPrimary,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WebAutoTools.ALL_SKILLS.forEach { skill ->
                    val skillTools = remember(skill) { WebAutoTools.toolsForSkill(skill) }
                    CatalogSkillCard(
                        skill = skill,
                        tools = skillTools,
                        activeSet = activeSet,
                        enabled = skill in policy.enabledSkills,
                        onToggle = { onToggleSkill(skill) },
                    )
                }
            }
            if (policy.activeToolCount < WebAutoTools.TOTAL_TOOLS) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(palette.AccentStart, palette.AccentEnd)))
                        .clickable(onClick = onEnableAll)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Bật cả 50 công cụ",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.ChipBg.copy(alpha = 0.7f))
            .border(1.dp, palette.Divider, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = value,
            color = palette.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            color = palette.TextSecondary,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CatalogSkillCard(
    skill: WebAutoSkill,
    tools: List<WebAutoTool>,
    activeSet: Set<WebAutoTool>,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val palette = readerSheetPalette()
    val shape = RoundedCornerShape(18.dp)
    val activeCount = tools.count { it in activeSet }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (enabled) {
                    Brush.linearGradient(
                        listOf(
                            palette.AccentStart.copy(alpha = 0.16f),
                            palette.AccentEnd.copy(alpha = 0.10f),
                        ),
                    )
                } else {
                    SolidColor(palette.CardSurface)
                },
            )
            .border(
                1.dp,
                if (enabled) {
                    Brush.linearGradient(
                        listOf(
                            palette.AccentStart.copy(alpha = 0.70f),
                            palette.AccentEnd.copy(alpha = 0.55f),
                        ),
                    )
                } else {
                    SolidColor(palette.CardBorder)
                },
                shape,
            )
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (enabled) {
                            Brush.linearGradient(listOf(palette.AccentStart, palette.AccentEnd))
                        } else {
                            SolidColor(palette.IconBg)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${skill.number}",
                    color = if (enabled) Color.White else palette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = skill.title,
                    color = palette.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$activeCount/${tools.size} công cụ",
                    color = palette.TextSecondary,
                    fontSize = 11.sp,
                )
            }
            Surface(
                shape = CircleShape,
                color = if (enabled) palette.AccentStart.copy(alpha = 0.18f) else palette.IconBg,
            ) {
                Text(
                    text = if (enabled) "Đang bật" else "Đang tắt",
                    color = if (enabled) palette.AccentStart else palette.TextSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Text(
            text = skill.summary,
            color = palette.TextSecondary,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
        )
        tools.forEach { tool ->
            val on = tool in activeSet
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (on) palette.AccentStart else palette.TextSecondary.copy(alpha = 0.35f),
                        ),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "#${tool.number} ${tool.title} — ${tool.description}",
                    color = if (on) palette.TextPrimary else palette.TextSecondary.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}
