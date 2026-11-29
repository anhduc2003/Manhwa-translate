package com.manhwatranslate.core.erase

/**
 * A fixed-resolution inpainting network.
 *
 * Every input is one window of the page packed the way the network expects (see
 * `MiganCodec`), and every output is the network's reconstruction of that same window. The
 * network cannot change its input size, so a region larger than one window is covered by
 * several windows with overlap rather than by squashing it into one.
 */
interface InpaintModel {
    /** Width of the window the network accepts, in pixels. */
    val inputWidth: Int

    /** Height of the window the network accepts, in pixels. */
    val inputHeight: Int

    /**
     * Runs one window: `[1,4,inputHeight,inputWidth]` in, `[1,3,inputHeight,inputWidth]` out.
     * Returns null when the runtime cannot produce a result (missing model, unsupported op,
     * failed session), which the caller reports and falls back from.
     */
    fun run(input: FloatArray): FloatArray?
}
