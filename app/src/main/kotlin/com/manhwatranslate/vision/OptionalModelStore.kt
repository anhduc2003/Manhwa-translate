package com.manhwatranslate.vision

import android.content.Context
import java.io.File

/**
 * The on-device graphs the app can run without: the LaMa background inpainter, the smaller MI-GAN
 * fallback and the comic-detector speech-bubble detector.
 *
 * All are upgrades over a graph the APK still carries (FillNet for filling, CTD-1024 and TextNet
 * for detection), so none is worth the megabytes in every update for the people who never turn
 * the feature on. They are fetched from this repository's model release the first time a page needs
 * one, and until the fetch lands the bundled graph answers, exactly as a page would if the larger
 * model had been rejected while loading.
 */
class OptionalModelStore(context: Context) {

    private val appContext = context.applicationContext

    enum class Model(
        val label: String,
        val fileName: String,
        val assetPath: String?,
        val url: String,
        val bytes: Long,
        val sha256: String,
    ) {
        /** The generative fill; whole-box reconstruction, 512x512. */
        LAMA(
            label = "LaMa (nền)",
            fileName = ModelRelease.LAMA_FILE,
            assetPath = "inpaint/lama-manga_fp16.onnx",
            url = "${ModelRelease.LAMA_BASE}/${ModelRelease.LAMA_FILE}",
            bytes = ModelRelease.LAMA_BYTES,
            sha256 = ModelRelease.LAMA_SHA256,
        ),

        /** The smaller fill the erase parent preferred before LaMa. */
        MIGAN(
            label = "MI-GAN (nền)",
            fileName = ModelRelease.MIGAN_FILE,
            assetPath = null,
            url = "${ModelRelease.BASE}/${ModelRelease.MIGAN_FILE}",
            bytes = ModelRelease.MIGAN_BYTES,
            sha256 = ModelRelease.MIGAN_SHA256,
        ),

        /** CTD-1024 and TextNet cover detection while this one is missing. */
        COMIC_DETECTOR(
            label = "Comic detector (bong thoại)",
            fileName = ModelRelease.COMIC_DETECTOR_FILE,
            assetPath = null,
            url = "${ModelRelease.BASE}/${ModelRelease.COMIC_DETECTOR_FILE}",
            bytes = ModelRelease.COMIC_DETECTOR_BYTES,
            sha256 = ModelRelease.COMIC_DETECTOR_SHA256,
        ),
    }

    private fun target(model: Model): File =
        File(appContext.filesDir, "models/${model.fileName}").apply { parentFile?.mkdirs() }

    /** The graph when it is already on disk with the pinned size, else null. */
    fun cached(model: Model): File? = target(model).takeIf { it.isFile && it.length() == model.bytes }

    /** True when this build carries the graph in its own assets. */
    fun bundled(model: Model): Boolean {
        val asset = model.assetPath ?: return false
        return ModelFetch.isBundled(appContext, asset)
    }

    /** True when a caller can actually load the graph: fetched copy or bundled asset. */
    fun available(model: Model): Boolean = cached(model) != null || bundled(model)

    /**
     * The graph's bytes: the fetched copy when it has arrived, else the copy this build carries.
     * Null when neither exists, which every caller treats as "use the bundled fallback".
     */
    fun bytes(model: Model): ByteArray? {
        cached(model)?.let { file -> return runCatching { file.readBytes() }.getOrNull() }
        val asset = model.assetPath ?: return null
        return runCatching { appContext.assets.open(asset).use { it.readBytes() } }.getOrNull()
    }

    /** Fetches [model] if it is not here yet. Null when it could not be placed with the pinned bytes. */
    suspend fun ensure(model: Model, onProgress: (Float) -> Unit = {}): File? = ModelFetch.ensure(
        context = appContext,
        target = target(model),
        assetPath = model.assetPath,
        url = model.url,
        bytes = model.bytes,
        sha256 = model.sha256,
        onProgress = onProgress,
    )
}
