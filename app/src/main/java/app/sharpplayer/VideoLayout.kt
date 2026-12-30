package app.sharpplayer

import android.content.Context
import android.view.SurfaceView
import android.view.ViewGroup
import kotlin.math.roundToInt

enum class Aspect(val label: String) {
    FIT("Fit"), CROP("Crop"), STRETCH("Stretch"), ORIGINAL("100%"); // saved by position: add new ones at the end

    val next get() = entries[(ordinal + 1) % entries.size]
}

/** Centres the video surface at the size implied by the aspect mode; CROP overflows and is clipped, and so can ORIGINAL. */
class VideoLayout(context: Context) : ViewGroup(context) {
    val surface = SurfaceView(context).also(::addView)
    var onSize: (Int, Int) -> Unit = { _, _ -> }
    var videoRatio = 0f
        set(v) { if (field != v) { field = v; requestLayout() } }
    /** The whole frame in its own pixels, for ORIGINAL. */
    var videoSize = 0 to 0
        set(v) { if (field != v) { field = v; requestLayout() } }
    var crop = Crop.NONE
        set(v) { if (field != v) { field = v; requestLayout() } }
    var aspect = Aspect.FIT
        set(v) { if (field != v) { field = v; requestLayout() } }

    private fun target(w: Int, h: Int): Pair<Int, Int> {
        val r = videoRatio * crop.width / crop.height
        if (r <= 0f || aspect == Aspect.STRETCH || w == 0 || h == 0) return w to h
        val limitByWidth = (r > w.toFloat() / h) != (aspect == Aspect.CROP)
        return if (limitByWidth) w to (w / r).roundToInt() else (h * r).roundToInt() to h
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w, h)
        if (aspect == Aspect.ORIGINAL && videoSize.first > 0) {
            surface.measure(
                MeasureSpec.makeMeasureSpec(videoSize.first, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(videoSize.second, MeasureSpec.EXACTLY),
            )
            return
        }
        // The picture gets the target size. Any black bars around it end up outside, or black on black.
        val (cw, ch) = target(w, h)
        surface.measure(
            MeasureSpec.makeMeasureSpec((cw / crop.width).roundToInt(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((ch / crop.height).roundToInt(), MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = surface.measuredWidth
        val ch = surface.measuredHeight
        val x = ((r - l) / 2f - cw * (crop.left + crop.right) / 2).roundToInt()
        val y = ((b - t) / 2f - ch * (crop.top + crop.bottom) / 2).roundToInt()
        surface.layout(x, y, x + cw, y + ch)
        if (changed) post { onSize(r - l, b - t) }
    }
}
