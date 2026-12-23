package com.manhwatranslate.vision

/**
 * This repository's model release, and the exact bytes of every graph fetched from it.
 *
 * The pins live together here because `.github/workflows/android.yml` reads this file to prove that
 * each published graph still serves the number of bytes the code expects: a graph swapped for a
 * truncated upload produces plausible colour, fill or text on every page instead of an error, so
 * the check that the release and the code agree is worth being mechanical.
 */
internal object ModelRelease {
    const val BASE = "https://github.com/anhduc2003/Manhwa-translate/releases/download/models-v2"

    /** ColorUNet-Manga-61M, fp16 ONNX, MIT. */
    const val COLORIZER_FILE = "colorizer-fp16.onnx"
    const val COLORIZER_BYTES = 66_146_262L
    const val COLORIZER_SHA256 = "6635a423146e10d3e253fd15c118b187c159a7916fa29b8c2c49ccc1c472a552"

    /** LaMa manga, weight-only INT8 ONNX, fixed 512x512 packed input; Apache-2.0. */
    const val LAMA_BASE = "https://github.com/anhduc2003/Manhwa-translate/releases/download/models-lama-fp16"
    const val LAMA_FILE = "lama-manga_fp16.onnx"
    const val LAMA_BYTES = 108_818_588L
    const val LAMA_SHA256 = "043946afd8c66db5680a76266a4fd5269149a7a91f6d45357b63fb429e340e1e"

    /** Picsart MI-GAN core, fp16 ONNX, MIT: 128x256 patches. */
    const val MIGAN_FILE = "migan-core-fp16.onnx"
    const val MIGAN_BYTES = 12_379_555L
    const val MIGAN_SHA256 = "322465c5202028642f63512fda04ef3d3d7d238d468dafd6754fdcff2d72170b"

    /** D-FINE comic text and bubble detector. */
    const val COMIC_DETECTOR_FILE = "comic-detector.onnx"
    const val COMIC_DETECTOR_BYTES = 11_120_765L
    const val COMIC_DETECTOR_SHA256 = "5fe9e4f576e49d4e7e8b0e029d6d3cdc252abd4694113e1cae120e62c931ea79"

    /** PaddleOCR small recognizer, 18.709 characters, Apache-2.0. */
    const val SMALL_REC_FILE = "small_rec.onnx"
    const val SMALL_REC_BYTES = 21_159_378L
    const val SMALL_REC_SHA256 = "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634"
}
