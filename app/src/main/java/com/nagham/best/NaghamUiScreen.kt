package com.nagham.best

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.pow
import kotlin.math.sin

data class NaghamTrack(
    val id: String,
    val name: String,
    val filePath: String,
    val size: Long,
    val durationMs: Long = 0L,
    val progressMs: Long = 0L,
    val addedAt: Long = System.currentTimeMillis(),
    val isTrashed: Boolean = false
)

data class NaghamPrefs(
    val skipSeconds: Int = 20,
    val pitchShift: Int = 0,
    val speed: Float = 1.0f,
    val lastListenedId: String? = null,
    val sleepEndAt: Long = 0L,
    val wallpaperPath: String? = null
)

private class NaghamLocalStore(private val context: Context) {
    private val dir = File(context.filesDir, "nagham_store").apply { mkdirs() }
    private val audioDir = File(dir, "tracks").apply { mkdirs() }
    private val tracksFile = File(dir, "tracks.json")
    private val prefsFile = File(dir, "prefs.json")

    fun loadTracks(): MutableList<NaghamTrack> {
        if (!tracksFile.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(tracksFile.readText())
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                NaghamTrack(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    filePath = o.optString("filePath"),
                    size = o.optLong("size", 0L),
                    durationMs = o.optLong("durationMs", 0L),
                    progressMs = o.optLong("progressMs", 0L),
                    addedAt = o.optLong("addedAt", 0L),
                    isTrashed = o.optBoolean("isTrashed", false)
                )
            }
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveTracks(list: List<NaghamTrack>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("name", t.name)
                put("filePath", t.filePath)
                put("size", t.size)
                put("durationMs", t.durationMs)
                put("progressMs", t.progressMs)
                put("addedAt", t.addedAt)
                put("isTrashed", t.isTrashed)
            })
        }
        tracksFile.writeText(arr.toString())
    }

    fun loadPrefs(): NaghamPrefs {
        if (!prefsFile.exists()) return NaghamPrefs()
        return try {
            val o = JSONObject(prefsFile.readText())
            NaghamPrefs(
                skipSeconds = o.optInt("skipSeconds", 20).coerceIn(1, 86400),
                pitchShift = o.optInt("pitchShift", 0),
                speed = o.optDouble("speed", 1.0).toFloat().coerceIn(0.75f, 1.5f),
                lastListenedId = o.optString("lastListenedId", "").ifBlank { null },
                sleepEndAt = o.optLong("sleepEndAt", 0L),
                wallpaperPath = o.optString("wallpaperPath", "").ifBlank { null }
            )
        } catch (_: Exception) {
            NaghamPrefs()
        }
    }

    fun savePrefs(p: NaghamPrefs) {
        prefsFile.writeText(JSONObject().apply {
            put("skipSeconds", p.skipSeconds)
            put("pitchShift", p.pitchShift)
            put("speed", p.speed.toDouble())
            put("lastListenedId", p.lastListenedId ?: "")
            put("sleepEndAt", p.sleepEndAt)
            put("wallpaperPath", p.wallpaperPath ?: "")
        }.toString())
    }

    fun copyAudio(uri: Uri): NaghamTrack? {
        return try {
            val id = UUID.randomUUID().toString()
            val out = File(audioDir, "$id.media")
            context.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(out).use { outp -> inp.copyTo(outp) }
            } ?: return null
            val rawName = uri.lastPathSegment?.substringAfterLast("/") ?: "مقطع صوتي"
            NaghamTrack(
                id = id,
                name = rawName.substringBeforeLast("."),
                filePath = out.absolutePath,
                size = out.length()
            )
        } catch (_: Exception) {
            null
        }
    }

    fun copyWallpaper(uri: Uri): String? {
        return try {
            val out = File(dir, "player_bg.jpg")
            context.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(out).use { outp -> inp.copyTo(outp) }
            } ?: return null
            out.absolutePath
        } catch (_: Exception) {
            null
        }
    }
}

private fun fmtDur(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val sec = ms / 1000L
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return if (h > 0L) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

private fun fmtHms(ms: Long): String {
    if (ms <= 0L) return "00:00:00"
    val sec = ms / 1000L
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return String.format("%02d:%02d:%02d", h, m, s)
}

@Composable
fun NaghamFullScreen() {
    val context = LocalContext.current
    val store = remember { NaghamLocalStore(context) }

    var tracks by remember { mutableStateOf(store.loadTracks()) }
    var prefs by remember { mutableStateOf(store.loadPrefs()) }
    var viewMode by remember { mutableStateOf("library") } // library | player
    var query by remember { mutableStateOf("") }
    var currentId by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var repeatOne by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0L) }
    var durMs by remember { mutableStateOf(0L) }
    var showTimeBox by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var showWallpaper by remember { mutableStateOf(false) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val active = remember(tracks) { tracks.filter { !it.isTrashed }.sortedByDescending { it.addedAt } }
    val trashed = remember(tracks) { tracks.filter { it.isTrashed }.sortedByDescending { it.addedAt } }
    val visible = remember(active, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) active else active.filter { it.name.lowercase().contains(q) }
    }
    val current = remember(active, currentId) { active.find { it.id == currentId } }

    val mp = remember {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
        }
    }

    fun persist(newTracks: List<NaghamTrack> = tracks, newPrefs: NaghamPrefs = prefs) {
        tracks = newTracks.toMutableList()
        prefs = newPrefs
        store.saveTracks(tracks)
        store.savePrefs(prefs)
    }

    fun applyAudioParams() {
        try {
            val pitchScale = (2.0.pow(prefs.pitchShift / 12.0)).toFloat().coerceIn(0.5f, 2.0f)
            val params = PlaybackParams().apply {
                speed = prefs.speed.coerceIn(0.75f, 1.5f)
                pitch = pitchScale
            }
            val wasPlaying = mp.isPlaying
            mp.playbackParams = params
            if (!wasPlaying) mp.pause()
        } catch (_: Exception) {
        }
    }

    fun saveProgress() {
        val id = currentId ?: return
        val cur = try { mp.currentPosition.toLong().coerceAtLeast(0L) } catch (_: Exception) { posMs }
        val dur = try { mp.duration.toLong().coerceAtLeast(0L) } catch (_: Exception) { durMs }
        posMs = cur
        if (dur > 0L) durMs = dur
        val updated = tracks.map {
            if (it.id == id) it.copy(progressMs = cur, durationMs = if (dur > 0L) dur else it.durationMs) else it
        }
        persist(newTracks = updated, newPrefs = prefs.copy(lastListenedId = id))
    }

    fun startTrack(item: NaghamTrack, openPlayer: Boolean = true) {
        saveProgress()
        val f = File(item.filePath)
        if (!f.exists()) {
            bannerMsg = "الملف غير موجود في التخزين الداخلي"
            return
        }
        try {
            mp.reset()
            mp.setDataSource(f.absolutePath)
            mp.setOnPreparedListener { player ->
                durMs = player.duration.toLong().coerceAtLeast(0L)
                if (item.progressMs > 0L && item.progressMs < durMs) {
                    player.seekTo(item.progressMs.toInt())
                    posMs = item.progressMs
                } else {
                    posMs = 0L
                }
                applyAudioParams()
                player.start()
                isPlaying = true
            }
            mp.setOnCompletionListener { player ->
                if (repeatOne) {
                    player.seekTo(0)
                    player.start()
                } else {
                    val resetTracks = tracks.map { if (it.id == item.id) it.copy(progressMs = 0L) else it }
                    persist(newTracks = resetTracks)
                    val idx = active.indexOfFirst { it.id == item.id }
                    if (active.size > 1 && idx >= 0) {
                        startTrack(active[(idx + 1) % active.size], true)
                    } else {
                        isPlaying = false
                        posMs = 0L
                    }
                }
            }
            mp.prepareAsync()
            currentId = item.id
            persist(newPrefs = prefs.copy(lastListenedId = item.id))
            if (openPlayer) viewMode = "player"
        } catch (_: Exception) {
            bannerMsg = "تعذر تشغيل هذا المقطع"
        }
    }

    fun togglePlay() {
        val target = current ?: active.find { it.id == prefs.lastListenedId } ?: active.firstOrNull()
        if (target == null) {
            bannerMsg = "المكتبة فارغة؛ أضف ملفات صوتية أولاً"
            return
        }
        if (currentId != target.id) {
            startTrack(target, true)
            return
        }
        try {
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
                saveProgress()
            } else {
                applyAudioParams()
                mp.start()
                isPlaying = true
            }
        } catch (_: Exception) {
        }
    }

    fun stepBy(delta: Int) {
        if (active.isEmpty()) return
        val idx = active.indexOfFirst { it.id == currentId }
        val next = if (idx < 0) 0 else ((idx + delta) % active.size + active.size) % active.size
        startTrack(active[next], true)
    }

    fun seekRel(secDelta: Int) {
        if (durMs <= 0L) return
        val target = (posMs + secDelta * 1000L).coerceIn(0L, durMs)
        try {
            mp.seekTo(target.toInt())
            posMs = target
            saveProgress()
        } catch (_: Exception) {
        }
    }

    val pickAudios = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            var added = 0
            var dupes = 0
            val nextList = tracks.toMutableList()
            uris.forEach { uri ->
                val item = store.copyAudio(uri)
                if (item != null) {
                    val isDup = nextList.any {
                        !it.isTrashed && it.name.trim().equals(item.name.trim(), true) && it.size == item.size && item.size > 0L
                    }
                    if (isDup) {
                        nextList.add(item.copy(isTrashed = true))
                        dupes++
                    } else {
                        nextList.add(item)
                        added++
                    }
                }
            }
            persist(newTracks = nextList)
            bannerMsg = if (dupes > 0) "تمت إضافة $added ونقل $dupes مكرر إلى السلة" else "تمت إضافة $added ملفات صوتية"
        }
    }

    val pickBg = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = store.copyWallpaper(uri)
            if (p != null) {
                persist(newPrefs = prefs.copy(wallpaperPath = p))
                showWallpaper = false
                bannerMsg = "تم تحديث صورة واجهة المشغل"
            }
        }
    }

    LaunchedEffect(Unit) {
        val h = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                tick = System.currentTimeMillis()
                if (mp.isPlaying) {
                    posMs = try { mp.currentPosition.toLong() } catch (_: Exception) { posMs }
                    durMs = try { mp.duration.toLong() } catch (_: Exception) { durMs }
                    isPlaying = true
                }
                if (prefs.sleepEndAt > 0L && System.currentTimeMillis() >= prefs.sleepEndAt) {
                    try { if (mp.isPlaying) mp.pause() } catch (_: Exception) {}
                    isPlaying = false
                    saveProgress()
                    persist(newPrefs = prefs.copy(sleepEndAt = 0L))
                    bannerMsg = "انتهى مؤقت النوم وتوقف التشغيل"
                }
                h.postDelayed(this, 500L)
            }
        }
        h.post(r)
    }

    DisposableEffect(Unit) {
        onDispose {
            saveProgress()
            try { mp.release() } catch (_: Exception) {}
        }
    }

    BackHandler(enabled = viewMode != "library" || showSettings || showTrash || showWallpaper) {
        when {
            showSettings -> showSettings = false
            showTrash -> showTrash = false
            showWallpaper -> showWallpaper = false
            else -> {
                saveProgress()
                viewMode = "library"
            }
        }
    }

    val bg = Color(0xFF04060B)
    val card = Color(0xFF0B0F18)
    val gem = Color(0xFF1D263B)
    val gold = Color(0xFFF5DEB3)
    val accent = Color(0xFFD4AF37)
    val sleepLeft = if (prefs.sleepEndAt > tick) prefs.sleepEndAt - tick else 0L

    Column(modifier = Modifier.fillMaxSize().background(bg).padding(12.dp)) {
        if (sleepLeft > 0L) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(14.dp)).background(gem).border(1.dp, accent, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("مؤقت النوم: ${fmtDur(sleepLeft)}", color = gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { persist(newPrefs = prefs.copy(sleepEndAt = 0L)) }) {
                    Text("إلغاء", color = Color(0xFFFECDD3), fontSize = 11.sp)
                }
            }
        }

        if (bannerMsg != null) {
            Surface(
                color = gem,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { bannerMsg = null }
            ) {
                Text(bannerMsg ?: "", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            }
        }

        if (viewMode == "library") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("نغم الأفضل", color = gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("المكتبة الصوتية", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showSettings = true }) { Text("الإعدادات", color = gold, fontSize = 12.sp) }
                    Button(onClick = { pickAudios.launch(arrayOf("audio/*")) }, colors = ButtonDefaults.buttonColors(containerColor = gem)) {
                        Text("استيراد", color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("ابحث عن مقطع صوتي...", color = Color(0xFF94A3B8), fontSize = 13.sp) },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = {
                        val seen = mutableSetOf<String>()
                        var dupCount = 0
                        val next = tracks.map { t ->
                            if (t.isTrashed) t else {
                                val k = "${t.name.trim().lowercase()}_${t.size}"
                                if (!seen.add(k)) { dupCount++; t.copy(isTrashed = true) } else t
                            }
                        }
                        persist(newTracks = next)
                        bannerMsg = if (dupCount > 0) "تم نقل $dupCount مكرر للسلة" else "لا توجد ملفات مكررة"
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("إزالة المكرر", color = gold, fontSize = 11.sp, maxLines = 1) }

                OutlinedButton(onClick = { showTrash = true }, modifier = Modifier.weight(1f)) {
                    Text("السلة (${trashed.size})", color = gold, fontSize = 11.sp, maxLines = 1)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.id }) { item ->
                    val activeNow = item.id == currentId
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if (activeNow) gem else card)
                            .border(1.dp, if (activeNow) accent else Color(0xFF283146), RoundedCornerShape(16.dp))
                            .clickable { startTrack(item, true) }.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.name, color = gold, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val status = if (item.progressMs > 500L) "متابعة ${fmtHms(item.progressMs)}" else "جديد"
                            Text("$status • ${fmtHms(item.durationMs)}", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            if (currentId == item.id) {
                                try { mp.stop(); mp.reset() } catch (_: Exception) {}
                                currentId = null
                                isPlaying = false
                            }
                            persist(newTracks = tracks.map { if (it.id == item.id) it.copy(isTrashed = true) else it })
                            bannerMsg = "نُقل المقطع إلى السلة"
                        }) { Text("حذف", color = Color(0xFFFECDD3), fontSize = 12.sp) }
                    }
                }
            }

            val lastTrack = current ?: active.find { it.id == prefs.lastListenedId }
            if (lastTrack != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(gem).border(1.dp, accent, RoundedCornerShape(16.dp))
                        .clickable { startTrack(lastTrack, true) }.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(lastTrack.name, color = gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("متابعة", color = Color.White, fontSize = 12.sp)
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { saveProgress(); viewMode = "library" }) {
                    Text("المكتبة (${active.size})", color = gold, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { pickAudios.launch(arrayOf("audio/*")) }) { Text("إضافة", color = gold, fontSize = 12.sp) }
                    OutlinedButton(onClick = { showSettings = true }) { Text("⚙", color = gold, fontSize = 12.sp) }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            var swipeSum by remember { mutableFloatStateOf(0f) }
            val bgBmp = remember(prefs.wallpaperPath) {
                prefs.wallpaperPath?.let { p -> File(p).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() } }
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(card).border(1.2.dp, accent, RoundedCornerShape(22.dp))
                    .pointerInput(active.size) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (swipeSum > 80f) stepBy(1) else if (swipeSum < -80f) stepBy(-1)
                                swipeSum = 0f
                            },
                            onHorizontalDrag = { _, d -> swipeSum += d }
                        )
                    }
                    .clickable { showWallpaper = true },
                contentAlignment = Alignment.Center
            ) {
                if (bgBmp != null) {
                    Image(bitmap = bgBmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                        Text("♫", color = gold, fontSize = 36.sp)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(current?.name ?: "اختر مقطعاً", color = gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Canvas(modifier = Modifier.fillMaxWidth().height(30.dp).padding(vertical = 4.dp)) {
                val ph = if (isPlaying) (tick % 6283L) / 1000f else 0f
                val mid = size.height / 2f
                var x = 0f
                while (x + 12f <= size.width) {
                    val nx = x / size.width
                    val env = sin(nx * Math.PI).pow(0.8).toFloat()
                    drawLine(
                        color = gold,
                        start = Offset(x, mid + sin(nx * 10.0 + ph).toFloat() * 9f * env),
                        end = Offset(x + 12f, mid + sin((x + 12f) / size.width * 10.0 + ph).toFloat() * 9f * env),
                        strokeWidth = 3f
                    )
                    x += 12f
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showTimeBox = !showTimeBox }) { Text("ضبط الوقت", color = gold, fontSize = 12.sp) }
                Text("${fmtDur(posMs)} / ${fmtDur(durMs)}", color = gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { repeatOne = !repeatOne }) {
                    Text(if (repeatOne) "تكرار: مفعل" else "تكرار", color = if (repeatOne) Color.White else gold, fontSize = 12.sp)
                }
            }

            if (showTimeBox) {
                var hIn by remember { mutableStateOf("0") }
                var mIn by remember { mutableStateOf("0") }
                var sIn by remember { mutableStateOf("0") }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = hIn, onValueChange = { hIn = it }, label = { Text("س") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = mIn, onValueChange = { mIn = it }, label = { Text("د") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = sIn, onValueChange = { sIn = it }, label = { Text("ث") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        val sec = (hIn.toIntOrNull() ?: 0) * 3600 + (mIn.toIntOrNull() ?: 0) * 60 + (sIn.toIntOrNull() ?: 0)
                        val target = (sec * 1000L).coerceIn(0L, durMs)
                        try { mp.seekTo(target.toInt()); posMs = target; saveProgress() } catch (_: Exception) {}
                    }, colors = ButtonDefaults.buttonColors(containerColor = gem)) { Text("انتقال", color = Color.White, fontSize = 12.sp) }
                }
            }

            val frac = if (durMs > 0L) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f
            Slider(
                value = frac,
                onValueChange = { f ->
                    if (durMs > 0L) {
                        val t = (f * durMs).toLong()
                        posMs = t
                        try { mp.seekTo(t.toInt()) } catch (_: Exception) {}
                    }
                },
                onValueChangeFinished = { saveProgress() }
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { seekRel(-prefs.skipSeconds) }) { Text("-${prefs.skipSeconds}ث", color = gold, fontSize = 11.sp) }
                OutlinedButton(onClick = { stepBy(-1) }) { Text("السابق", color = gold, fontSize = 11.sp) }
                Button(onClick = { togglePlay() }, colors = ButtonDefaults.buttonColors(containerColor = gem)) {
                    Text(if (isPlaying) "إيقاف" else "تشغيل", color = Color.White, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = { stepBy(1) }) { Text("التالي", color = gold, fontSize = 11.sp) }
                OutlinedButton(onClick = { seekRel(prefs.skipSeconds) }) { Text("+${prefs.skipSeconds}ث", color = gold, fontSize = 11.sp) }
            }

            TextButton(onClick = {
                isMuted = !isMuted
                val v = if (isMuted) 0f else 1f
                try { mp.setVolume(v, v) } catch (_: Exception) {}
            }) { Text(if (isMuted) "إلغاء الكتم" else "كتم الصوت", color = gold, fontSize = 12.sp) }
        }
    }

    if (showSettings) {
        var skipTxt by remember { mutableStateOf(prefs.skipSeconds.toString()) }
        var sleepTxt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = Color(0xFF080B12),
            title = { Text("الإعدادات", color = gold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(-2, -1, 1, 2).forEach { p ->
                            Button(
                                onClick = {
                                    persist(newPrefs = prefs.copy(pitchShift = if (prefs.pitchShift == p) 0 else p))
                                    applyAudioParams()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = if (prefs.pitchShift == p) gem else card),
                                modifier = Modifier.weight(1f)
                            ) { Text(if (p > 0) "+$p" else "$p", color = Color.White, fontSize = 11.sp) }
                        }
                    }
                    Text("السرعة: ${String.format("%.2f×", prefs.speed)}", color = gold, fontSize = 12.sp)
                    Slider(value = prefs.speed, onValueChange = { s -> persist(newPrefs = prefs.copy(speed = s)); applyAudioParams() }, valueRange = 0.75f..1.5f)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = skipTxt, onValueChange = { skipTxt = it }, label = { Text("القفز (ث)") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            val sec = skipTxt.toIntOrNull()?.coerceIn(1, 86400) ?: 20
                            persist(newPrefs = prefs.copy(skipSeconds = sec))
                        }, colors = ButtonDefaults.buttonColors(containerColor = gem)) { Text("حفظ", color = Color.White, fontSize = 12.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = sleepTxt, onValueChange = { sleepTxt = it }, placeholder = { Text("مؤقت نوم (د)") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            val mins = sleepTxt.toIntOrNull()
                            if (mins != null && mins > 0) {
                                persist(newPrefs = prefs.copy(sleepEndAt = System.currentTimeMillis() + mins * 60_000L))
                                showSettings = false
                            }
                        }, colors = ButtonDefaults.buttonColors(containerColor = gem)) { Text("بدء", color = Color.White, fontSize = 12.sp) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("إغلاق", color = gold) } }
        )
    }

    if (showTrash) {
        AlertDialog(
            onDismissRequest = { showTrash = false },
            containerColor = Color(0xFF080B12),
            title = { Text("السلة (${trashed.size})", color = gold) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(trashed, key = { it.id }) { t ->
                        Row(modifier = Modifier.fillMaxWidth().background(card).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(t.name, color = gold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = { persist(newTracks = tracks.map { if (it.id == t.id) it.copy(isTrashed = false) else it }) }) {
                                Text("استعادة", color = Color.White, fontSize = 11.sp)
                            }
                            TextButton(onClick = {
                                File(t.filePath).delete()
                                persist(newTracks = tracks.filterNot { it.id == t.id })
                            }) { Text("حذف", color = Color(0xFFFECDD3), fontSize = 11.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTrash = false }) { Text("إغلاق", color = gold) } }
        )
    }

    if (showWallpaper) {
        AlertDialog(
            onDismissRequest = { showWallpaper = false },
            containerColor = Color(0xFF080B12),
            title = { Text("خلفية المشغل", color = gold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickBg.launch("image/*") }, colors = ButtonDefaults.buttonColors(containerColor = gem), modifier = Modifier.fillMaxWidth()) {
                        Text("اختيار صورة", color = Color.White)
                    }
                    if (prefs.wallpaperPath != null) {
                        OutlinedButton(onClick = {
                            prefs.wallpaperPath?.let { File(it).delete() }
                            persist(newPrefs = prefs.copy(wallpaperPath = null))
                            showWallpaper = false
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("إزالة الصورة", color = Color(0xFFFECDD3), fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showWallpaper = false }) { Text("إغلاق", color = gold) } }
        )
    }
}
