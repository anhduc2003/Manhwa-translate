package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One colour of a measured gradient, at [position] from 0 to 1 along the gradient axis. */
@Serializable
data class InkStop(val position: Float, val argb: Int)

/**
 * Ink that changes colour across the lettering, measured from the source.
 *
 * [dx] and [dy] are a unit vector pointing along the change. A block is filled with this by
 * projecting its own box onto that vector, so the same measurement draws the same gradient in every
 * compositor instead of each one guessing at geometry.
 */
@Serializable
data class InkGradient(val dx: Float, val dy: Float, val stops: List<InkStop>) {
    val isVertical: Boolean get() = abs(dy) >= abs(dx)

    /** The two ends of the gradient for a box, in draw coordinates. */
    fun axisFor(left: Float, top: Float, right: Float, bottom: Float): GradientAxis {
        val corners = floatArrayOf(left, right)
        val rows = floatArrayOf(top, bottom)
        var lowest = Float.MAX_VALUE
        var highest = -Float.MAX_VALUE
        for (x in corners) {
            for (y in rows) {
                val projection = x * dx + y * dy
                if (projection < lowest) lowest = projection
                if (projection > highest) highest = projection
            }
        }
        val centerX = (left + right) / 2f
        val centerY = (top + bottom) / 2f
        val half = (highest - lowest) / 2f
        return GradientAxis(
            x0 = centerX - dx * half,
            y0 = centerY - dy * half,
            x1 = centerX + dx * half,
            y1 = centerY + dy * half,
        )
    }

    /** Colour at [t] along the gradient, interpolated between the measured stops. */
    fun colorAt(t: Float): Int {
        if (stops.isEmpty()) return 0
        val position = t.coerceIn(0f, 1f)
        var previous = stops.first()
        if (position <= previous.position) return previous.argb
        for (stop in stops.drop(1)) {
            if (position <= stop.position) {
                val span = (stop.position - previous.position).coerceAtLeast(1e-4f)
                val share = (position - previous.position) / span
                return Colors.pack(
                    0xFF,
                    (Colors.red(previous.argb) + (Colors.red(stop.argb) - Colors.red(previous.argb)) * share).toInt(),
                    (Colors.green(previous.argb) + (Colors.green(stop.argb) - Colors.green(previous.argb)) * share).toInt(),
                    (Colors.blue(previous.argb) + (Colors.blue(stop.argb) - Colors.blue(previous.argb)) * share).toInt(),
                )
            }
            previous = stop
        }
        return previous.argb
    }

    /** Mean colour of the gradient, for contrast checks and reports. */
    val meanArgb: Int
        get() {
            if (stops.isEmpty()) return 0
            var r = 0
            var g = 0
            var b = 0
            for (stop in stops) {
                r += Colors.red(stop.argb)
                g += Colors.green(stop.argb)
                b += Colors.blue(stop.argb)
            }
            return Colors.opaque(r / stops.size, g / stops.size, b / stops.size)
        }

    /** True when two lines of lettering of the same block look the same. */
    fun sameAs(other: InkGradient?): Boolean {
        if (other == null || stops.size != other.stops.size) return false
        return stops.indices.all { Colors.distance(stops[it].argb, other.stops[it].argb) < 40f }
    }
}

/** Where a gradient starts and ends in draw coordinates. */
@Serializable
data class GradientAxis(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val lengthSquared: Float get() = (x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)
}

/**
 * A drop shadow measured from the second ink of the source lettering.
 *
 * [argb] is the colour the shadow has on the artwork, so drawing it over the same paper
 * reproduces it; there is no separate opacity to guess at.
 */
@Serializable
data class ShadowStyle(
    val offsetX: Float,
    val offsetY: Float,
    /** How far the shadow reaches past the glyph, which is what a blur looks like at drawing size. */
    val spreadPx: Float,
    val argb: Int,
) {
    /**
     * The same shadow drawn for lettering set at [drawnSizePx] when it was measured on lettering
     * [sourceSizePx] tall. A block that shrinks keeps the shadow proportional to its own letters
     * instead of inheriting one sized for the source.
     */
    fun scaledTo(sourceSizePx: Float, drawnSizePx: Float): ShadowStyle {
        if (sourceSizePx <= 0f || drawnSizePx <= 0f) return this
        val factor = drawnSizePx / sourceSizePx
        if (abs(factor - 1f) < 0.01f) return this
        return copy(offsetX = offsetX * factor, offsetY = offsetY * factor, spreadPx = spreadPx * factor)
    }
}

/**
 * How the source lettering was drawn: its ink, its outline, its shadow and whether the ink ran
 * through a gradient. Everything here is measured from the artwork; nothing is a default.
 */
@Serializable
data class LetteringStyle(
    val ink: Int = 0,
    val outline: Int = 0,
    /** The other ring of a two-outline source (dark inner over light outer, or the reverse). */
    val secondOutline: Int = 0,
    /** Share of the lettering that wears [outline] rather than [secondOutline], for the report. */
    val outlineShare: Float = 0f,
    /**
     * How thick the source's own outline is, in source pixels. Zero when there was none, or when
     * the measurement could not place it: a ring drawn at the weight of the ink instead of at its
     * own is what makes translated lettering look bolder than the page it replaces.
     */
    val outlineWidthPx: Float = 0f,
    val gradient: InkGradient? = null,
    val shadow: ShadowStyle? = null,
    /**
     * True when the fill was measured from inside the ring because the mask never covered it: the
     * fill matched the bubble closely enough that the eraser had nothing to remove. The detection
     * box then came from the ring, so the ring is inside it and the estimator takes it back off.
     */
    val fillInsideRing: Boolean = false,
) {
    val hasGradient: Boolean get() = gradient != null

    companion object {
        val Empty = LetteringStyle()
        val None: LetteringStyle? = null
    }
}

/**
 * Measures the source lettering's style from the original page and its ink mask.
 *
 * The mask says which pixels are lettering; the page says what colour they are. Three things are
 * read from that: the fill colour at the *inside* of the strokes, the ring of colour at their
 * *edge* (the outline, which is often not the same colour as the fill and is nothing like the
 * white or black this app used to guess), and whether the fill changes colour across the letters.
 * A second ink that is offset from the fill is a drop shadow, with its own offset, spread and
 * opacity.
 */
object LetteringStyler {

    /** Below this a colour difference is JPEG noise rather than a different ink. */
    private const val DISTINCT_INK = 52f

    /**
     * Least luminance ratio between lettering and its paper before the ink reads on its own.
     *
     * These three are contrast ratios, not colour distances: the eye compares brightness, and a
     * ratio of 1.35 is roughly where a colour stops looking like a shade of the one behind it.
     * Pale gold on white paper sits at 1.47 and is kept; a washed-out grey at 1.26 is not.
     */
    private const val LEGIBLE_INK_RATIO = 1.35f

    /**
     * Least luminance ratio between an outline and its ink before the outline is a border.
     *
     * Twice as luminous, or half as luminous: below that the two read as one colour, and a ring
     * that close to its ink is not an outline at all — it is the glyph drawn again, a wider, and
     * the block comes out bolder than the source. Black around black is the case this exists for.
     */
    private const val OUTLINE_TO_INK_RATIO = 2f

    /** Least luminance ratio between an outline and the paper before the outline can be seen. */
    private const val OUTLINE_TO_PAPER_RATIO = 1.35f

    /** Least luminance ratio between an ink an outline is carrying and the paper it sits on. */
    private const val CARRIED_INK_RATIO = 1.15f

    /** A pixel this close to the paper's colour is paper, whatever the mask says. */
    private const val INK_FROM_PAPER = 40f

    /** Contrast between two stops under which the ink only looks flat. */
    private const val GRADIENT_SPREAD = 64f

    /** How far apart a gradient's two ends have to be before it is a gradient at all. */
    private const val GRADIENT_ENDS = 56f

    /** A gradient needs its change to be bigger than the noise along the same axis. */
    private const val GRADIENT_NOISE_RATIO = 2.6f

    /**
     * The same three thresholds for lettering drawn in a colour rather than in black.
     *
     * A colour's own tonal shift is design: dyed lettering is commonly run from a lighter top to a
     * darker bottom by a few dozen levels, which is far too little for the thresholds above (they
     * are sized to tell a black block apart from JPEG noise) and plainly visible on the page. A
     * neutral ink keeps the strict numbers, because for black lettering that size really is noise.
     */
    private const val COLOURED_GRADIENT_SPREAD = 26f
    private const val COLOURED_GRADIENT_ENDS = 22f
    private const val COLOURED_GRADIENT_NOISE_RATIO = 2.2f

    /** Chroma the fill needs before its own tonal shifts are read as design rather than noise. */
    private const val COLOURED_FILL_CHROMA = 18f

    private const val AXIS_BINS = 8

    /** Share of the lettering an ink must cover before it can be part of the fill's gradient. */
    private const val FAMILY_MIN_SHARE = 0.01f

    /** Share of the lettering an ink must cover before it can be the outline. */
    private const val RING_MIN_SHARE = 0.05f

    /** Share of the lettering a second ink must cover before it counts as a second outline. */
    private const val SECOND_RING_MIN_SHARE = 0.06

    /**
     * How far a ring's own colour has to stand from the ink it surrounds before it is a drawn
     * outline rather than the ink's own soft edge.
     *
     * Thin lettering has no pixel of pure ink: an anti-aliased two-pixel stroke is a light core
     * with a darker edge around it, and the edge wraps the core on every side, so it reads as a
     * ring. What tells them apart is colour — a drawn ring is a different ink, while a fringe is
     * the same ink at a lower coverage. Across this app's corpus the drawn rings stand 170 to 240
     * from their ink, and the fringes 77 and 94, so the line sits between them.
     */
    private const val RING_MIN_INK_DISTANCE = 120f

    /** A ring thinner than this is a one-pixel fringe, whatever colour it reads as. */
    private const val RING_MIN_DEPTH = 2

    /** Share of a cluster's pixels taken as its own ink: the fifth furthest from the paper. */
    private const val CORE_SAMPLE_DIVISOR = 5

    /** How far an enclosed colour has to stand from the band around it to be its own ink. */
    private const val CORE_MIN_BAND_DISTANCE = 120f

    /** Share of a band's own box that has to be shut inside it before it is a ring around a core. */
    private const val ENCLOSED_MIN_SHARE = 0.25f

    /** Share of the enclosed area its dominant colour has to own before it is a fill. */
    private const val ENCLOSED_DOMINANT_SHARE = 0.4f

    /** How far a band's own pixels may sit from its colour and still count as the band. */
    private const val BAND_COLOUR_SPAN = 30f

    /** Share of the lettering a second ink must cover before it can be a shadow. */
    private const val SHADOW_MIN_SHARE = 0.06f

    /** A shadow covers a good part of what the letters cover, not a fringe of anti-aliasing. */
    private const val SHADOW_MIN_COVER = 0.1f

    /** Share of a shadow's pixels that have to sit on the lettering once it is moved back. */
    /** Least depth inside the strokes an ink needs before it can be a shape rather than a skin. */
    private const val SHADOW_MIN_DEPTH = 2

    /** Most of a shadow's pixels are a different ink from the fill, not a shade of the gradient. */
    private const val SHADOW_MAX_ON_FILL = 0.5f

    /** Shades this close to the shadow's core are the same shadow, spread out by its blur. */
    private const val SHADOW_SHADE_SPAN = 96f

    /** Thickest ring measured off the artwork, in pixels; a wider one is a shape, not an outline. */
    private const val MAX_OUTLINE_PX = 8

    /** How far past the text box the style is measured, to catch a shadow thrown to one side. */
    private const val STYLE_AREA_MARGIN = 8

    /** A shadow this far from the fill is a shadow rather than an even outline. */
    private const val SHADOW_MIN_OFFSET = 1.2f

    /**
     * How far a shadow may sit from the ink it belongs to, in stroke widths. A drop shadow is drawn
     * to match the weight of the letters, so it stays within a few strokes of them; anything
     * further away is another line of lettering that the mask covered, not a shadow of this one.
     * On a real page a three-line bubble measured its next line 46 px down as a shadow, which the
     * renderer then painted as a smear behind the translation.
     */
    private const val SHADOW_MAX_OFFSET_STROKES = 4f

    /** Letter pixels examined per region; a page's lettering is smaller than this and the
     * estimator is statistical, so sampling keeps the cost flat on a big caption block. */
    private const val MAX_INK_SAMPLES = 24000

    fun measure(
        page: ArgbImage,
        mask: TextMask,
        area: RectI? = null,
        metrics: InkMetrics = mask.metrics,
    ): LetteringStyle {
        if (mask.width <= 0 || mask.height <= 0) return LetteringStyle.Empty
        val paper = mask.backgroundArgb
        val samples = collect(page, mask, area)
        if (samples.isEmpty()) return LetteringStyle.Empty

        // The lettering is split into the inks it is made of, and geometry says which is which:
        // the fill reaches furthest into the strokes, an outline wraps it, and a shadow is another
        // ink of comparable size sitting off to one side.
        val clusters = cluster(samples, paper)
        val total = samples.size
        val chosen = fillIndex(clusters, total)
        // A fill is what the block is made of, so it is the ink the others are drawn around. Where
        // lettering is set tight its outline merges into one band, and a fill that sits close to
        // the bubble's own colour never reaches the mask at all: cream lettering in a brown ring
        // was measured as the ring, and lettered brown on brown with no outline.
        enclosedFill(page, mask, clusters[chosen], total)?.let { interior ->
            return LetteringStyle(
                ink = interior,
                outline = clusters[chosen].core,
                outlineWidthPx = clusters[chosen].depth.coerceIn(0, MAX_OUTLINE_PX).toFloat(),
                outlineShare = clusters[chosen].count.toFloat() / total,
                // Only a fill the mask could not see leaves a box that holds the ring as well: a
                // fill of its own colour is masked, and then the box is the lettering's own.
                fillInsideRing = Colors.distance(interior, mask.backgroundArgb) < INK_FROM_PAPER * 1.5f,
            )
        }
        val fillIndex = chosen
        val fill = clusters[fillIndex]
        val beside = hugging(clusters, samples, page, paper, fill.argb)
        val ringIndex = clusters.indices
            .filter { it != fillIndex }
            .filter { clusters[it].count >= total * RING_MIN_SHARE && wraps(clusters[it], fill) }
            .filter { !Colors.isOnColorAxis(clusters[it].argb, paper, fill.argb, residualLimit = 46f, minBlend = -0.2f) }
            // The anti-aliased edge between the fill and the ring around it is a blend of exactly
            // those two inks, and it touches the letters more closely than the ring itself does —
            // so it won the "hugs the fill" vote and the block was drawn ringed in its own fringe.
            // A fringe is a mixture of the fill and a heavier ink, and a ring is not.
            .filterNot { edgeIndex -> isFringe(clusters, edgeIndex, fillIndex) }
            // A fringe of the ink's own edge is thin and close to the ink; a drawn ring is neither.
            .filter { clusters[it].depth >= RING_MIN_DEPTH }
            .filter { Colors.distance(clusters[it].argb, fill.argb) >= RING_MIN_INK_DISTANCE }
            .maxByOrNull { beside[it].toFloat() / clusters[it].count } ?: -1
        val ring = clusters.getOrNull(ringIndex)
        val secondIndex = if (ring == null) {
            -1
        } else {
            clusters.indices
                .filter { it != fillIndex && it != ringIndex && clusters[it].count >= total * SECOND_RING_MIN_SHARE }
                .filter { wraps(clusters[it], ring) }
                .filter { !Colors.isOnColorAxis(clusters[it].argb, paper, fill.argb, 46f, -0.2f) }
                .maxByOrNull { clusters[it].count } ?: -1
        }
        // A shadow sits right beside the letters it belongs to, in another ink, and covers a good
        // part of what they cover. A fringe of anti-aliasing is a one-pixel skin and the artwork
        // behind the bubble is not beside the letters at all.
        if (ring != null) {
            val againstRing = hugging(clusters, samples, page, paper, ring.argb)
            for (index in beside.indices) beside[index] += againstRing[index]
        }
        val shadowIndex = clusters.indices
            .filter { it != fillIndex && it != ringIndex }
            .filter { clusters[it].count >= total * SHADOW_MIN_SHARE && clusters[it].depth >= SHADOW_MIN_DEPTH }
            .filter { beside[it] > 0 }
            .filter { clusters[it].count >= fill.count * SHADOW_MIN_COVER }
            .filter { overlaps(clusters[it], fill) && !wraps(fill, clusters[it]) }
            .filter { shareNearFill(samples, clusters[it], fill.argb) < SHADOW_MAX_ON_FILL }
            .map { it to shadowShift(clusters[it], fill) }
            .filter { (_, shift) -> abs(shift.first) >= SHADOW_MIN_OFFSET || abs(shift.second) >= SHADOW_MIN_OFFSET }
            .filter { (_, shift) -> withinShadowReach(shift, metrics) }
            .maxByOrNull { clusters[it.first].count }
        val shadowShift = shadowIndex?.second
        val shadowCore = shadowIndex?.let { clusters[it.first] }
        // The shadow's blur spreads over several shades of the same ink, so its colour and its
        // reach come from all the shades together rather than from the core alone.
        val shadowShades = if (shadowCore == null) {
            emptySet()
        } else {
            clusters.indices
                .filter { Colors.distance(clusters[it].argb, shadowCore.argb) <= SHADOW_SHADE_SPAN }
                .filter { overlaps(clusters[it], fill) }
                .toSet()
        }
        val shadow = if (shadowCore == null || shadowShades.isEmpty()) {
            null
        } else {
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var count = 0
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = Int.MIN_VALUE
            var bottom = Int.MIN_VALUE
            for (index in shadowShades) {
                val ink = clusters[index]
                sumR += Colors.red(ink.argb).toLong() * ink.count
                sumG += Colors.green(ink.argb).toLong() * ink.count
                sumB += Colors.blue(ink.argb).toLong() * ink.count
                count += ink.count
                if (ink.left < left) left = ink.left
                if (ink.top < top) top = ink.top
                if (ink.right > right) right = ink.right
                if (ink.bottom > bottom) bottom = ink.bottom
            }
            val offsetX = shadowShift?.first ?: 0f
            val offsetY = shadowShift?.second ?: 0f
            val growthX = ((right - left) - (fill.right - fill.left)).toFloat()
            val growthY = ((bottom - top) - (fill.bottom - fill.top)).toFloat()
            val spread = (max(growthX, growthY) / 2f)
                .coerceIn(0f, max(1f, metrics.strokeWidthPx * 2.5f))
            ShadowStyle(
                offsetX = offsetX,
                offsetY = offsetY,
                spreadPx = spread,
                argb = Colors.opaque((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt()),
            )
        }
        // A gradient splits the ink into bands, one per shade, and every band lies inside the
        // letters; the inks that wrap them or that are a shadow are not the fill and would read as
        // a gradient that is not there. An anti-aliased edge is a blend of the ink and the paper
        // and says nothing about either.
        val family = clusters.indices.filter { index ->
            index != ringIndex && index != secondIndex && index !in shadowShades &&
                (index == fillIndex || (clusters[index].count >= total * FAMILY_MIN_SHARE && !wraps(clusters[index], fill)))
        }
        val gradient = measureGradient(
            samples.filter { sample ->
                !sample.edge && family.any { Colors.distance(sample.argb, clusters[it].argb) < DISTINCT_INK }
            },
            fill.argb,
        )
        // How thick the source's ring is, read from how deep into the strokes its own pixels reach:
        // a ring two pixels wide leaves its pixels at depths one and two, and the fill takes over
        // at three, so the deepest its ink goes is its width.
        val outlineWidth = (ring?.depth ?: 0).coerceIn(0, MAX_OUTLINE_PX).toFloat()
        return LetteringStyle(
            ink = fill.core,
            outline = ring?.core ?: 0,
            secondOutline = clusters.getOrNull(secondIndex)?.argb ?: 0,
            outlineShare = if (ring == null) 0f else ring.count.toFloat() / total,
            outlineWidthPx = outlineWidth,
            gradient = gradient,
            shadow = shadow,
        )
    }

    /**
     * Share of an ink's pixels that are close to the fill's own colour. A shade of a gradient is
     * the same ink a little lighter or darker; the ink a shadow is drawn in is a different one.
     */
    private fun shareNearFill(samples: List<Sample>, cast: InkCluster, fill: Int): Float {
        var checked = 0
        var near = 0
        for (sample in samples) {
            if (Colors.distance(sample.argb, cast.argb) >= DISTINCT_INK) continue
            checked++
            if (Colors.distance(sample.argb, fill) < SHADOW_SHADE_SPAN) near++
        }
        return if (checked == 0) 1f else near.toFloat() / checked
    }


    /**
     * The fill a ring encloses, when the ink measured is the ring around it rather than lettering.
     *
     * Only the inks an eraser has to remove are measured, so a fill close to the bubble's own
     * colour is never among them: cream lettering in a brown ring is one brown band. A ring is a
     * thin band that closes around a large, flat area of another colour; the gaps between ordinary
     * letters run out to the edge of the block, and the counters of a few glyphs are all the area
     * a solid block shuts in. A lighter shade of the band's own ink — the soft edge of solid
     * lettering — is not another colour, which is what keeps a red caption on light paper intact.
     */
    private fun enclosedFill(page: ArgbImage, mask: TextMask, band: InkCluster, total: Int): Int? {
        val left = max(0, band.left)
        val top = max(0, band.top)
        val right = min(page.width, band.right)
        val bottom = min(page.height, band.bottom)
        val width = right - left
        val height = bottom - top
        val area = width.toLong() * height
        if (width < 6 || height < 6 || area <= 0L) return null
        // The band has to be a band: a solid block of lettering is mostly its own ink.
        val ink = BooleanArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val px = left + x
                val py = top + y
                if (mask.at(px - mask.left, py - mask.top) &&
                    Colors.distance(page.get(px, py), band.argb) < BAND_COLOUR_SPAN
                ) {
                    ink[y * width + x] = true
                }
            }
        }
        // Everything the band does not reach is either open to the box's edge or shut inside it.
        val outside = BooleanArray(width * height)
        val queue = ArrayDeque<Int>()
        for (x in 0 until width) {
            for (y in intArrayOf(0, height - 1)) {
                val index = y * width + x
                if (!ink[index] && !outside[index]) {
                    outside[index] = true
                    queue.addLast(index)
                }
            }
        }
        for (y in 0 until height) {
            for (x in intArrayOf(0, width - 1)) {
                val index = y * width + x
                if (!ink[index] && !outside[index]) {
                    outside[index] = true
                    queue.addLast(index)
                }
            }
        }
        while (queue.isNotEmpty()) {
            val index = queue.removeFirst()
            val x = index % width
            val y = index / width
            for (step in 0 until 4) {
                val nx = x + if (step == 0) -1 else if (step == 1) 1 else 0
                val ny = y + if (step == 2) -1 else if (step == 3) 1 else 0
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val next = ny * width + nx
                if (ink[next] || outside[next]) continue
                outside[next] = true
                queue.addLast(next)
            }
        }
        var enclosed = 0
        val buckets = HashMap<Int, LongArray>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (ink[index] || outside[index]) continue
                val argb = page.get(left + x, top + y)
                val bucket = ((Colors.red(argb) shr 4) shl 8) or ((Colors.green(argb) shr 4) shl 4) or
                    (Colors.blue(argb) shr 4)
                val sum = buckets.getOrPut(bucket) { LongArray(4) }
                sum[0] += Colors.red(argb)
                sum[1] += Colors.green(argb)
                sum[2] += Colors.blue(argb)
                sum[3] += 1
                enclosed++
            }
        }
        if (enclosed < area * ENCLOSED_MIN_SHARE) return null
        val dominant = buckets.values.maxByOrNull { it[3] } ?: return null
        if (dominant[3] < enclosed * ENCLOSED_DOMINANT_SHARE) return null
        val core = Colors.opaque(
            (dominant[0] / dominant[3]).toInt(),
            (dominant[1] / dominant[3]).toInt(),
            (dominant[2] / dominant[3]).toInt(),
        )
        // The soft edge of solid lettering is a lighter shade of the letters themselves, and reads
        // as a band around them. A core that close to its band is not a fill of another ink.
        if (Colors.distance(core, band.argb) < CORE_MIN_BAND_DISTANCE) return null
        return core
    }

    private fun TextMask.at(x: Int, y: Int): Boolean =
        x >= 0 && y >= 0 && x < width && y < height && data[y * width + x].toInt() != 0

    /**
     * The ink the letters are filled with.
     *
     * A fill occupies the interior of a stroke, so most of its pixels sit deep inside the lettering;
     * the ink drawn around it is a band along the outside and never does. Reading the deepest
     * single pixel instead made a black ring the fill of white letters — where letters are set tight
     * their rings run together into one band, and a corner of that band is as deep as the white core
     * it surrounds — so the block was measured black with no outline at all, and drawn black on
     * black. The two are compared by the depth their pixels reach on average, which is what an
     * interior and a band differ in; an ink that touches the paper is only preferred when they tie.
     */
    private fun fillIndex(clusters: List<InkCluster>, total: Int): Int {
        // A fringe of anti-aliasing is a handful of pixels of every shade around the strokes; it is
        // no one's fill, and a deep corner of it must not outvote the ink it fringes.
        val usable = clusters.indices.filter { clusters[it].count >= total * FAMILY_MIN_SHARE }
        val pool = if (usable.isEmpty()) clusters.indices.toList() else usable
        return pool.maxWithOrNull(
            compareBy({ clusters[it].depthMean }, { -clusters[it].exposedShare }, { clusters[it].count }),
        ) ?: 0
    }

    /**
     * True when an ink is the anti-aliased edge of the fill rather than an ink of its own.
     *
     * A glyph's pixels are the fill's colour, the colour of whatever is drawn around it, and the
     * blends the renderer left between the two. Those blends sit exactly on the line between the
     * fill and the ink beside it and are as numerous as the letters are long, so a cluster of them
     * can be mistaken for a thin ring. They are a mixture of the fill and a heavier ink, which no
     * real ink is.
     */
    private fun isFringe(clusters: List<InkCluster>, index: Int, fillIndex: Int): Boolean {
        val candidate = clusters[index]
        val fill = clusters[fillIndex]
        return clusters.indices.any { other ->
            other != index && other != fillIndex &&
                clusters[other].count > candidate.count &&
                wraps(clusters[other], fill) &&
                Colors.isOnColorAxis(
                    candidate.argb,
                    fill.argb,
                    clusters[other].argb,
                    residualLimit = 40f,
                    minBlend = 0.2f,
                )
        }
    }

    /**
     * How many pixels of each ink sit directly against pixels of [fill]. An outline hugs the
     * strokes along their whole length; a shadow only reaches past them.
     */
    private fun hugging(
        clusters: List<InkCluster>,
        samples: List<Sample>,
        page: ArgbImage,
        paper: Int,
        fill: Int,
    ): IntArray {
        val hugging = IntArray(clusters.size)
        for (sample in samples) {
            if (Colors.distance(sample.argb, fill) < DISTINCT_INK) continue
            val own = clusterOf(sample.argb, clusters)
            if (own < 0) continue
            val touches = (sample.x > 0 && nearFillAt(page, paper, fill, sample.x - 1, sample.y)) ||
                (sample.x + 1 < page.width && nearFillAt(page, paper, fill, sample.x + 1, sample.y)) ||
                (sample.y > 0 && nearFillAt(page, paper, fill, sample.x, sample.y - 1)) ||
                (sample.y + 1 < page.height && nearFillAt(page, paper, fill, sample.x, sample.y + 1))
            if (touches) hugging[own]++
        }
        return hugging
    }

    private fun clusterOf(argb: Int, clusters: List<InkCluster>): Int {
        var best = -1
        var bestDistance = DISTINCT_INK
        for (index in clusters.indices) {
            val distance = Colors.distance(argb, clusters[index].argb)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }

    private fun nearFillAt(page: ArgbImage, paper: Int, fill: Int, x: Int, y: Int): Boolean {
        val colour = page.get(x, y)
        if (Colors.distance(colour, paper) < INK_FROM_PAPER) return false
        return Colors.distance(colour, fill) < DISTINCT_INK
    }

    /** True when an ink sits close enough to the letters to be their shadow rather than a neighbour. */
    private fun withinShadowReach(shift: Pair<Float, Float>, metrics: InkMetrics): Boolean {
        if (metrics.strokeWidthPx <= 0f) return true
        val reach = hypot(shift.first.toDouble(), shift.second.toDouble()).toFloat()
        return reach <= metrics.strokeWidthPx * SHADOW_MAX_OFFSET_STROKES
    }

    /**
     * How far an ink reaches past the fill on each side, which is where a shadow shows: the part
     * of it the letters cover cannot be seen, so the visible overhang is what places it.
     */
    private fun shadowShift(cast: InkCluster, fill: InkCluster): Pair<Float, Float> {
        val right = max(0, cast.right - fill.right)
        val left = max(0, fill.left - cast.left)
        val bottom = max(0, cast.bottom - fill.bottom)
        val top = max(0, fill.top - cast.top)
        return (right - left).toFloat() to (bottom - top).toFloat()
    }

    /** True when two inks sit over roughly the same area, which is what a shadow does. */
    private fun overlaps(a: InkCluster, b: InkCluster): Boolean {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return false
        val shared = (right - left).toLong() * (bottom - top)
        val area = (b.right - b.left).toLong() * (b.bottom - b.top)
        return shared * 2 >= area
    }

    /** True when [outer] reaches past [inner] on every side, which is what an outline does. */
    private fun wraps(outer: InkCluster, inner: InkCluster): Boolean =
        outer.left <= inner.left && outer.top <= inner.top &&
            outer.right >= inner.right && outer.bottom >= inner.bottom

    /**
     * One coloured ink of the lettering: how much of it there is, where it sits, and how much of
     * it is exposed at the edge of the strokes.
     */
    private class InkCluster(
        val argb: Int,
        /**
         * The colour of the ink's own pixels, without the soft edge the renderer left around them.
         *
         * A cluster gathers the core and the fringe because they lie within [DISTINCT_INK] of each
         * other, and the mean of the two is lighter than either: a two-pixel stroke measured
         * #646971 where the page drew it #51565F. The fill a reader sees is the core.
         */
        val core: Int,
        val count: Int,
        val centroidX: Float,
        val centroidY: Float,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        /** How far inside the strokes this ink reaches, which tells a fill from what wraps it. */
        val depth: Int,
        /** Depth its pixels reach on average: the interior of a stroke reads higher than a band. */
        val depthMean: Float,
        /**
         * Share of its pixels that sit against the paper: an ink drawn around the letters is
         * exposed along its outside, while the fill it surrounds is not exposed at all.
         */
        val exposedShare: Float,
    )

    private data class Sample(val x: Int, val y: Int, val argb: Int, val edge: Boolean, val depth: Int)

    /**
     * Lettering pixels with their colour. The mask can be generous — it is built to cover
     * everything the eraser has to remove, paper included — so a mask pixel that still has the
     * paper's colour is not lettering. Interiors are taken from what is left: an anti-aliased
     * edge is only ever a blend of the ink and the paper, and reading a blend as ink would turn
     * a flat, thin stroke into a gradient.
     */
    private fun collect(page: ArgbImage, mask: TextMask, area: RectI?): List<Sample> {
        val paper = mask.backgroundArgb
        val width = mask.width
        val height = mask.height
        if (width == 0 || height == 0) return emptyList()
        // The mask is built to cover everything the eraser has to remove and reaches well past the
        // letters, where the artwork behind the bubble is not lettering at all.
        val reach = if (area == null) null else area.expanded(STYLE_AREA_MARGIN)
        val lettering = BooleanArray(width * height)
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!mask.at(x, y)) continue
                val px = mask.left + x
                val py = mask.top + y
                if (px !in 0 until page.width || py !in 0 until page.height) continue
                if (reach != null && !reach.contains(px, py)) continue
                if (Colors.distance(page.get(px, py), paper) < INK_FROM_PAPER) continue
                lettering[y * width + x] = true
                count++
            }
        }
        if (count == 0) return emptyList()
        // How deep inside the strokes each pixel sits. The ink a shape is filled with reaches
        // further from its outside than any outline or shadow drawn around it.
        val depth = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!lettering[index]) continue
                val up = if (y == 0 || !lettering[index - width]) 0 else depth[index - width]
                val left = if (x == 0 || !lettering[index - 1]) 0 else depth[index - 1]
                depth[index] = 1 + min(up, left)
            }
        }
        for (y in height - 1 downTo 0) {
            for (x in width - 1 downTo 0) {
                val index = y * width + x
                if (!lettering[index]) continue
                val down = if (y == height - 1 || !lettering[index + width]) 0 else depth[index + width]
                val right = if (x == width - 1 || !lettering[index + 1]) 0 else depth[index + 1]
                depth[index] = min(depth[index], 1 + min(down, right))
            }
        }
        val stride = max(1, count / MAX_INK_SAMPLES)
        val samples = ArrayList<Sample>(min(count, MAX_INK_SAMPLES))
        var seen = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!lettering[y * width + x]) continue
                if (seen++ % stride != 0) continue
                val px = mask.left + x
                val py = mask.top + y
                val edge = depth[y * width + x] <= 1 ||
                    !lettering[y * width + x - 1] || !lettering[y * width + x + 1] ||
                    !lettering[(y - 1) * width + x] || !lettering[(y + 1) * width + x]
                samples += Sample(px, py, page.get(px, py), edge, depth[y * width + x])
            }
        }
        return samples
    }

    /**
     * Splits the lettering into its inks, largest first. Pixels are bucketed by quantised colour
     * and buckets within [DISTINCT_INK] of each other are the same ink, so compression noise
     * inside one ink does not read as several.
     */
    private fun cluster(samples: List<Sample>, paper: Int): List<InkCluster> {
        val merged = ArrayList<Pair<Int, MutableList<Sample>>>(8)
        val buckets = HashMap<Int, MutableList<Sample>>()
        for (sample in samples) {
            buckets.getOrPut(quantize(sample.argb)) { ArrayList() } += sample
        }
        for (group in buckets.values) {
            val mean = meanOf(group)
            val index = merged.indexOfFirst { Colors.distance(it.first, mean) < DISTINCT_INK }
            if (index < 0) {
                merged += mean to group
            } else {
                val grown = merged[index].second.apply { addAll(group) }
                merged[index] = meanOf(grown) to grown
            }
        }
        return merged
            .sortedByDescending { it.second.size }
            .map { (argb, group) ->
                var sumX = 0L
                var sumY = 0L
                var sumDepth = 0L
                var exposed = 0
                var left = Int.MAX_VALUE
                var top = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                var bottom = Int.MIN_VALUE
                var deepest = 0
                for (sample in group) {
                    sumX += sample.x
                    sumY += sample.y
                    sumDepth += sample.depth
                    if (sample.edge) exposed++
                    if (sample.x < left) left = sample.x
                    if (sample.y < top) top = sample.y
                    if (sample.x > right) right = sample.x
                    if (sample.y > bottom) bottom = sample.y
                    if (sample.depth > deepest) deepest = sample.depth
                }
                InkCluster(
                    argb = argb,
                    core = coreOf(group, paper),
                    count = group.size,
                    centroidX = sumX.toFloat() / group.size,
                    centroidY = sumY.toFloat() / group.size,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    depth = deepest,
                    depthMean = sumDepth.toFloat() / group.size,
                    exposedShare = exposed.toFloat() / group.size,
                )
            }
    }

    /**
     * The colour of a cluster's own ink: the mean of the fifth of its pixels furthest from the paper.
     *
     * A glyph is drawn in one ink and the renderer leaves blends of that ink and the paper around
     * it; those blends sit inside [DISTINCT_INK] of the ink, so they join its cluster, and the mean
     * of the lot reads lighter than the ink ever is. The pixels furthest from the paper are the ones
     * the artist actually laid down.
     */
    private fun coreOf(group: List<Sample>, paper: Int): Int {
        if (group.isEmpty()) return 0
        val ordered = group.sortedByDescending { Colors.distance(it.argb, paper) }
        val take = max(1, ordered.size / CORE_SAMPLE_DIVISOR)
        return meanOf(ordered.subList(0, take))
    }

    private fun meanOf(group: List<Sample>): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        for (sample in group) {
            r += Colors.red(sample.argb)
            g += Colors.green(sample.argb)
            b += Colors.blue(sample.argb)
        }
        return Colors.opaque((r / group.size).toInt(), (g / group.size).toInt(), (b / group.size).toInt())
    }

    /** Coarse buckets, so one ink is a handful of entries rather than a million colours. */
    private fun quantize(argb: Int): Int {
        val r = Colors.red(argb) shr 4
        val g = Colors.green(argb) shr 4
        val b = Colors.blue(argb) shr 4
        return (r shl 8) or (g shl 4) or b
    }

    /**
     * A gradient across the lettering, or null when the ink is one colour.
     *
     * Two axes are tried — down the block, and across it — because webtoon lettering runs its
     * gradients both ways. The winner has to change more along its axis than off it, otherwise
     * what looks like a gradient is just two inks on one line.
     */
    private fun measureGradient(samples: List<Sample>, fill: Int): InkGradient? {
        if (samples.size < 120) return null
        val minX = samples.minOf { it.x }
        val maxX = samples.maxOf { it.x }
        val minY = samples.minOf { it.y }
        val maxY = samples.maxOf { it.y }
        val spanX = (maxX - minX).coerceAtLeast(1)
        val spanY = (maxY - minY).coerceAtLeast(1)
        if (spanX < 12 && spanY < 12) return null

        data class Fit(val dx: Float, val dy: Float, val profile: List<Int?>, val noise: Float)

        fun fit(dx: Float, dy: Float): Fit {
            val count = IntArray(AXIS_BINS)
            val sumR = LongArray(AXIS_BINS)
            val sumG = LongArray(AXIS_BINS)
            val sumB = LongArray(AXIS_BINS)
            for (sample in samples) {
                val nx = (sample.x - minX).toFloat() / spanX
                val ny = (sample.y - minY).toFloat() / spanY
                val t = (nx * dx + ny * dy).coerceIn(0f, 0.999f)
                val bin = (t * AXIS_BINS).toInt()
                count[bin]++
                sumR[bin] += Colors.red(sample.argb)
                sumG[bin] += Colors.green(sample.argb)
                sumB[bin] += Colors.blue(sample.argb)
            }
            val profile = ArrayList<Int?>(AXIS_BINS)
            for (bin in 0 until AXIS_BINS) {
                profile += if (count[bin] == 0) {
                    null
                } else {
                    Colors.opaque(
                        (sumR[bin] / count[bin]).toInt(),
                        (sumG[bin] / count[bin]).toInt(),
                        (sumB[bin] / count[bin]).toInt(),
                    )
                }
            }
            var noise = 0.0
            var measured = 0
            for (sample in samples) {
                val nx = (sample.x - minX).toFloat() / spanX
                val ny = (sample.y - minY).toFloat() / spanY
                val t = (nx * dx + ny * dy).coerceIn(0f, 0.999f)
                val bin = (t * AXIS_BINS).toInt()
                val mean = profile[bin] ?: continue
                noise += Colors.distance(sample.argb, mean)
                measured++
            }
            return Fit(dx, dy, profile, if (measured == 0) 0f else (noise / measured).toFloat())
        }

        val candidates = listOf(
            fit(1f, 0f),
            fit(0f, 1f),
            fit(0.7071f, 0.7071f),
            fit(0.7071f, -0.7071f),
        )
        var best: Fit? = null
        var bestSpread = 0f
        for (candidate in candidates) {
            val present = candidate.profile.filterNotNull()
            if (present.size < 3) continue
            val spread = present.zipWithNext { a, b -> Colors.distance(a, b) }.sum()
            if (spread > bestSpread) {
                bestSpread = spread
                best = candidate
            }
        }
        val winner = best ?: return null
        val coloured = Colors.chroma(fill) >= COLOURED_FILL_CHROMA
        val minSpread = if (coloured) COLOURED_GRADIENT_SPREAD else GRADIENT_SPREAD
        val noiseRatio = if (coloured) COLOURED_GRADIENT_NOISE_RATIO else GRADIENT_NOISE_RATIO
        if (bestSpread < minSpread || bestSpread < winner.noise * noiseRatio) return null
        val profile = winner.profile.filterNotNull()
        if (profile.size < 3) return null
        val start = profile.first()
        val end = profile.last()
        val middle = profile[profile.size / 2]
        val linR = (Colors.red(start) + Colors.red(end)) / 2
        val linG = (Colors.green(start) + Colors.green(end)) / 2
        val linB = (Colors.blue(start) + Colors.blue(end)) / 2
        val curve = Colors.distance(middle, Colors.opaque(linR, linG, linB))
        val stops = if (curve >= 25f) {
            listOf(InkStop(0f, start), InkStop(0.5f, middle), InkStop(1f, end))
        } else {
            listOf(InkStop(0f, start), InkStop(1f, end))
        }
        // The ends have to differ from each other, not just wander: binned noise can sum to a
        // spread while both ends of the axis stay the same colour.
        val minEnds = if (coloured) COLOURED_GRADIENT_ENDS else GRADIENT_ENDS
        if (Colors.distance(start, end) < minEnds) return null
        if (Colors.distance(start, fill) < 8f && Colors.distance(end, fill) < 8f) return null
        return InkGradient(winner.dx, winner.dy, stops)
    }

    /** The box a gradient should span for one block: the block's own cap band. */
    fun gradientAxis(gradient: InkGradient, layout: TextLayout, lineLeft: Float, lineWidth: Float, lineBaseline: Float): GradientAxis {
        val lineTop = lineBaseline - layout.capHeightPx
        return if (gradient.isVertical) {
            val lastIndex = (layout.lines.size - 1).coerceAtLeast(0)
            val top = layout.baselineFor(0) - layout.capHeightPx
            val bottom = layout.baselineFor(lastIndex)
            gradient.axisFor(layout.box.left.toFloat(), top, layout.box.right.toFloat(), bottom)
        } else {
            gradient.axisFor(lineLeft, lineTop, lineLeft + lineWidth, lineBaseline)
        }
    }

    /** Mean colour of a measured style, for contrast checks and the report. */
    fun meanArgb(style: LetteringStyle?, fallback: Int): Int {
        val gradient = style?.gradient
        if (gradient != null) return gradient.meanArgb
        val ink = style?.ink ?: 0
        return if (ink != 0) ink else fallback
    }

    /**
     * The outline of [style] worth drawing on [background]: the source's own, when it is a border
     * the eye can follow — a different colour from the ink and visible on the paper.
     *
     * Zero means "draw no ring". A source outline the same colour as its ink is not a design, it is
     * the artist's own thickening; drawn again around a cleaner typeface it only fattens the
     * letters, which is exactly the block the reader calls too heavy. An outline the colour of the
     * paper is invisible, and drawing one there steals the counters of small letters for nothing.
     */
    fun usableOutline(style: LetteringStyle?, background: Int): Int {
        val outline = style?.outline ?: return 0
        if (outline == 0) return 0
        val ink = style.gradient?.meanArgb ?: style.ink
        if (ink != 0 && Colors.contrastRatio(outline, ink) < OUTLINE_TO_INK_RATIO) return 0
        if (Colors.contrastRatio(outline, background) < OUTLINE_TO_PAPER_RATIO) return 0
        return outline
    }

    /**
     * True when a measured style can be read on [background]: the ink stands out from the paper on
     * its own, or the source's own outline still separates it from the paper. The second answer is
     * why gold lettering on pale paper survives — it reads because of the line around it.
     */
    fun isLegible(style: LetteringStyle, background: Int): Boolean {
        val gradient = style.gradient
        val inks = gradient?.stops?.map { it.argb } ?: listOfNotNull(style.ink.takeIf { it != 0 })
        if (inks.isEmpty()) return false
        if (inks.all { Colors.contrastRatio(it, background) >= LEGIBLE_INK_RATIO }) return true
        val mean = gradient?.meanArgb ?: inks.first()
        if (Colors.contrastRatio(mean, background) < CARRIED_INK_RATIO) return false
        return usableOutline(style, background) != 0
    }

    /** Region area the style was measured over, for reports. */
    fun measuredArea(mask: TextMask): RectI = RectI(mask.left, mask.top, mask.right, mask.bottom)
}
