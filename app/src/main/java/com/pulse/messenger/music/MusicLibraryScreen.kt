package com.pulse.messenger.music

import com.pulse.messenger.cloud.*

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.content.ComponentName
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.pulse.messenger.cloud.MusicTrackUi
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.content.ContextCompat
import java.util.Locale

private val MusicAccent = Color(0xFF5865E8)
private val MusicInk = Color(0xFF24283A)
private val MusicMuted = Color(0xFF85899D)

@Composable
fun MusicLibraryScreen(gateway: SupabaseGateway, session: SupabaseSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<MusicTrackUi>>(emptyList()) }
    var selected by remember { mutableStateOf<MusicTrackUi?>(null) }
    var nowPlaying by remember { mutableStateOf<MusicTrackUi?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var album by remember { mutableStateOf("") }
    var uploadBusy by remember { mutableStateOf(false) }
    var showMetadataDialog by remember { mutableStateOf(false) }
    var pendingUpload by remember { mutableStateOf<Triple<Uri, String, Long>?>(null) }
    var playlistTitle by remember { mutableStateOf("") }
    var playlistId by remember { mutableStateOf<String?>(null) }
    var playlists by remember { mutableStateOf<List<com.pulse.messenger.cloud.MusicPlaylistUi>>(emptyList()) }
    var playlistTracks by remember { mutableStateOf<List<MusicTrackUi>>(emptyList()) }
    var showPlaylists by remember { mutableStateOf(false) }
    var pendingPlaylistTrack by remember { mutableStateOf<MusicTrackUi?>(null) }
    var recommendations by remember { mutableStateOf(false) }
    var nowPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    val activeQueueState = rememberUpdatedState(if (playlistId != null) playlistTracks else tracks)

    var player by remember { mutableStateOf<MediaController?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var offlineIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var offlineBusyId by remember { mutableStateOf<String?>(null) }
    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PulseMusicService::class.java))
        val controllerFuture = MediaController.Builder(context, token).buildAsync()
        controllerFuture.addListener({
            runCatching { controllerFuture.get() }.onSuccess { player = it }.onFailure { error = it.message ?: "Не удалось подключить системный аудиоплеер." }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            if (controllerFuture.isDone) runCatching { MediaController.releaseFuture(controllerFuture) }
            else controllerFuture.cancel(false)
        }
    }
    DisposableEffect(player) {
        val activePlayer = player ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) { duration = activePlayer.duration.coerceAtLeast(0L) }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                nowPlaying = activeQueueState.value.firstOrNull { it.id == id } ?: nowPlaying
                duration = activePlayer.duration.coerceAtLeast(0L)
                nowPosition = 0L
            }
        }
        activePlayer.addListener(listener)
        onDispose { activePlayer.removeListener(listener) }
    }
    LaunchedEffect(selected?.id, player) {
        val activePlayer = player ?: return@LaunchedEffect
        val track = selected ?: return@LaunchedEffect
        val queue = (if (playlistId != null) playlistTracks else tracks).ifEmpty { listOf(track) }
        val start = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        nowPlaying = track
        activePlayer.setMediaItems(queue.map { item ->
            val uri = OfflineMusicCache.uri(context, item.id) ?: Uri.parse(item.mediaUrl)
            MediaItem.Builder().setMediaId(item.id).setUri(uri).setMimeType(item.mimeType)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).build()).build()
        }, start, 0L)
        activePlayer.shuffleModeEnabled = shuffleEnabled
        activePlayer.repeatMode = repeatMode
        activePlayer.prepare(); activePlayer.playWhenReady = true
    }
    LaunchedEffect(shuffleEnabled, player) { player?.shuffleModeEnabled = shuffleEnabled }
    LaunchedEffect(repeatMode, player) { player?.repeatMode = repeatMode }
    LaunchedEffect(isPlaying, selected?.id, player) {
        val activePlayer = player ?: return@LaunchedEffect
        while (selected != null) {
            nowPosition = activePlayer.currentPosition.coerceAtLeast(0L)
            duration = activePlayer.duration.coerceAtLeast(0L)
            kotlinx.coroutines.delay(500L)
        }
    }

    suspend fun refresh() {
        loading = true
        val result = gateway.listMusicTracks(session, "")
        val playlistResult = gateway.listMusicPlaylists(session)
        tracks = result.value.orEmpty()
        playlists = playlistResult.value.orEmpty()
        offlineIds = (tracks + playlistTracks).map { it.id }.filter { OfflineMusicCache.has(context, it) }.toSet()
        error = result.error ?: playlistResult.error
        if (selected != null) selected = (tracks + playlistTracks).firstOrNull { it.id == selected?.id }
        loading = false
    }
    LaunchedEffect(session.userId) { refresh() }
    LaunchedEffect(playlistId) {
        val id = playlistId ?: run { playlistTracks = emptyList(); return@LaunchedEffect }
        val result = gateway.listMusicPlaylistTracks(session, id)
        playlistTracks = result.value.orEmpty()
        if (result.error != null) error = result.error
    }
    val sourceTracks = if (playlistId != null) playlistTracks else tracks
    val visibleTracks = sourceTracks.filter { query.isBlank() || it.title.contains(query, true) || it.artist.contains(query, true) }
        .let { list -> if (recommendations && playlistId == null) list.sortedByDescending { it.isFavorite } else list }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            uploadBusy = true
            try {
                val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT) ?: "audio/mpeg"
                val info = withContext(Dispatchers.IO) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        Triple(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
                    } finally { retriever.release() }
                }
                pendingUpload = Triple(uri, mime, info.third)
                title = info.first.ifBlank { uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "" }
                artist = info.second
                album = ""
                showMetadataDialog = true
            } catch (e: Exception) { error = e.message ?: "Не удалось прочитать аудиофайл." }
            finally { uploadBusy = false }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Музыка", color = MusicInk, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text("Личная аудиотека · офлайн: ${offlineIds.size}", color = MusicMuted, fontSize = 12.sp)
            }
            FilledTonalButton(onClick = { picker.launch(arrayOf("audio/*")) }, enabled = !uploadBusy) {
                Icon(Icons.Default.Upload, null); Spacer(Modifier.width(5.dp)); Text(if (uploadBusy) "Загрузка…" else "Добавить")
            }
        }
        OutlinedTextField(query, { query = it.take(80) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Поиск по названию или исполнителю") }, leadingIcon = { Icon(Icons.Default.Search, null) })

        (nowPlaying ?: selected)?.let { track ->
            Surface(Modifier.fillMaxWidth(), color = Color(0xFFEDEFFF), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.QueueMusic, null, tint = MusicAccent, modifier = Modifier.size(34.dp))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(track.title, color = MusicInk, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(track.artist, color = MusicMuted, fontSize = 12.sp)
                        }
                        IconButton(onClick = { shuffleEnabled = !shuffleEnabled }) {
                            Icon(Icons.Default.Shuffle, null, tint = if (shuffleEnabled) MusicAccent else MusicMuted)
                        }
                        IconButton(onClick = { repeatMode = when (repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }) {
                            Icon(if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, null,
                                tint = if (repeatMode == Player.REPEAT_MODE_OFF) MusicMuted else MusicAccent)
                        }
                        IconButton(enabled = player?.hasPreviousMediaItem() == true, onClick = { player?.seekToPreviousMediaItem(); player?.play() }) {
                            Icon(Icons.Default.SkipPrevious, null, tint = MusicAccent)
                        }
                        IconButton(enabled = player != null && selected != null, onClick = { if (player?.isPlaying == true) player?.pause() else player?.play() }) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = MusicAccent)
                        }
                        IconButton(enabled = player?.hasNextMediaItem() == true, onClick = { player?.seekToNextMediaItem(); player?.play() }) {
                            Icon(Icons.Default.SkipNext, null, tint = MusicAccent)
                        }
                    }
                    Slider(value = if (duration > 0) nowPosition.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                        onValueChange = { nowPosition = it.toLong(); player?.seekTo(it.toLong()) }, valueRange = 0f..duration.coerceAtLeast(1L).toFloat(), enabled = player != null)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatTime(nowPosition), color = MusicMuted, fontSize = 10.sp); Text(formatTime(duration), color = MusicMuted, fontSize = 10.sp)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(playlistId?.let { playlists.firstOrNull { p -> p.id == it }?.title } ?: if (recommendations) "Подборка по отметкам" else "Библиотека",
                    color = MusicInk, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                Text("${visibleTracks.size} треков", color = MusicMuted, fontSize = 11.sp)
            }
            TextButton(onClick = { recommendations = !recommendations; playlistId = null }) { Text(if (recommendations) "Все" else "Для вас") }
            TextButton(onClick = { showPlaylists = true }) { Text("Плейлисты (${playlists.size})") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        if (visibleTracks.isEmpty() && !loading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.QueueMusic, null, tint = MusicMuted, modifier = Modifier.size(48.dp))
                    Text("В библиотеке пока нет музыки", color = MusicMuted)
                    Text("Добавляйте только аудио, на которое у вас есть необходимые права.", color = MusicMuted, fontSize = 11.sp)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(visibleTracks, key = { it.id }) { track ->
                    Surface(color = if (selected?.id == track.id) Color(0xFFF0F1FF) else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().clickable { selected = track }) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.QueueMusic, null, tint = MusicAccent)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(track.title, color = MusicInk, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text("${track.artist}${track.album?.let { " · $it" }.orEmpty()} · ${formatTime(track.durationMs)}", color = MusicMuted, fontSize = 10.sp, maxLines = 1)
                            }
                            IconButton(enabled = offlineBusyId != track.id, onClick = { scope.launch {
                                if (OfflineMusicCache.has(context, track.id)) {
                                    if (nowPlaying?.id == track.id && isPlaying) {
                                        error = "Сначала остановите воспроизведение этого трека, затем удалите офлайн-копию."
                                    } else if (OfflineMusicCache.delete(context, track.id)) {
                                        offlineIds = offlineIds - track.id
                                        error = "Офлайн-копия удалена."
                                    } else error = "Не удалось удалить офлайн-копию."
                                } else {
                                    if (OfflineMusicCache.totalBytes(context) > 2L * 1024L * 1024L * 1024L - 100L * 1024L * 1024L) {
                                        error = "Офлайн-кэш достиг лимита 2 ГБ. Удалите несколько сохранённых треков."
                                        return@launch
                                    }
                                    offlineBusyId = track.id
                                    val result = gateway.downloadMusicTrackToFile(session, track.id, track.mediaUrl, OfflineMusicCache.file(context, track.id))
                                    offlineBusyId = null
                                    if (result.error != null) error = result.error
                                    else {
                                        offlineIds = offlineIds + track.id
                                        error = "Трек сохранён для прослушивания без сети."
                                    }
                                }
                            } }) {
                                Icon(if (track.id in offlineIds) Icons.Default.DeleteOutline else Icons.Default.Download,
                                    contentDescription = if (track.id in offlineIds) "Удалить офлайн-копию" else "Скачать для офлайн", tint = if (track.id in offlineIds) MusicAccent else MusicMuted)
                            }
                            IconButton(onClick = { scope.launch {
                                val result = gateway.setMusicFavorite(session, track.id, !track.isFavorite)
                                if (result.error != null) error = result.error else refresh()
                            } }) { Icon(if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = if (track.isFavorite) Color(0xFFD94E68) else MusicMuted) }
                            if (playlistId != null) TextButton(onClick = { scope.launch {
                                val result = gateway.removeMusicTrackFromPlaylist(session, playlistId!!, track.id)
                                if (result.error != null) error = result.error else { error = "Трек удалён из плейлиста."; playlistTracks = playlistTracks.filterNot { it.id == track.id } }
                            } }) { Text("Убрать", color = MusicMuted, fontSize = 10.sp) }
                            else if (track.ownerId == session.userId) TextButton(onClick = { scope.launch {
                                val result = gateway.setMusicTrackPublic(session, track.id, !track.isPublic)
                                if (result.error != null) error = result.error else { error = if (track.isPublic) "Трек снова личный." else "Трек опубликован в каталоге Pulse."; refresh() }
                            } }) { Text(if (track.isPublic) "Публичный" else "Личный", color = MusicMuted, fontSize = 10.sp) }
                            if (playlistId == null) TextButton(onClick = { pendingPlaylistTrack = track; showPlaylists = true }) { Text("+", color = MusicAccent) }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(playlistTitle, { playlistTitle = it.take(80) }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Новый плейлист") })
            TextButton(enabled = playlistTitle.isNotBlank(), onClick = { scope.launch {
                val result = gateway.createMusicPlaylist(session, playlistTitle)
                if (result.error != null) error = result.error else { playlistTitle = ""; refresh(); playlistId = result.value; error = "Плейлист создан. Выберите его и добавьте треки." }
            } }) { Text("Создать") }
        }
        Text("Публичный каталог содержит только треки, опубликованные пользователями. Загружайте только материалы, на распространение которых у вас есть права.", color = MusicMuted, fontSize = 10.sp)
    }

    if (showPlaylists) {
        val pending = pendingPlaylistTrack
        AlertDialog(onDismissRequest = { showPlaylists = false; pendingPlaylistTrack = null },
            title = { Text(if (pending == null) "Ваши плейлисты" else "Добавить «${pending.title}»") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (pending == null) TextButton(onClick = { playlistId = null; recommendations = false; showPlaylists = false }) { Text("Вся библиотека") }
                playlists.forEach { playlist ->
                    TextButton(onClick = {
                        if (pending == null) {
                            playlistId = playlist.id; recommendations = false; showPlaylists = false
                        } else scope.launch {
                            val result = gateway.addMusicTrackToPlaylist(session, playlist.id, pending.id)
                            if (result.error != null) error = result.error else error = "Добавлено в «${playlist.title}»."
                            pendingPlaylistTrack = null; showPlaylists = false; refresh()
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("${playlist.title} · ${playlist.trackCount} треков", maxLines = 1)
                    }
                }
                if (playlists.isEmpty()) Text("Плейлистов пока нет. Создайте первый внизу экрана.", color = MusicMuted)
            } },
            confirmButton = { TextButton(onClick = { showPlaylists = false; pendingPlaylistTrack = null }) { Text("Закрыть") } })
    }

    if (showMetadataDialog) {
        AlertDialog(onDismissRequest = { showMetadataDialog = false; pendingUpload = null },
            title = { Text("Информация о треке") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(120) }, label = { Text("Название") }, singleLine = true)
                OutlinedTextField(artist, { artist = it.take(120) }, label = { Text("Исполнитель") }, singleLine = true)
                OutlinedTextField(album, { album = it.take(120) }, label = { Text("Альбом (необязательно)") }, singleLine = true)
                Text("Трек будет загружен как личный. Загружайте только материалы, которые разрешено хранить и передавать.", color = MusicMuted, fontSize = 11.sp)
            } },
            confirmButton = { TextButton(enabled = title.isNotBlank() && artist.isNotBlank(), onClick = {
                val pending = pendingUpload ?: return@TextButton
                showMetadataDialog = false; uploadBusy = true
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(pending.first)?.use { input ->
                            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0
                            while (true) { val n = input.read(buf); if (n < 0) break; total += n; require(total <= 100 * 1024 * 1024) { "Файл больше 100 МБ." }; out.write(buf, 0, n) }
                            out.toByteArray()
                        } } ?: throw IllegalStateException("Не удалось прочитать файл.")
                        val result = gateway.uploadMusicTrack(session, title, artist, album, pending.second, pending.third, bytes)
                        if (result.error != null) error = result.error else { error = "Трек добавлен в библиотеку."; refresh() }
                    } catch (e: Exception) { error = e.message ?: "Ошибка загрузки." }
                    finally { uploadBusy = false; pendingUpload = null }
                }
            }) { Text("Загрузить") } },
            dismissButton = { TextButton(onClick = { showMetadataDialog = false; pendingUpload = null }) { Text("Отмена") } })
    }
}

private fun formatTime(ms: Long): String {
    val sec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
}
