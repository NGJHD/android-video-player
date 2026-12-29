package app.sharpplayer

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.roundToInt

/** The part of the frame that holds the picture, as fractions. The rest is black bars. */
data class Crop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    override fun toString() = "$left,$top,$right,$bottom"

    companion object {
        val NONE = Crop(0f, 0f, 1f, 1f)

        fun parse(s: String?): Crop? =
            s?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.let { Crop(it[0], it[1], it[2], it[3]) }
    }
}

/** Size of the whole frame on screen, when the picture inside it (without bars) fits the box. */
fun frameSize(frameRatio: Float, boxWidth: Int, boxHeight: Int, crop: Crop): Pair<Int, Int> {
    val (w, h) = fit(frameRatio * crop.width / crop.height, boxWidth, boxHeight)
    return (w / crop.width).roundToInt() to (h / crop.height).roundToInt()
}

/**
 * One fixed crop for the whole video, from frames spread evenly over it. Only what is pure black in every one
 * of them is a bar, so night scenes and films that change shape halfway are safe. Stops as soon as it is clear
 * that there are no bars. Null if the video could not be judged.
 */
fun findBars(context: Context, uri: Uri): Crop? {
    MediaMetadataRetriever().use { r ->
        r.setDataSource(context, uri)
        val length = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
        var left = 1f
        var top = 1f
        var right = 0f
        var bottom = 0f
        var used = 0
        for (i in 0 until SAMPLES) {
            val at = length * 1000 * (2 * i + 1) / (2 * SAMPLES)
            val frame = r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640) ?: continue
            val c = content(frame) ?: continue
            used++
            left = minOf(left, c.left)
            top = minOf(top, c.top)
            right = maxOf(right, c.right)
            bottom = maxOf(bottom, c.bottom)
            if (left == 0f && top == 0f && right == 1f && bottom == 1f) return Crop.NONE
        }
        if (used < 3 || right - left < 0.3f || bottom - top < 0.3f) return if (used == 0) null else Crop.NONE
        return Crop(left, top, right, bottom)
    }
}

private const val SAMPLES = 40
private const val BLACK = 6 // of 255. Bars are pure black: this only allows for compression noise, not dark grey

/** Null for a frame that is too dark to tell. */
private fun content(frame: Bitmap): Crop? {
    val w = frame.width
    val h = frame.height
    val pixels = IntArray(w * h)
    val readable = if (frame.config == Bitmap.Config.HARDWARE) frame.copy(Bitmap.Config.ARGB_8888, false) else frame
    readable.getPixels(pixels, 0, w, 0, 0, w, h)
    fun lit(x: Int, y: Int): Boolean {
        val p = pixels[y * w + x]
        return (p shr 16 and 255) * 54 + (p shr 8 and 255) * 183 + (p and 255) * 19 > BLACK * 256
    }
    // A line belongs to the picture when more than 2% of it is not black. Less is noise.
    fun row(y: Int) = (0 until w).count { lit(it, y) } > w / 50
    fun column(x: Int) = (0 until h).count { lit(x, it) } > h / 50
    val top = (0 until h).firstOrNull(::row) ?: return null
    val bottom = (0 until h).last(::row)
    val left = (0 until w).firstOrNull(::column) ?: return null
    val right = (0 until w).last(::column)
    // Thinner than about 1% is not a bar. Otherwise cut one pixel more, to lose the blurred edge.
    fun near(px: Int, size: Int) = if (px <= size / 100) 0f else (px + 1f) / size
    return Crop(near(left, w), near(top, h), 1f - near(w - 1 - right, w), 1f - near(h - 1 - bottom, h))
}
