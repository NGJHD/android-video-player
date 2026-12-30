@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.sharpplayer

import android.graphics.Matrix
import android.opengl.GLES20
import androidx.media3.common.Effect
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.MatrixTransformation
import kotlin.math.roundToInt

/** Written by the UI thread, read by the GL thread on every frame, so sliders act live. */
class SharpenParams {
    @Volatile var enabled = true // the switch; the amounts are kept while it is off
    @Volatile var unsharp = 0f // 0..1
    @Volatile var cas = 0f // 0..1
    @Volatile var bypass = false // hold-to-compare
    @Volatile var boxWidth = 0 // the player area on screen
    @Volatile var boxHeight = 0
    @Volatile var crop = Crop.NONE
    @Volatile var original = false // 100%: keep the video's own size
    @Volatile var radius = 0.07f // 0..1, see [autoRadius]
    @Volatile var strength = 0.5f // 0..1, see [autoStrength]
    @Volatile var scale = 1f // screen size / video size, set by the first GL step
    val active get() = enabled && (unsharp > 0f || cas > 0f)
}

/** Largest size with this aspect ratio that fits the box. */
fun fit(ratio: Float, w: Int, h: Int): Pair<Int, Int> =
    if (ratio > w.toFloat() / h) w to (w / ratio).roundToInt() else (h * ratio).roundToInt() to h

fun sharpenEffects(params: SharpenParams): List<Effect> =
    listOf(FitToScreen(params), GlEffect { _, hdr -> SharpenProgram(params, hdr) })

/** Scales to the on-screen size before sharpening. Nothing to scale at 100%. */
private class FitToScreen(private val params: SharpenParams) : MatrixTransformation {
    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (params.original) params.scale = 1f
        if (params.original || params.boxWidth <= 0 || params.boxHeight <= 0) return Size(inputWidth, inputHeight)
        val (w, h) = frameSize(inputWidth.toFloat() / inputHeight, params.boxWidth, params.boxHeight, params.crop)
        params.scale = w / inputWidth.toFloat()
        return Size(w, h)
    }

    override fun getMatrix(presentationTimeUs: Long) = Matrix()
}

/**
 * Radius in screen pixels: grows with the enlargement, as fast as [strength] (0..1) says. At 1:1 it is always 1.
 * Below [ENLARGED] the setting makes no visible difference.
 */
fun autoRadius(scale: Float, strength: Float) = (1f + (scale - 1f).coerceAtLeast(0f) * 4f * strength).coerceAtMost(8f)

/** What the unsharp and CAS amounts are multiplied by. 1 at 1:1, so those sliders always mean the same as at 1080p. */
fun autoStrength(scale: Float, strength: Float) = 1f + (scale - 1f).coerceAtLeast(0f) * 3f * strength

const val ENLARGED = 1.1f

/** Unsharp mask and CAS, each computed from the original pixels and added together. */
private class SharpenProgram(private val params: SharpenParams, private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
    private val program = GlProgram(VERTEX, SHARPEN).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val scale = params.scale.coerceAtLeast(1f)
        val radius = autoRadius(scale, params.radius)
        val gain = autoStrength(scale, params.strength)
        val on = params.enabled && !params.bypass
        program.use()
        program.setSamplerTexIdUniform("uTex", inputTexId, 0)
        program.setFloatsUniform("uTexel", floatArrayOf(radius / width, radius / height))
        // Beyond one video pixel, also sample halfway, so that nothing in between is skipped.
        program.setFloatUniform("uHalfway", (radius / scale - 1f).coerceIn(0f, 1f) * 0.5f)
        program.setFloatUniform("uUnsharp", if (on) params.unsharp * 6f * gain else 0f)
        program.setFloatUniform("uCas", if (on) params.cas else 0f)
        program.setFloatUniform("uCasGain", gain)
        program.setFloatUniform("uMax", if (hdr) 64f else 1f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        super.release()
        program.delete()
    }

}

private const val VERTEX = """
attribute vec4 aPosition;
varying vec2 vUv;
void main() {
  gl_Position = aPosition;
  vUv = aPosition.xy * 0.5 + 0.5;
}"""

private const val SHARPEN = """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uTexel;
uniform float uUnsharp;
uniform float uCas;
uniform float uCasGain;
uniform float uHalfway;
uniform float uMax;
varying vec2 vUv;
vec3 at(float x, float y) {
  vec2 d = vec2(x, y) * uTexel;
  vec3 far = texture2D(uTex, vUv + d).rgb;
  return uHalfway > 0.0 ? mix(far, texture2D(uTex, vUv + d * 0.5).rgb, uHalfway) : far;
}
void main() {
  vec4 src = texture2D(uTex, vUv);
  vec3 e = src.rgb;
  vec3 b = at(0.0, -1.0), d = at(-1.0, 0.0), f = at(1.0, 0.0), h = at(0.0, 1.0);
  vec3 a = at(-1.0, -1.0), c = at(1.0, -1.0), g = at(-1.0, 1.0), i = at(1.0, 1.0);

  // Unsharp mask on luma only, so it cannot create coloured fringes.
  vec3 blur = (e * 4.0 + (b + d + f + h) * 2.0 + a + c + g + i) / 16.0;
  vec3 delta = vec3(dot(e - blur, vec3(0.2126, 0.7152, 0.0722)) * uUnsharp);

  // AMD FidelityFX CAS (sharpen only). Upstream's weight runs 1/8..1/5; here it runs
  // 0..1/5 so that 0% is really off, and the result is then boosted up to 3x beyond AMD's maximum.
  vec3 mn = min(min(min(d, e), min(f, b)), h);
  vec3 mx = max(max(max(d, e), max(f, b)), h);
  mn += min(mn, min(min(a, c), min(g, i)));
  mx += max(mx, max(max(a, c), max(g, i)));
  vec3 amp = sqrt(clamp(min(mn, 2.0 - mx) / max(mx, vec3(0.0001)), 0.0, 1.0));
  vec3 w = amp * (-0.2 * uCas);
  delta += (((b + d + f + h) * w + e) / (1.0 + 4.0 * w) - e) * (1.0 + 2.0 * uCas) * uCasGain;

  gl_FragColor = vec4(clamp(e + delta, 0.0, uMax), src.a);
}"""
