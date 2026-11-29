package com.manhwatranslate.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.scan.ComicTextDetectorCodec
import com.manhwatranslate.core.scan.CtdSegCodec
import com.manhwatranslate.core.scan.TextProposal
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.io.File
import java.nio.FloatBuffer
import javax.imageio.ImageIO

/**
 * Runs a detector graph over a page and prints the proposals the detector pass would hand back,
 * drawing them onto the page so a proposal that is too loose, too small or turned the wrong way is
 * visible at a glance.
 *
 * The graph is recognised by its outputs: the bundled `ctd-seg-1024.onnx` answers with a single
 * `seg` mask, and the optional `comic-text-detector.onnx` answers with `blk` + `seg` + `det`.
 *
 * `./gradlew :demo:proposals -Pargs="page.png out/"`
 * `./gradlew :demo:proposals -Pargs="page.png out/" -Pmodel=/path/to/comic-text-detector.onnx`
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    if (args.size < 2) {
        println("usage: proposals <image> <outDir> [-Pmodel=<onnx>]")
        return
    }
    val source = ImageIO.read(File(args[0])).toArgbImage()
    val outDir = File(args[1]).apply { mkdirs() }
    val model = File(System.getProperty("model") ?: "app/src/main/assets/onnx/ctd-seg-1024.onnx")

    val environment = OrtEnvironment.getEnvironment()
    val session = environment.createSession(model.absolutePath, OrtSession.SessionOptions())
    val outputs = session.outputNames
    val started = System.currentTimeMillis()
    val proposals = if ("blk" in outputs) {
        proposalsFromComicTextDetector(environment, session, source)
    } else {
        proposalsFromSegMask(environment, session, source)
    }
    val elapsed = System.currentTimeMillis() - started

    println("${model.name} on ${source.width}x${source.height}: ${proposals.size} proposals in ${elapsed} ms")
    for (proposal in proposals) {
        println("  ${proposal.box} angle=${"%.1f".format(proposal.angleDegrees)} turned=${proposal.isTurned}")
    }
    val drawn = draw(source, proposals)
    ImageIO.write(drawn, "png", File(outDir, "proposals.png"))
    println("wrote ${File(outDir, "proposals.png").path}")
}

private fun proposalsFromSegMask(
    environment: OrtEnvironment,
    session: OrtSession,
    source: ArgbImage,
): List<TextProposal> {
    val packed = CtdSegCodec.packInput(source)
    val shape = longArrayOf(1L, 3L, packed.inputHeight.toLong(), packed.inputWidth.toLong())
    return OnnxTensor.createTensor(environment, FloatBuffer.wrap(packed.data), shape).use { tensor ->
        session.run(mapOf("images" to tensor)).use { result ->
            val out = result[0] as OnnxTensor
            val outShape = out.info.shape
            val outH = outShape[2].toInt()
            val outW = outShape[3].toInt()
            val seg = FloatArray(outH * outW)
            out.floatBuffer.rewind()
            out.floatBuffer.get(seg)
            CtdSegCodec.extractProposals(
                segProb = seg,
                width = outW,
                height = outH,
                scaleX = outW.toFloat() / source.width.toFloat(),
                scaleY = outH.toFloat() / source.height.toFloat(),
                sourceWidth = source.width,
                sourceHeight = source.height,
            )
        }
    }
}

private fun proposalsFromComicTextDetector(
    environment: OrtEnvironment,
    session: OrtSession,
    source: ArgbImage,
): List<TextProposal> {
    val proposals = ArrayList<TextProposal>()
    for (segment in ComicTextDetectorCodec.segments(source.width, source.height)) {
        val slice = if (segment.top == 0 && segment.bottom == source.height) source else source.crop(segment)
        val packed = ComicTextDetectorCodec.packInput(slice)
        val side = ComicTextDetectorCodec.INPUT
        val shape = longArrayOf(1L, 3L, side.toLong(), side.toLong())
        val found = OnnxTensor.createTensor(environment, FloatBuffer.wrap(packed.data), shape).use { tensor ->
            session.run(mapOf("images" to tensor)).use { result ->
                val blocks = result.get("blk").orElse(null) as? OnnxTensor
                    ?: return@use emptyList<TextProposal>()
                val blockShape = blocks.info.shape
                val rows = blockShape[1].toInt()
                val stride = blockShape[2].toInt()
                val data = FloatArray(rows * stride)
                blocks.floatBuffer.rewind()
                blocks.floatBuffer.get(data)
                val lines = ComicTextDetectorCodec.extractBlocks(
                    blocks = data,
                    count = rows,
                    packed = packed,
                    sourceWidth = slice.width,
                    sourceHeight = slice.height,
                )
                val segTensor = result.get("seg").orElse(null) as? OnnxTensor
                val mask = if (segTensor == null) {
                    emptyList()
                } else {
                    val segShape = segTensor.info.shape
                    val outH = segShape[2].toInt()
                    val outW = segShape[3].toInt()
                    val seg = FloatArray(outH * outW)
                    segTensor.floatBuffer.rewind()
                    segTensor.floatBuffer.get(seg)
                    ComicTextDetectorCodec.extractLines(
                        segProb = seg,
                        width = outW,
                        height = outH,
                        packed = packed,
                        sourceWidth = slice.width,
                        sourceHeight = slice.height,
                    )
                }
                lines + mask
            }
        }
        proposals += found.map { it.copy(box = it.box.translated(segment.left, segment.top)) }
    }
    return proposals
}

private fun draw(source: ArgbImage, proposals: List<TextProposal>): java.awt.image.BufferedImage {
    val image = source.toBufferedImage()
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    graphics.color = Color(80, 200, 120)
    graphics.stroke = BasicStroke(2f)
    graphics.font = Font("SansSerif", Font.BOLD, 12)
    for (proposal in proposals) {
        val box = proposal.box
        val save = graphics.transform
        if (proposal.angleDegrees != 0f) {
            val turn = AffineTransform()
            turn.rotate(
                Math.toRadians(proposal.angleDegrees.toDouble()),
                box.centerX.toDouble(),
                box.centerY.toDouble(),
            )
            graphics.transform(turn)
        }
        graphics.drawRect(box.left, box.top, box.width, box.height)
        graphics.transform = save
        graphics.drawString("%.0f°".format(proposal.angleDegrees), box.left, (box.top - 3).coerceAtLeast(10))
    }
    graphics.dispose()
    return image
}
