package com.example.m3musicplayer

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay

data class LyricLine(val timeMs: Long?, val text: String)

data class TrackInfo(
    val uri: Uri,
    val title: String,
    val artist: String,
    val cover: Bitmap?,
    val lyrics: List<LyricLine>
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            M3MusicPlayerApp()
        }
    }
}

@Composable
fun M3MusicPlayerApp() {
    val context = LocalContext.current
    val darkColors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context)
    } else {
        darkColorScheme(
            primary = Color(0xFFD0BCFF),
            onPrimary = Color(0xFF381E72),
            primaryContainer = Color(0xFF4F378B),
            onPrimaryContainer = Color(0xFFEADDFF),
            surface = Color(0xFF1C1B1F),
            background = Color(0xFF141218)
        )
    }

    MaterialTheme(colorScheme = darkColors) {
        MusicPlayerScreen()
    }
}

@Composable
fun MusicPlayerScreen() {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var tracks by remember { mutableStateOf<List<TrackInfo>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showLyrics by remember { mutableStateOf(false) }

    // Connect to background PlaybackService
    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val mc = future.get()
            controller = mc
            mc.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    currentIndex = mc.currentMediaItemIndex.coerceAtLeast(0)
                }
            })
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            MediaController.releaseFuture(future)
        }
    }

    // Update seek position while playing
    LaunchedEffect(controller, isPlaying) {
        while (true) {
            controller?.let {
                positionMs = it.currentPosition.coerceAtLeast(0L)
                durationMs = it.duration.coerceAtLeast(0L)
            }
            delay(300)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val loaded = uris.map { readTrackMetadata(context, it) }
        val updated = tracks + loaded
        tracks = updated
        controller?.let { mc ->
            val items = loaded.map { t ->
                MediaItem.Builder()
                    .setUri(t.uri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(t.title)
                            .setArtist(t.artist)
                            .build()
                    )
                    .build()
            }
            mc.addMediaItems(items)
            if (mc.mediaItemCount == loaded.size) {
                mc.prepare()
                mc.play()
            }
        }
    }

    val lrcPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || tracks.isEmpty()) return@rememberLauncherForActivityResult
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
        val parsed = parseLrc(text)
        tracks = tracks.toMutableList().also { list ->
            list[currentIndex] = list[currentIndex].copy(lyrics = parsed)
        }
        showLyrics = true
    }

    val currentTrack = tracks.getOrNull(currentIndex)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Dynamic blurred album cover background
        if (currentTrack?.cover != null) {
            Image(
                bitmap = currentTrack.cover.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(60.dp)
                    .alpha(0.45f)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                MaterialTheme.colorScheme.background
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("M3 Player", style = MaterialTheme.typography.titleMedium, color = Color.White)
                }
                FilledTonalButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }) {
                    Icon(Icons.Rounded.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Songs")
                }
            }

            Spacer(Modifier.height(20.dp))

            // Stage: Cover Art OR Synced Lyrics
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
            ) {
                if (showLyrics) {
                    LyricsStage(
                        lyrics = currentTrack?.lyrics.orEmpty(),
                        positionMs = positionMs,
                        onSeek = { ms -> controller?.seekTo(ms) },
                        onLoadLrc = { lrcPicker.launch(arrayOf("text/*", "application/octet-stream")) }
                    )
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        if (currentTrack?.cover != null) {
                            Image(
                                bitmap = currentTrack.cover.asImageBitmap(),
                                contentDescription = "Album cover",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(88.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = currentTrack?.title ?: "No song selected",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = currentTrack?.artist ?: "Tap Add Songs to pick audio",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(12.dp))

            val progress = if (durationMs > 0) positionMs.toFloat() / durationMs.toFloat() else 0f
            Slider(
                value = progress.coerceIn(0f, 1f),
                onValueChange = { frac ->
                    if (durationMs > 0) controller?.seekTo((frac * durationMs).toLong())
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatMs(positionMs), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                Text(formatMs(durationMs), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
            }

            Spacer(Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                FilledTonalIconButton(
                    onClick = { controller?.seekToPrevious() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
                }

                FloatingActionButton(
                    onClick = {
                        controller?.let { if (it.isPlaying) it.pause() else it.play() }
                    },
                    shape = if (isPlaying) CircleShape else RoundedCornerShape(22.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(72.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play or Pause",
                        modifier = Modifier.size(36.dp)
                    )
                }

                FilledTonalIconButton(
                    onClick = { controller?.seekToNext() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
                }
            }

            Spacer(Modifier.height(14.dp))

            FilledTonalButton(
                onClick = { showLyrics = !showLyrics },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Lyrics, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (showLyrics) "Show Cover" else "Lyrics")
            }
        }
    }
}

@Composable
fun LyricsStage(
    lyrics: List<LyricLine>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onLoadLrc: () -> Unit
) {
    val listState = rememberLazyListState()
    val activeIdx = remember(lyrics, positionMs) {
        lyrics.indexOfLast { it.timeMs != null && it.timeMs <= positionMs + 150 }
    }

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) listState.animateScrollToItem(activeIdx)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Lyrics", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onLoadLrc) { Text("Load .LRC") }
        }

        if (lyrics.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No lyrics yet. Tap Load .LRC to pick a synced lyrics file.",
                    color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(lyrics) { idx, line ->
                    val isActive = idx == activeIdx || line.timeMs == null
                    Text(
                        text = line.text,
                        fontSize = if (isActive) 19.sp else 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isActive) Color.White else Color.White.copy(alpha = 0.4f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = line.timeMs != null) {
                                line.timeMs?.let(onSeek)
                            }
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

fun readTrackMetadata(context: Context, uri: Uri): TrackInfo {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
            ?: "Unknown Track"
        val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Your Device"
        val artBytes = retriever.embeddedPicture
        val cover = artBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        TrackInfo(uri = uri, title = title, artist = artist, cover = cover, lyrics = emptyList())
    } catch (_: Exception) {
        TrackInfo(uri = uri, title = "Audio Track", artist = "Your Device", cover = null, lyrics = emptyList())
    } finally {
        retriever.release()
    }
}

fun parseLrc(raw: String): List<LyricLine> {
    val regex = Regex("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")
    val timed = mutableListOf<LyricLine>()
    val plain = mutableListOf<LyricLine>()

    for (line in raw.lines()) {
        val matches = regex.findAll(line).toList()
        val text = line.replace(regex, "").trim()
        if (matches.isNotEmpty() && text.isNotEmpty()) {
            for (m in matches) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val msStr = m.groupValues[3].padEnd(3, '0')
                val ms = if (msStr.isNotEmpty()) msStr.toLong() else 0L
                timed.add(LyricLine(min * 60_000 + sec * 1000 + ms, text))
            }
        } else if (text.isNotEmpty() && !text.startsWith("[")) {
            plain.add(LyricLine(null, text))
        }
    }
    return if (timed.isNotEmpty()) timed.sortedBy { it.timeMs } else plain
}

fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0L)
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}
