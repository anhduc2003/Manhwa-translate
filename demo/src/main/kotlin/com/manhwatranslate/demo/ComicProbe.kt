package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.scan.CaptionPlateDetector
import com.manhwatranslate.core.scan.ComicModeDetector
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.scan.PanelGridDetector
import java.io.File
import javax.imageio.ImageIO

/** Prints what the comic-mode layer sees on an image; a local QA helper, not part of the app. */
fun main(args: Array<String>) {
    val file = File(args.firstOrNull() ?: error("usage: comicProbe <image>"))
    val image = ImageIO.read(file).toArgbImage()
    val plan = ComicModeDetector.resolve(image, ComicModePreference.AUTO)
    println("image=${image.width}x${image.height} mode=${plan.mode} auto=${plan.isAuto} confidence=${plan.confidence}")
    println("reasons=${plan.reasons.joinToString(" | ")}")
    val panels = PanelGridDetector.detect(image)
    println("panels=${panels.size}")
    panels.forEachIndexed { index, panel -> println("  [$index] $panel") }
    val boxes = if (args.size > 1) {
        args.drop(1).mapNotNull { value ->
            val parts = value.split(',').mapNotNull { it.toIntOrNull() }
            if (parts.size == 4) RectI(parts[0], parts[1], parts[2], parts[3]) else null
        }
    } else {
        emptyList()
    }
    boxes.forEachIndexed { index, box ->
        val plate = CaptionPlateDetector.detect(image, box)
        println("plate[$index] text=$box -> ${plate?.box} fill=${plate?.fillShare}")
    }
}
