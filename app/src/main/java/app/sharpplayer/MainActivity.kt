package app.sharpplayer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

val Blue = Color(0xFF3E8EF7)
private val Backdrop = Brush.linearGradient(listOf(Color(0xFF2C435C), Color(0xFF1A2632), Color(0xFF10161D)))
val Colors = darkColorScheme(primary = Blue, background = Color(0xFF17202A), surface = Color(0xFF17202A),
    surfaceContainer = Color(0xFF263340), surfaceContainerHigh = Color(0xFF263340))
private val StripGap = 16.dp // between the resume strip and the bottom of the screen
private val Highlight = Color(0xFF7CC8FF)
private val Red = Color(0xFFFF5A52)

class MainActivity : ComponentActivity() {
    private val prefs by lazy { Prefs(this) }
    private var videos by mutableStateOf<List<Video>?>(null)
    private var granted by mutableStateOf(false)
    private var allFiles by mutableStateOf(false)
    private var lastId by mutableLongStateOf(-1)
    private var lastPosition by mutableLongStateOf(0)
    private var included by mutableStateOf<Set<String>>(emptySet())
    private var excluded by mutableStateOf<Set<String>>(emptySet())
    private var sort by mutableStateOf(Sort.NAME)
    private var descending by mutableStateOf(false)
    private var toTop by mutableStateOf(false)
    private var deletingDirs = emptySet<String>()

    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val permission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val path = treePath(uri)
            if (path == null) toast("That location can't be used") else {
                prefs.included += path
                refresh()
            }
        }
    }

    private val confirmDelete = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            toast("Deleted")
            deletingDirs.forEach { dir -> File(dir).delete() }
        }
        deletingDirs = emptySet()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white icons
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) Rotation.current = Rotation.AUTO // the app was opened afresh
        setContent {
            MaterialTheme(Colors) { Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = Color.White) { Screen() } }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh(resorted: Boolean = false) {
        allFiles = Environment.isExternalStorageManager()
        granted = allFiles || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        lastId = prefs.lastId
        lastPosition = prefs.position(lastId)
        included = prefs.included
        excluded = prefs.excluded
        sort = prefs.sort
        descending = prefs.descending
        if (granted) lifecycleScope.launch {
            videos = withContext(Dispatchers.IO) { loadVideos(this@MainActivity).visible(prefs).sorted(prefs) }
            if (resorted) toTop = true
        }
    }

    private fun play(v: Video) = startActivity(Intent(this, PlayerActivity::class.java).putExtra("id", v.id))
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun openSettings(action: String) = startActivity(Intent(action, Uri.parse("package:$packageName")))

    /** "primary:Movies/Kids" -> "/storage/emulated/0/Movies/Kids" */
    private fun treePath(uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(uri)
        val volume = id.substringBefore(':')
        val root = if (volume == "primary") Environment.getExternalStorageDirectory().path else "/storage/$volume"
        return "$root/${id.substringAfter(':', "")}".trimEnd('/')
    }

    /** Our own dialog has already asked. Without all-files access Android insists on asking as well. */
    private fun delete(doomed: List<Video>, dirs: Set<String>) {
        if (Environment.isExternalStorageManager()) {
            lifecycleScope.launch {
                val failed = withContext(Dispatchers.IO) {
                    doomed.count { v -> runCatching { contentResolver.delete(v.uri, null, null) }.getOrDefault(0) == 0 }
                        .also { dirs.forEach { File(it).delete() } } // only succeeds when nothing else is in it
                }
                toast(if (failed == 0) "Deleted" else "Could not delete $failed of ${doomed.size}")
                refresh()
            }
            return
        }
        deletingDirs = dirs
        val request = MediaStore.createDeleteRequest(contentResolver, doomed.map { it.uri })
        confirmDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
    }

    private class Doomed(val title: String, val videos: List<Video>, val dirs: Set<String> = emptySet())

    @Composable
    private fun Screen() {
        var folderId by rememberSaveable { mutableStateOf<Long?>(null) }
        var settings by rememberSaveable { mutableStateOf(false) }
        var doomed by remember { mutableStateOf<Doomed?>(null) }
        // Folder ids on the folder page, video ids inside a folder. Null: not selecting.
        var selected by remember(folderId) { mutableStateOf<Set<Long>?>(null) }
        val all = videos.orEmpty()
        val inFolder = folderId?.let { f -> all.filter { it.folderId == f } }?.takeIf { it.isNotEmpty() || videos == null }
        val folders = remember(all) { all.groupBy { it.folderId }.values.sortedBy { it[0].folder.lowercase() } }
        BackHandler(settings || inFolder != null || selected != null) {
            if (settings) settings = false else if (selected != null) selected = null else folderId = null
        }
        if (settings) return SettingsPage { settings = false }
        val last = all.find { it.id == lastId }
        val list = rememberLazyListState()
        // Otherwise the list stays at the video that was on top, wherever the new order puts it.
        if (toTop) SideEffect {
            list.requestScrollToItem(0)
            toTop = false
        }
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val page = rememberGraphicsLayer() // the page as drawn, for the strip to blur

        fun toggle(id: Long) { selected = selected.orEmpty().let { if (id in it) it - id else it + id } }
        fun doomFolders(f: List<List<Video>>) {
            doomed = Doomed(if (f.size == 1) "\"${f[0][0].folder}\"" else "${f.size} folders", f.flatten(), f.map { it[0].dir }.toSet())
        }
        fun doomVideos(v: List<Video>) { doomed = Doomed(if (v.size == 1) "\"${v[0].title}\"" else count(v), v) }
        fun exclude(f: List<List<Video>>) { prefs.excluded += f.map { it[0].dir }; selected = null; refresh() }

        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().drawWithContent {
                    page.record { this@drawWithContent.drawContent() }
                    drawLayer(page)
                }.background(Backdrop).padding(top = insets.calculateTopPadding()),
            ) {
                Row(Modifier.padding(horizontal = 16.dp).height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                    val picked = selected
                    if (picked != null) {
                        val ids = inFolder?.map { it.id } ?: folders.map { it[0].folderId }
                        val pickedFolders = folders.filter { it[0].folderId in picked }
                        IconButton({ selected = null }) { Icon(Icons.Filled.Close, "Stop selecting") }
                        Text("${picked.size} selected", Modifier.weight(1f), fontSize = 22.sp)
                        IconButton({ selected = if (picked.size == ids.size) emptySet() else ids.toSet() }) {
                            Icon(Icons.Filled.SelectAll, "Select all")
                        }
                        if (inFolder == null) TextButton({ exclude(pickedFolders) }, enabled = picked.isNotEmpty()) {
                            Text("Exclude", color = if (picked.isEmpty()) Color.Gray else Color.White, fontSize = 16.sp)
                        }
                        TextButton(
                            { if (inFolder == null) doomFolders(pickedFolders) else doomVideos(inFolder.filter { it.id in picked }) },
                            enabled = picked.isNotEmpty(),
                        ) { Text("Delete", color = if (picked.isEmpty()) Color.Gray else Red, fontSize = 16.sp) }
                    } else {
                        if (inFolder != null) IconButton({ folderId = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        Text(
                            inFolder?.firstOrNull()?.folder ?: "Folders", Modifier.weight(1f), fontSize = 26.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (inFolder != null) SortMenu()
                        else IconButton({ settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                    }
                }
                if (!granted) Column(Modifier.padding(16.dp)) {
                    Text("Sharp Player needs permission to find your videos.")
                    Button({ ask.launch(permission) }, Modifier.padding(top = 12.dp)) { Text("Allow video access") }
                    TextButton({ openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }) { Text("Open app settings") }
                } else LazyColumn(
                    Modifier.fillMaxSize(), list,
                    contentPadding = PaddingValues(bottom = insets.calculateBottomPadding() + if (last != null) 100.dp + StripGap * 2 else 0.dp),
                ) {
                    if (videos?.isEmpty() == true) item { Text("No videos found.", Modifier.padding(16.dp)) }
                    if (inFolder == null) items(folders, { it[0].folderId }) { f ->
                        val id = f[0].folderId
                        Line(
                            f[0].folder, count(f), f.any { it.id == lastId }, selected?.contains(id),
                            { if (selected != null) toggle(id) else folderId = id }, { toggle(id) },
                        ) { Icon(Icons.Filled.Folder, null, Modifier.size(64.dp), Color(0xFF7F8D9A)) }
                    } else items(inFolder, { it.id }) { v ->
                        val watching = v.id == lastId
                        val at = if (watching && lastPosition > 0) time(lastPosition) + " / " else ""
                        Line(
                            v.title, "$at${time(v.durationMs)} \u2022 ${fileSize(v.size)}", watching, selected?.contains(v.id),
                            { if (selected != null) toggle(v.id) else play(v) }, { toggle(v.id) },
                        ) { Thumb(v, null, Modifier.size(112.dp, 63.dp)) }
                    }
                }
            }
            if (last != null) ResumeStrip(last, page, Modifier.align(Alignment.BottomCenter), insets)
        }

        doomed?.let { d ->
            AlertDialog(
                { doomed = null },
                title = { Text("Delete ${d.title}?") },
                text = {
                    Text(
                        "${count(d.videos)} (${fileSize(d.videos.sumOf { it.size })}) will be permanently deleted from your phone." +
                            if (d.dirs.isEmpty()) "" else " Other files in the folder are kept.",
                    )
                },
                confirmButton = {
                    TextButton({ doomed = null; selected = null; delete(d.videos, d.dirs) }) { Text("Delete", color = Red) }
                },
                dismissButton = { TextButton({ doomed = null }) { Text("Cancel") } },
            )
        }
    }

    private fun count(f: List<Video>) = if (f.size == 1) "1 video" else "${f.size} videos"

    @Composable
    private fun SortMenu() {
        var open by remember { mutableStateOf(false) }
        Box {
            IconButton({ open = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
            DropdownMenu(open, { open = false }) {
                Sort.entries.forEach { s ->
                    val current = s == sort
                    DropdownMenuItem(
                        { Text(s.label, color = if (current) Highlight else Color.White) },
                        {
                            // Biggest, longest and newest first; choosing the same one again flips it.
                            prefs.descending = if (current) !descending else s != Sort.NAME
                            prefs.sort = s
                            open = false
                            refresh(resorted = true)
                        },
                        trailingIcon = {
                            if (current) Icon(
                                if (descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                                if (descending) "Descending" else "Ascending", tint = Highlight,
                            )
                        },
                    )
                }
            }
        }
    }

    /** Black translucent strip over a blurred copy of the page behind it. */
    @Composable
    private fun ResumeStrip(v: Video, page: GraphicsLayer, modifier: Modifier, insets: PaddingValues) {
        val blurred = rememberGraphicsLayer()
        val edge = Color.White.copy(alpha = 0.28f)
        var top by remember { mutableFloatStateOf(0f) }
        Column(
            modifier.padding(bottom = insets.calculateBottomPadding() + StripGap).fillMaxWidth()
                .onGloballyPositioned { top = it.positionInRoot().y }.drawBehind {
                if (Build.VERSION.SDK_INT >= 31) { // older versions cannot blur; the tint alone is still readable
                    val radius = 22.dp.toPx()
                    blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    blurred.record { translate(top = -top) { drawLayer(page) } }
                    clipRect { drawLayer(blurred) }
                }
                drawRect(Color.Black.copy(alpha = 0.5f))
            }.clickable { play(v) },
        ) {
            Row(Modifier.fillMaxWidth().height(100.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumb(v, lastPosition, Modifier.padding(start = 16.dp).size(128.dp, 72.dp))
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(v.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${time(lastPosition)} / ${time(v.durationMs)}", color = Color.LightGray, fontSize = 13.sp)
                }
                VerticalDivider(Modifier.padding(vertical = 20.dp), color = edge)
                Box(Modifier.width(96.dp).fillMaxHeight(), Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, "Resume last video", Modifier.size(56.dp), Color.White)
                }
            }
        }
    }

    @Composable
    private fun SettingsPage(back: () -> Unit) = Column(Modifier.fillMaxSize().background(Backdrop).safeDrawingPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(horizontal = 16.dp).height(72.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Settings", fontSize = 26.sp)
        }
        Heading("Included folders")
        if (included.isEmpty()) Note("All folders on the phone. Add a folder to show only that one and the folders inside it.")
        included.sorted().forEach { p -> PathLine(p) { prefs.included -= p; refresh() } }
        TextButton({ pickFolder.launch(null) }, Modifier.padding(horizontal = 8.dp)) { Text("Add folder") }
        Heading("Excluded folders")
        if (excluded.isEmpty()) Note("None. Press and hold folders in the list to exclude them.")
        excluded.sorted().forEach { p -> PathLine(p) { prefs.excluded -= p; refresh() } }
        Heading("Subtitles")
        Row(
            Modifier.fillMaxWidth().clickable { openSettings(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) }.padding(16.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Load .srt files next to videos")
                Text("Needs all-files access", color = Color.Gray, fontSize = 13.sp)
            }
            Switch(allFiles, null)
        }
    }

    @Composable
    private fun Heading(s: String) = Text(s, Modifier.padding(16.dp, 20.dp, 16.dp, 6.dp), Highlight, 15.sp)

    @Composable
    private fun Note(s: String) = Text(s, Modifier.padding(16.dp, 6.dp), Color.Gray, 14.sp)

    @Composable
    private fun PathLine(path: String, remove: () -> Unit) =
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(path.removePrefix(Environment.getExternalStorageDirectory().path + "/"), Modifier.weight(1f))
            IconButton(remove) { Icon(Icons.Filled.Close, "Remove $path") }
        }

    /** [checked] is null when not selecting. */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Line(
        title: String, sub: String, highlight: Boolean, checked: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit,
        icon: @Composable () -> Unit,
    ) = Row(
        Modifier.fillMaxWidth().background(if (checked == true) Blue.copy(alpha = 0.22f) else Color.Transparent)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick).padding(16.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checked != null) Checkbox(checked, null, Modifier.padding(end = 16.dp))
        icon()
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, color = if (highlight) Highlight else Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, color = Color(0xFFA0A8B0), fontSize = 13.sp)
        }
    }

    /** The system's thumbnail, or the frame at [atMs]. */
    @Composable
    private fun Thumb(v: Video, atMs: Long?, modifier: Modifier) {
        val image by produceState<ImageBitmap?>(null, v.id, atMs) {
            value = withContext(Dispatchers.IO) {
                val frame = atMs?.let {
                    runCatching {
                        MediaMetadataRetriever().use { r ->
                            r.setDataSource(this@MainActivity, v.uri)
                            r.getScaledFrameAtTime(it * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 480, 270)
                        }
                    }.getOrNull()
                }
                (frame ?: runCatching { contentResolver.loadThumbnail(v.uri, Size(320, 180), null) }.getOrNull())?.asImageBitmap()
            }
        }
        Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A343E))) {
            image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}
