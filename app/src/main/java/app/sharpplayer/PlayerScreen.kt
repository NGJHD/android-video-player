@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.sharpplayer

import android.graphics.Color as AColor
import android.media.AudioManager
import android.text.InputType
import android.util.TypedValue
import android.view.inputmethod.EditorInfo
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private enum class Panel { NONE, SHARPEN, SPEED, SUBTITLES, INFO }
/** [level] (0..1) adds a bar, on the side of the screen being dragged. [brief]: fades out by itself after a second. */
private class Hint(
    val text: String, val icon: ImageVector? = null, val level: Float? = null, val onLeft: Boolean = false, val brief: Boolean = false,
)
private val Scrim = Color(0x88000000)
private val Amber = Color(0xFFFFC107)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(a: PlayerActivity) = MaterialTheme(Colors) {
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var aspect by remember { mutableStateOf(Aspect.FIT) }
    var hint by remember { mutableStateOf<Hint?>(null) }
    var pressed by remember { mutableIntStateOf(0) } // restarts the auto-hide timer
    var panelHeight by remember { mutableIntStateOf(0) } // of a panel at the bottom
    var barHeight by remember { mutableIntStateOf(0) } // the bottom controls, taskbar included
    val short = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 500.dp
    val flash = remember { Animatable(0f) }
    val hintAlpha = remember { Animatable(1f) }
    fun close() { if (panel == Panel.SHARPEN) a.finishSharpen(); panel = Panel.NONE }

    LaunchedEffect(controls) { a.showBars(controls) }
    LaunchedEffect(controls, a.playing, panel, a.scrubbing, pressed) {
        if (controls && a.playing && panel == Panel.NONE && !a.scrubbing) { delay(4000); controls = false }
    }
    LaunchedEffect(a.shots) {
        if (a.shots > 0) { flash.animateTo(1f, tween(90)); flash.animateTo(0f, tween(550)) }
    }
    LaunchedEffect(hint) {
        hintAlpha.snapTo(1f)
        if (hint?.brief == true) { delay(1000); hintAlpha.animateTo(0f, tween(300)); hint = null }
    }
    androidx.activity.compose.BackHandler(panel != Panel.NONE) { close() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ a.layout }, Modifier.fillMaxSize()) { it.aspect = aspect }
        AndroidView({ context ->
            SubtitleView(context).apply {
                // Styled subtitles (ASS) bring their own size, relative to this view, which would override the slider.
                setApplyEmbeddedFontSizes(false)
                setBottomPaddingFraction(0f) // the margin setting does this
                setStyle(CaptionStyleCompat(AColor.WHITE, 0, 0, CaptionStyleCompat.EDGE_TYPE_OUTLINE, AColor.BLACK, null))
            }
        }, Modifier.fillMaxSize().padding(
            // The margin setting, or just above the controls or the panel if those would cover the text.
            bottom = with(LocalDensity.current) {
                val margin = a.subtitleMargin * LocalWindowInfo.current.containerSize.height
                val covered = when (panel) {
                    Panel.NONE -> if (controls) barHeight else 0
                    Panel.SUBTITLES -> 0 // is at the top
                    else -> if (short) 0 else panelHeight // no room above it on a short screen
                }
                maxOf(margin, covered.toFloat()).toDp()
            },
        )) {
            // The same physical size everywhere: not relative to the view, which shrinks when controls show.
            it.setFixedTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f * a.subtitleSize)
            val sample = panel == Panel.SUBTITLES && a.subtitlesOn && a.cues.isEmpty()
            it.setCues(if (sample) listOf(Cue.Builder().setText("Sample subtitle").build()) else a.cues)
        }

        Gestures(a, { if (panel != Panel.NONE) close() else controls = !controls }) { hint = it }

        hint?.level?.let { level ->
            val left = hint?.onLeft == true
            Box(
                Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 56.dp)
                    .size(30.dp, 260.dp).clip(RoundedCornerShape(15.dp)).background(Color(0xAA000000))
                    .border(1.5.dp, Color.White, RoundedCornerShape(15.dp)),
            ) { Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(level).background(Color.White)) }
        }
        hint?.let { h ->
            Row(
                Modifier.align(Alignment.Center).graphicsLayer { alpha = hintAlpha.value }
                    .background(Color(0xAA000000), RoundedCornerShape(20.dp)).padding(28.dp, 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                h.icon?.let { Icon(it, null, Modifier.size(72.dp), Color.White) }
                if (h.text.isNotEmpty()) Text(h.text, Modifier.padding(start = if (h.icon != null) 16.dp else 0.dp), Color.White, 40.sp)
            }
        }
        a.error?.let { Text(it, Modifier.align(Alignment.Center).padding(32.dp), Color.White, textAlign = TextAlign.Center) }
        if (a.comparing) Text(
            "ORIGINAL",
            Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 24.dp)
                .background(Amber, RoundedCornerShape(8.dp)).padding(20.dp, 8.dp),
            Color.Black, 22.sp,
        )

        if (controls && panel == Panel.NONE) Column(
            Modifier.fillMaxWidth().background(Scrim).safeDrawingPadding().padding(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Btn(Icons.AutoMirrored.Filled.ArrowBack, "Back") { a.finish() }
                Text(a.title, Modifier.weight(1f).padding(horizontal = 8.dp), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Btn(Icons.Filled.PhotoCamera, "Screenshot") { a.screenshot(); pressed++ }
                Btn(Icons.Filled.Subtitles, "Subtitles") { panel = Panel.SUBTITLES }
                TextButton({ a.toggleDecoder(); pressed++ }) {
                    Text(if (a.software) "SW" else "HW", color = Color.White, fontSize = 16.sp)
                }
                Btn(Icons.Filled.Info, "Information") { panel = Panel.INFO }
            }
            // Grouped by purpose, each in its own box. On the narrow cover screen whole groups move to the next line.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Group { // the picture
                    val sharp = if (a.sharpening) Blue else Color.White
                    TextButton({ panel = Panel.SHARPEN }) {
                        Icon(Icons.Filled.AutoFixHigh, null, tint = sharp)
                        Text(" Sharpen", color = sharp, fontSize = 16.sp)
                    }
                    AutoCropButton(a.autoCrop) { a.toggleAutoCrop(); pressed++ }
                    TextButton({ aspect = aspect.next; pressed++ }) {
                        Icon(Icons.Filled.AspectRatio, null, tint = Color.White)
                        Text(" ${aspect.label}", color = Color.White, fontSize = 16.sp)
                    }
                    val rotation = Rotation.current
                    Btn(
                        when (rotation) {
                            Rotation.AUTO -> Icons.Filled.ScreenRotation
                            Rotation.LANDSCAPE -> Icons.Filled.StayCurrentLandscape
                            Rotation.PORTRAIT -> Icons.Filled.StayCurrentPortrait
                        },
                        "Rotation: ${rotation.name.lowercase()}", tint = if (rotation == Rotation.AUTO) Color.White else Blue,
                    ) { a.rotate(); pressed++ }
                }
                Group { // playback
                    TextButton({ panel = Panel.SPEED }) {
                        Text("${a.speed.toString().removeSuffix(".0")}X", color = if (a.speed != 1f) Blue else Color.White, fontSize = 16.sp)
                    }
                    Btn(Icons.Filled.Repeat, if (a.looping) "Loop on" else "Loop off", tint = if (a.looping) Blue else Color.White) {
                        a.toggleLoop(); pressed++
                    }
                    Btn(
                        if (a.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        if (a.muted) "Unmute" else "Mute", tint = if (a.muted) Blue else Color.White,
                    ) { a.toggleMute(); pressed++ }
                }
            }
        }
        // Dragging across the video shows the seek bar too.
        if ((controls || a.scrubbing) && panel == Panel.NONE) Column(
            Modifier.align(Alignment.BottomCenter).onSizeChanged { if (controls) barHeight = it.height }
                .fillMaxWidth().background(Scrim).safeDrawingPadding().padding(8.dp),
        ) {
            val total = a.duration.coerceAtLeast(1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(time(a.position), color = Color.White)
                Slider(
                    a.position.coerceIn(0, total).toFloat(), { a.startScrub(); a.scrubTo(it.toLong()) },
                    Modifier.weight(1f).padding(horizontal = 12.dp), valueRange = 0f..total.toFloat(),
                    onValueChangeFinished = { a.endScrub() },
                )
                Text(time(a.duration), color = Color.White)
            }
            if (controls) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Btn(Icons.Filled.Replay10, "Back 10 seconds", 36) { a.seekBy(-10_000); pressed++ }
                Btn(Icons.Filled.SkipPrevious, "Previous", 36, a.hasPrevious) { a.previous(); pressed++ }
                Btn(if (a.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", 52) { a.togglePlay() }
                Btn(Icons.Filled.SkipNext, "Next", 36, a.hasNext) { a.next(); pressed++ }
                Btn(Icons.Filled.Forward10, "Forward 10 seconds", 36) { a.seekBy(10_000); pressed++ }
            }
        }

        if (panel != Panel.NONE) Surface(
            // Subtitle settings go at the top, or the left on short screens, to leave the subtitle itself in view.
            Modifier.align(
                if (panel != Panel.SUBTITLES) Alignment.BottomCenter else if (short) Alignment.TopStart else Alignment.TopCenter,
            )
                .onSizeChanged { panelHeight = it.height }.safeDrawingPadding().padding(12.dp).widthIn(max = if (panel == Panel.SUBTITLES && short) 340.dp else 560.dp).fillMaxWidth(),
            RoundedCornerShape(16.dp), Color(0xDD17202A), Color.White,
        ) {
            Column(Modifier.padding(20.dp, 14.dp).verticalScroll(rememberScrollState())) {
                when (panel) {
                    Panel.SHARPEN -> SharpenPanel(a) { close() }
                    Panel.SPEED -> SpeedPanel(a)
                    Panel.SUBTITLES -> {
                        Choice("Off", !a.subtitlesOn || a.subtitles.isEmpty()) { a.chooseSubtitle(null) }
                        a.subtitles.forEach { (name, g) -> Choice(name, a.subtitlesOn && g.isSelected) { a.chooseSubtitle(g) } }
                        TextButton({ close(); a.loadSubtitle() }) { Text("Load .srt file") }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("Font size  ${(a.subtitleSize * 100).roundToInt()}%")
                        Slider(a.subtitleSize, { a.changeSubtitleSize((it * 20).roundToInt() / 20f) }, valueRange = 0.5f..3f)
                        Text("Margin  ${(a.subtitleMargin * 100).roundToInt()}%")
                        Slider(a.subtitleMargin, { a.changeSubtitleMargin((it * 100).roundToInt() / 100f) }, valueRange = 0f..0.6f)
                        SubtitleOffset(a)
                    }
                    Panel.INFO -> {
                        val fps by produceState("measuring...") {
                            value = a.measureFrameRate()?.let { "%.3f".format(it).trimEnd('0').trimEnd('.') + " fps" } ?: "unknown"
                        }
                        Text(a.info(fps))
                    }
                    Panel.NONE -> {}
                }
            }
        }

        if (flash.value > 0f) Box(
            Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value * 0.25f))
                .border(5.dp, Color.White.copy(alpha = flash.value)),
        )
    }
}

@Composable
private fun Group(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
        .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp)).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically, content = content,
)

private val Speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f)

/** A slider with a dot at each marked speed, and its label right below. Tapping a label sets that speed. */
@Composable
private fun SpeedPanel(a: PlayerActivity) {
    val from = Speeds.first()
    val to = Speeds.last()
    fun fraction(speed: Float) = (speed - from) / (to - from)
    Text("Speed  ${"%.2f".format(a.speed)}X")
    Box {
        Slider(a.speed, { moved -> a.changeSpeed(Speeds.minBy { abs(it - moved) }) }, valueRange = from..to) // only stops at the dots
        Canvas(Modifier.matchParentSize()) {
            Speeds.dropLast(1).forEach { v -> // the slider draws the last one itself
                if (abs(v - a.speed) < 0.06f) return@forEach // under the thumb
                val x = thumbX(fraction(v), size.width).coerceAtLeast(8.dp.toPx()) // clear of the rounded end
                drawCircle(if (v < a.speed) Color.White else Blue, 2.5.dp.toPx(), Offset(x, center.y))
            }
        }
    }
    Layout({
        Speeds.forEach { v ->
            val chosen = abs(v - a.speed) < 0.01f
            Text(
                v.toString().removeSuffix(".0"), Modifier.clickable { a.changeSpeed(v) }.padding(vertical = 10.dp),
                // In dp, not sp: larger text would overlap on the cover screen.
                if (chosen) Blue else Color.White, with(LocalDensity.current) { 13.dp.toSp() }, letterSpacing = 0.sp,
                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
            )
        }
    }, Modifier.fillMaxWidth()) { items, limits ->
        val labels = items.map { it.measure(Constraints()) }
        layout(limits.maxWidth, labels.maxOf { it.height }) {
            labels.forEachIndexed { i, label ->
                // The first and last may stick out a little, into the panel's padding.
                label.place((thumbX(fraction(Speeds[i]), limits.maxWidth.toFloat()) - label.width / 2f).roundToInt(), 0)
            }
        }
    }
}

/** Where the middle of a Material slider's 4 dp thumb is. */
private fun Density.thumbX(fraction: Float, width: Float) = 2.dp.toPx() + fraction * (width - 4.dp.toPx())

@Composable
private fun SharpenPanel(a: PlayerActivity, close: () -> Unit) {
    val before = remember { Triple(a.unsharp, a.cas, a.sharpenOn) }
    val autoBefore = remember { a.strength to a.radius }
    val press = remember { MutableInteractionSource() }
    val held by press.collectIsPressedAsState()
    LaunchedEffect(held) { a.compare(held) }
    DisposableEffect(Unit) { onDispose { a.compare(false) } }
    if (a.ffmpegVideo) Text("This video's format can't be sharpened.", color = Amber)
    Row(
        Modifier.fillMaxWidth().clickable { a.setSharpen(a.unsharp, a.cas, !a.sharpenOn) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Sharpen", Modifier.weight(1f), fontSize = 18.sp)
        Switch(a.sharpenOn, null)
    }
    Text("Unsharp mask  ${(a.unsharp * 100).roundToInt()}%")
    Slider(a.unsharp, { a.setSharpen((it * 100).roundToInt() / 100f, a.cas) }, enabled = a.sharpenOn)
    Text("CAS  ${(a.cas * 100).roundToInt()}%")
    Slider(a.cas, { a.setSharpen(a.unsharp, (it * 100).roundToInt() / 100f) }, enabled = a.sharpenOn)
    // Automatic, from how much the video is enlarged. The numbers show what that comes to for this video.
    if (a.scale > ENLARGED) {
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("Auto boost, as this video is enlarged ${"%.1f".format(a.scale)}x", color = Color.LightGray, fontSize = 13.sp)
        Text("Strength  ${(a.strength * 100).roundToInt()}%  (${"%.1f".format(autoStrength(a.scale, a.strength))}x)")
        Slider(a.strength, { a.changeAuto((it * 100).roundToInt() / 100f, a.radius) }, enabled = a.sharpenOn)
        Text("Radius  ${(a.radius * 100).roundToInt()}%  (${"%.1f".format(autoRadius(a.scale, a.radius))} px)")
        Slider(a.radius, { a.changeAuto(a.strength, (it * 100).roundToInt() / 100f) }, enabled = a.sharpenOn)
    } else Text("Auto boost is not needed: this video isn't enlarged.", Modifier.padding(vertical = 6.dp), Color.LightGray, 13.sp)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Button(
            {}, Modifier.width(210.dp), interactionSource = press,
            colors = ButtonDefaults.buttonColors(if (held) Amber else Blue, if (held) Color.Black else Color.White),
        ) { Text(if (held) "Showing original" else "Hold to compare") }
        TextButton({ a.changeAuto(autoBefore.first, autoBefore.second); a.setSharpen(before.first, before.second, before.third); close() }) { Text("Cancel") }
    }
}

/** Subtitle offset in ms: type it, or step by 250. Positive shows subtitles later. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SubtitleOffset(a: PlayerActivity) {
    var field by remember { mutableStateOf(TextFieldValue(a.subtitleDelay.toString())) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(focused) {
        // Typing replaces the old value. Delayed, because the tap that gives focus also places the cursor.
        if (focused) { delay(150); field = field.copy(selection = TextRange(0, field.text.length)) }
    }
    fun step(ms: Long) {
        a.changeSubtitleDelay(a.subtitleDelay + ms)
        field = TextFieldValue(a.subtitleDelay.toString(), TextRange(a.subtitleDelay.toString().length))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Offset")
            Text("Positive is later, negative is earlier", color = Color.LightGray, fontSize = 12.sp)
        }
        Btn(Icons.Filled.Remove, "250 ms earlier") { step(-250) }
        // Compose cannot ask for a number keyboard with a minus key, nor stop a landscape keyboard covering the video.
        InterceptPlatformTextInput({ request, next ->
            next.startInputMethod(PlatformTextInputMethodRequest { info ->
                request.createInputConnection(info).also {
                    info.inputType = info.inputType or InputType.TYPE_NUMBER_FLAG_SIGNED
                    info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
                }
            })
        }) {
            OutlinedTextField(
                field, { new ->
                    if (new.text.matches(Regex("-?\\d{0,6}"))) {
                        field = new
                        a.changeSubtitleDelay(new.text.toLongOrNull() ?: 0)
                    }
                },
                Modifier.width(130.dp).onFocusChanged {
                    focused = it.isFocused
                    // Empty instead of 0, so a typed number never ends up as "15000". On leaving, show the value in use.
                    field = TextFieldValue(if (it.isFocused && a.subtitleDelay == 0L) "" else a.subtitleDelay.toString())
                },
                placeholder = { Text("0", Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
                singleLine = true, suffix = { Text("ms") }, textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.End),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { focus.clearFocus() },
            )
        }
        Btn(Icons.Filled.Add, "250 ms later") { step(250) }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label)
    }

/** The crop icon with AUTO stamped across it: on its own it was mistaken for the Fit button. */
@Composable
private fun AutoCropButton(on: Boolean, onClick: () -> Unit) {
    val tint = if (on) Blue else Color.White
    IconButton(onClick, Modifier.size(46.dp).semantics { contentDescription = if (on) "Auto crop on" else "Auto crop off" }) {
        Icon(
            Icons.Filled.Crop, null,
            // A gap in the icon behind the word. Offscreen, so that it shows the video and not black.
            Modifier.size(28.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                val gap = 11.dp.toPx()
                drawRect(Color.Black, Offset(0f, (size.height - gap) / 2), Size(size.width, gap), blendMode = BlendMode.Clear)
            },
            tint,
        )
        // In dp, not sp: it has to fit the gap whatever the phone's font size.
        val size = with(LocalDensity.current) { 11.dp.toSp() }
        Text(
            "AUTO", Modifier.wrapContentWidth(unbounded = true), tint, size, lineHeight = size, fontWeight = FontWeight.Black,
            letterSpacing = 0.sp, maxLines = 1,
        )
    }
}

@Composable
private fun Btn(
    icon: ImageVector, label: String, size: Int = 26, enabled: Boolean = true, tint: Color = Color.White, onClick: () -> Unit,
) = IconButton(onClick, Modifier.size((size + 20).dp), enabled) {
    Icon(icon, label, Modifier.size(size.dp), if (enabled) tint else Color.Gray)
}

/**
 * Tap: controls. Double tap: back 10 s (left), pause (middle), forward 10 s (right). Hold: 2x.
 * Drag sideways: seek. Drag up/down: brightness (left), volume (right).
 */
@Composable
private fun Gestures(a: PlayerActivity, onTap: () -> Unit, hint: (Hint?) -> Unit) {
    val tap by rememberUpdatedState(onTap)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            var boosted = false
            var fade: Job? = null
            fun jump(ms: Long, icon: ImageVector) {
                a.seekBy(ms)
                hint(Hint("", icon))
                fade?.cancel()
                fade = scope.launch { delay(500); hint(null) }
            }
            detectTapGestures(
                onDoubleTap = {
                    when {
                        it.x < size.width / 3f -> jump(-10_000, Icons.Filled.FastRewind)
                        it.x > size.width * 2 / 3f -> jump(10_000, Icons.Filled.FastForward)
                        else -> a.togglePlay()
                    }
                },
                onLongPress = { if (a.playing) { boosted = true; a.boost(true); hint(Hint("2X", brief = true)) } },
                onPress = {
                    tryAwaitRelease()
                    if (boosted) { boosted = false; a.boost(false); hint(null) }
                },
                onTap = { tap() },
            )
        }.pointerInput(Unit) {
            var mode = 0 // 1 seek, 2 brightness, 3 volume, -1 ignore
            var value = 0f
            var from = 0L
            var startX = 0f
            fun finish() { if (mode == 1) a.endScrub() else if (mode == 2) a.saveBrightness(); mode = -1; hint(null) }
            detectDragGestures(
                onDragStart = {
                    // Leave the edges to the system's back and notification swipes.
                    val edge = 32.dp.toPx()
                    mode = if (it.x < edge || it.x > size.width - edge || it.y < edge || it.y > size.height - edge) -1 else 0
                    startX = it.x
                },
                onDragEnd = { finish() },
                onDragCancel = { finish() },
            ) { change, d ->
                if (mode == 0) {
                    if (abs(d.x) > abs(d.y)) { mode = 1; from = a.position; a.startScrub() }
                    else if (startX < size.width / 2) {
                        mode = 2
                        value = a.brightness
                    } else {
                        mode = 3
                        value = a.audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                            a.audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    }
                }
                when (mode) {
                    1 -> {
                        // Small moves are fine-grained; a swipe across the screen covers most of the video.
                        val f = (change.position.x - startX) / size.width
                        val span = maxOf(a.duration * 0.8f, 120_000f)
                        val jump = (abs(f).pow(1.5f) * span).toLong()
                        a.scrubTo(if (f < 0) from - jump else from + jump)
                    }
                    2 -> {
                        value = (value - d.y / size.height * 2.6f).coerceIn(0.01f, 1f)
                        a.changeBrightness(value)
                        hint(Hint("${(value * 100).roundToInt()}%", Icons.Filled.BrightnessMedium, value, onLeft = true))
                    }
                    3 -> {
                        value = (value - d.y / size.height * 2.6f).coerceIn(0f, 1f)
                        val max = a.audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        // Do Not Disturb can forbid volume changes.
                        runCatching { a.audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).roundToInt(), 0) }
                        val icon = if (value > 0) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff
                        hint(Hint("${(value * 100).roundToInt()}%", icon, value))
                    }
                }
                change.consume()
            }
        },
    )
}
