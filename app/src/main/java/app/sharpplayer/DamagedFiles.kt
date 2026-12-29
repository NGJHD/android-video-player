@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.sharpplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.text.TextOutput
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegMediaSourceFactory
import java.io.IOException

/** Errors where FFmpeg's more forgiving file reader is worth a try. */
fun PlaybackException.isFileProblem() = errorCode in setOf(
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, // e.g. cut short, so its index points past the end
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
)

fun ffmpegSource(context: Context, item: MediaItem): MediaSource =
    FfmpegMediaSourceFactory { EndTolerantSource(DefaultDataSource.Factory(context).createDataSource()) }.createMediaSource(item)

/** Seeking past the end of the file gives "end of file" instead of an error, as FFmpeg expects. */
private class EndTolerantSource(private val source: DataSource) : DataSource by source {
    private var pastEnd = false

    override fun open(dataSpec: DataSpec): Long {
        pastEnd = false
        return try { source.open(dataSpec) } catch (e: IOException) {
            if (!DataSourceException.isCausedByPositionOutOfRange(e)) throw e
            pastEnd = true
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        if (pastEnd) C.RESULT_END_OF_INPUT else source.read(buffer, offset, length)

    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
}

/**
 * FFmpeg's reader hands over styled (ASS) subtitles as raw lines, which Media3 cannot take. This shows them as
 * plain text. Sample: "Dialogue: 0:00:00.00,length,order,layer,style,name,left,right,vertical,effect,text".
 */
class RawAssRenderer(private val output: TextOutput, looper: Looper) : BaseRenderer(C.TRACK_TYPE_TEXT) {
    private class Line(val fromUs: Long, val toUs: Long, val text: String)

    private val handler = Handler(looper)
    private val holder = FormatHolder()
    private val input = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private val lines = ArrayList<Line>()
    private var ended = false
    private var shown = emptyList<String>()

    override fun getName() = "RawAssRenderer"
    override fun isReady() = true
    override fun isEnded() = true // subtitles never hold up the end
    override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
        when {
            format.sampleMimeType == MimeTypes.TEXT_SSA -> C.FORMAT_HANDLED
            MimeTypes.isText(format.sampleMimeType) -> C.FORMAT_UNSUPPORTED_SUBTYPE
            else -> C.FORMAT_UNSUPPORTED_TYPE
        },
    )

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) = clear()
    override fun onDisabled() = clear()

    private fun clear() {
        lines.clear()
        ended = false
        show(emptyList(), 0)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        for (i in 0 until 50) { // bounded work per call
            if (ended || (lines.lastOrNull()?.fromUs ?: Long.MIN_VALUE) > positionUs + 5_000_000) break
            input.clear()
            val result = readSource(holder, input, 0)
            if (result == C.RESULT_NOTHING_READ) break
            if (result == C.RESULT_FORMAT_READ) continue
            if (input.isEndOfStream) { ended = true; break }
            input.flip()
            val bytes = ByteArray(input.data!!.remaining()).also { input.data!!.get(it) }
            parse(input.timeUs, String(bytes, Charsets.UTF_8))?.let { lines += it }
        }
        lines.removeAll { it.toUs <= positionUs }
        show(lines.filter { it.fromUs <= positionUs }.map { it.text }, positionUs)
    }

    private fun parse(timeUs: Long, sample: String): Line? {
        val f = sample.substringAfter("Dialogue: ").split(',', limit = 11)
        if (f.size < 11) return null
        val (h, m, s) = f[1].split(':').takeIf { it.size == 3 } ?: return null
        val length = ((h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (s.toDoubleOrNull() ?: 0.0)) * 1_000_000
        val text = f[10].replace(Regex("\\{[^}]*\\}"), "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").trim()
        return if (text.isEmpty()) null else Line(timeUs, timeUs + length.toLong(), text)
    }

    private fun show(text: List<String>, positionUs: Long) {
        if (text == shown) return
        shown = text
        val cues = if (text.isEmpty()) emptyList() else listOf(Cue.Builder().setText(text.joinToString("\n")).build())
        handler.post { output.onCues(CueGroup(cues, positionUs)) }
    }
}
