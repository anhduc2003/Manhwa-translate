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

    /** EasyOCR gen2 CRNN recognizers (Apache-2.0), exported by the sceptre project. */
    const val EASYOCR_LATIN_FILE = "latin_g2.onnx"
    const val EASYOCR_LATIN_BYTES = 15_400_080L
    const val EASYOCR_LATIN_SHA256 = "69ff1f543bb2b733708d4ab9e25d7dd3a9a25033da163698236211e36df4c787"

    const val EASYOCR_ENGLISH_URL = "https://huggingface.co/xberg-io/sceptre-english_g2/resolve/main/english_g2.onnx"
    const val EASYOCR_ENGLISH_BYTES = 15_137_937L
    const val EASYOCR_ENGLISH_SHA256 = "29ef336a7ad835d3e16eb70f23973d0fefd7a81fe6070845850954fe1cece0db"

    const val EASYOCR_KOREAN_URL = "https://huggingface.co/xberg-io/sceptre-korean_g2/resolve/main/korean_g2.onnx"
    const val EASYOCR_KOREAN_BYTES = 16_075_476L
    const val EASYOCR_KOREAN_SHA256 = "ccfd19e313c112999f6faa72d9e5bc4d67e11fedc96169a8de9e72c8110b3de8"

    const val EASYOCR_JAPANESE_URL = "https://huggingface.co/xberg-io/sceptre-japanese_g2/resolve/main/japanese_g2.onnx"
    const val EASYOCR_JAPANESE_BYTES = 17_315_246L
    const val EASYOCR_JAPANESE_SHA256 = "daa18f93ff2cb5d3666fa3e0f14909d520e17c90bb49d2aa1ad633d8c4f8bd45"

    const val EASYOCR_CHINESE_URL = "https://huggingface.co/xberg-io/sceptre-zh_sim_g2/resolve/main/zh_sim_g2.onnx"
    const val EASYOCR_CHINESE_BYTES = 21_945_360L
    const val EASYOCR_CHINESE_SHA256 = "4ce0cde647eb9305ec2ed9dfd79bd27ab573750424be2fe46daf91093dd0464f"
}
