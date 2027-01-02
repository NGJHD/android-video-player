package app.sharpplayer

import android.content.ContentUris
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.abs

data class Video(
    val id: Long, val name: String, val path: String, val folderId: Long, val folder: String,
    val durationMs: Long, val size: Long, val modified: Long,
) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
    val title get() = name.substringBeforeLast('.')
    val dir get() = path.substringBeforeLast('/')
}

@Suppress("DEPRECATION") // DATA is still the only link from a video to the .srt beside it
fun loadVideos(context: Context): List<Video> {
    val m = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf("_id", "_display_name", "_data", "bucket_id", "bucket_display_name", "duration", "_size", "date_modified")
    val out = ArrayList<Video>()
    context.contentResolver.query(m, cols, null, null, null)?.use { c ->
        while (c.moveToNext()) out += Video(
            c.getLong(0), c.getString(1) ?: "?", c.getString(2) ?: "", c.getLong(3),
            c.getString(4) ?: "Internal storage", c.getLong(5), c.getLong(6), c.getLong(7),
        )
    }
    return out
}

// Saved by position: add new ones at the end.
enum class Sort(val label: String) { NAME("Name"), RUNTIME("Runtime"), SIZE("File size"), MODIFIED("Last modified") }

fun List<Video>.sorted(prefs: Prefs): List<Video> {
    val byName = Comparator<Video> { x, y -> naturalCompare(x.name, y.name) }
    val c = when (prefs.sort) {
        Sort.NAME -> byName
        Sort.RUNTIME -> compareBy<Video> { it.durationMs }.then(byName)
        Sort.SIZE -> compareBy<Video> { it.size }.then(byName)
        Sort.MODIFIED -> compareBy<Video> { it.modified }.then(byName)
    }
    return sortedWith(if (prefs.descending) c.reversed() else c)
}

/** Applies the included and excluded folders from the settings page. */
fun List<Video>.visible(prefs: Prefs): List<Video> {
    val include = prefs.included
    val exclude = prefs.excluded
    return filter { v -> v.dir !in exclude && (include.isEmpty() || include.any { v.path.startsWith("$it/") }) }
}

fun fileSize(bytes: Long) = if (bytes >= 1e9) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)

/** Measured from frame times, because many .mkv files do not state it. */
fun frameRate(context: Context, uri: Uri): Float? {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: return null
        extractor.selectTrack(track)
        val times = ArrayList<Long>()
        while (times.size < 120 && extractor.sampleTime >= 0) {
            times += extractor.sampleTime
            if (!extractor.advance()) break
        }
        times.sort() // stored in decoding order
        val used = if (times.size > 40) times.dropLast(16) else times // later frames may still be missing
        if (used.size < 2 || used.last() == used.first()) return null
        val fps = (used.size - 1) * 1e6f / (used.last() - used.first())
        return listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f).minBy { abs(it - fps) }
            .takeIf { abs(it - fps) < 0.012f } ?: fps
    } finally {
        extractor.release()
    }
}

/** "Ep 2" before "Ep 10". */
fun naturalCompare(a: String, b: String): Int {
    val re = Regex("\\d+|\\D+")
    val x = re.findAll(a.lowercase()).map { it.value }.toList()
    val y = re.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i].toBigIntegerOrNull()
        val q = y[i].toBigIntegerOrNull()
        val r = if (p != null && q != null) p.compareTo(q) else x[i].compareTo(y[i])
        if (r != 0) return r
    }
    return x.size - y.size
}

/** "Movie.srt", then "Movie.en.srt". Needs all-files access. */
fun findSrt(path: String): File? {
    if (path.isEmpty() || !Environment.isExternalStorageManager()) return null
    val video = File(path)
    val base = video.nameWithoutExtension
    return video.parentFile?.listFiles { f ->
        f.extension.equals("srt", true) &&
            (f.nameWithoutExtension.equals(base, true) || f.name.startsWith("$base.", true))
    }?.minByOrNull { it.name.length }
}

/** The SRT parser assumes UTF-8, but many .srt files are not. Returns a UTF-8 copy in the cache. */
fun toUtf8Srt(context: Context, bytes: ByteArray): Uri {
    val utf16 = bytes.size > 1 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
        (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
    val text = if (utf16) String(bytes, Charsets.UTF_16) else try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
    }
    val file = File(context.cacheDir, "sub-${bytes.contentHashCode()}.srt")
    file.writeText(text.removePrefix("\uFEFF"))
    return Uri.fromFile(file)
}

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("player", Context.MODE_PRIVATE)
    var unsharp: Float
        get() = p.getFloat("unsharp", 0.75f)
        set(v) = p.edit().putFloat("unsharp", v).apply()
    var sharpenOn: Boolean
        get() = p.getBoolean("sharpenOn", true)
        set(v) = p.edit().putBoolean("sharpenOn", v).apply()
    var strength: Float
        get() = p.getFloat("strength", 0.5f)
        set(v) = p.edit().putFloat("strength", v).apply()
    var radius: Float
        get() = p.getFloat("radiusStrength", 0.07f)
        set(v) = p.edit().putFloat("radiusStrength", v).apply()
    var cas: Float
        get() = p.getFloat("cas", 0.5f)
        set(v) = p.edit().putFloat("cas", v).apply()
    var lastId: Long
        get() = p.getLong("last", -1)
        set(v) = p.edit().putLong("last", v).apply()

    var sort: Sort
        get() = Sort.entries.getOrElse(p.getInt("sort", 0)) { Sort.NAME }
        set(v) = p.edit().putInt("sort", v.ordinal).apply()
    var descending: Boolean
        get() = p.getBoolean("descending", false)
        set(v) = p.edit().putBoolean("descending", v).apply()
    var included: Set<String>
        get() = p.getStringSet("included", null).orEmpty().toSet() // never hand out the live set
        set(v) = p.edit().putStringSet("included", v).apply()
    var excluded: Set<String>
        get() = p.getStringSet("excluded", null).orEmpty().toSet()
        set(v) = p.edit().putStringSet("excluded", v).apply()
    var software: Boolean
        get() = p.getBoolean("software", false)
        set(v) = p.edit().putBoolean("software", v).apply()
    var aspect: Aspect
        get() = Aspect.entries.getOrElse(p.getInt("aspect", 0)) { Aspect.FIT }
        set(v) = p.edit().putInt("aspect", v.ordinal).apply()
    var looping: Boolean
        get() = p.getBoolean("looping", false)
        set(v) = p.edit().putBoolean("looping", v).apply()
    var subtitleSize: Float
        get() = p.getFloat("subtitleSize", 1f)
        set(v) = p.edit().putFloat("subtitleSize", v).apply()
    var subtitleMargin: Float
        get() = p.getFloat("subtitleMargin", 0.08f)
        set(v) = p.edit().putFloat("subtitleMargin", v).apply()

    /** The last brightness set in the player, 0..1. Negative until then: the phone's own. */
    var brightness: Float
        get() = p.getFloat("brightness", -1f)
        set(v) = p.edit().putFloat("brightness", v).apply()
    var autoCrop: Boolean
        get() = p.getBoolean("autoCrop", true)
        set(v) = p.edit().putBoolean("autoCrop", v).apply()

    // Finding the bars takes a moment, so it is done once per file.
    fun crop(v: Video) = Crop.parse(p.getString("crop-${v.id}-${v.size}", null))
    fun setCrop(v: Video, c: Crop) = p.edit().putString("crop-${v.id}-${v.size}", c.toString()).apply()
    fun subtitleDelay(id: Long) = p.getLong("delay-$id", 0)
    fun setSubtitleDelay(id: Long, ms: Long) = p.edit().putLong("delay-$id", ms).apply()
    fun position(id: Long) = p.getLong("pos-$id", 0)
    fun setPosition(id: Long, ms: Long) = p.edit().putLong("pos-$id", ms).apply()
}

fun time(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
