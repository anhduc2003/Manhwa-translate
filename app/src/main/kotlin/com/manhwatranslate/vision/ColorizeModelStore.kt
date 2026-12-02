package com.manhwatranslate.vision

import android.content.Context
import java.io.File

/**
 * Fetches the colorization graph the first time a page asks for colour.
 *
 * The graph is 66 MB, which is a third of the whole download, so it is not shipped inside the APK:
 * colour is an extra feature and the people who use it can pay for it once, while everyone else
 * stops paying for it in every update. It is fetched from this repository's own release by
 * [ModelFetch], which counts and hashes the bytes before they are used. A build that still bundles
 * the asset copies that instead, so an old APK keeps working offline.
 */
class ColorizeModelStore(context: Context) {

    private val appContext = context.applicationContext

    private val target: File
        get() = File(appContext.filesDir, "colorize/$MODEL_FILE").apply { parentFile?.mkdirs() }

    /**
     * The graph, unpacking it if needed. Returns null when the copy cannot be completed or its bytes
     * do not match the pinned hash; the caller reports that and leaves the page as it was.
     */
    suspend fun ensure(onProgress: (Float) -> Unit = {}): File? = ModelFetch.ensure(
        context = appContext,
        target = target,
        assetPath = MODEL_ASSET,
        url = MODEL_URL,
        bytes = MODEL_BYTES,
        sha256 = MODEL_SHA256,
        onProgress = onProgress,
    )

    private companion object {
        /**
         * ColorUNet-Manga-61M, fp16 ONNX, MIT. Chosen over a full-resolution GAN because it answers
         * a page in a fraction of a second instead of ten, and puts less colour on the line art.
         */
        const val MODEL_ASSET = "onnx/colorizer-fp16.onnx"
        const val MODEL_FILE = ModelRelease.COLORIZER_FILE

        /** Where the graph lives when the APK does not carry it: this repository's model release. */
        const val MODEL_URL = "${ModelRelease.BASE}/${ModelRelease.COLORIZER_FILE}"
        const val MODEL_SHA256 = ModelRelease.COLORIZER_SHA256
        const val MODEL_BYTES = ModelRelease.COLORIZER_BYTES
    }
}
