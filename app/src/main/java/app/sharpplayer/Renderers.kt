@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.sharpplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import androidx.media3.exoplayer.video.VideoRendererEventListener
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer

/**
 * MediaCodec video that can redraw a paused frame, with FFmpeg behind it for audio and video the phone
 * cannot decode. [software] uses Android's own software video decoders, which still allow sharpening
 * (FFmpeg video does not).
 */
class Renderers(
    context: Context, private val software: Boolean, private val subtitleDelayMs: () -> Long,
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        if (software) setMediaCodecSelector { mime, secure, tunneling ->
            MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                .filter { !MimeTypes.isVideo(mime) || it.softwareOnly }
        }
    }

    override fun buildTextRenderers(
        context: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>,
    ) {
        out += DelayedRenderer(RawAssRenderer(output, outputLooper), subtitleDelayMs) // first: TextRenderer claims ASS too
        out += DelayedRenderer(TextRenderer(output, outputLooper), subtitleDelayMs)
    }

    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
    ) {
        out += RedrawableRenderer(
            MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(codecAdapterFactory)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
        )
        out += FfmpegVideoRenderer(
            allowedVideoJoiningTimeMs, eventHandler, eventListener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
        )
    }

    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
        eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
    ) {
        super.buildAudioRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            audioSink, eventHandler, eventListener, out,
        )
        out += FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
    }
}

/** Shows subtitles later (positive delay) or earlier (negative). */
private class DelayedRenderer(renderer: Renderer, private val delayMs: () -> Long) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
        super.render(positionUs - delayMs() * 1000, elapsedRealtimeUs)

    // Delayed subtitles must not hold up the end of the video. Audio and video decide that.
    override fun isEnded() = delayMs() > 0 || super.isEnded()
}

private class RedrawableRenderer(builder: Builder) : MediaCodecVideoRenderer(builder) {
    override fun createPlaybackVideoGraphWrapper(
        context: Context, videoFrameReleaseControl: VideoFrameReleaseControl,
    ): PlaybackVideoGraphWrapper = PlaybackVideoGraphWrapper.Builder(context, videoFrameReleaseControl)
        // Same as Media3's own default. Without it startRendering() is a no-op and only late frames
        // are shown: the video freezes on any device fast enough to be on time.
        .setEnablePlaylistMode(true)
        .setClock(clock)
        .setEnableReplayableCache(true) // needed by VideoFrameProcessor.REDRAW
        .build()
}
