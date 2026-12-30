package com.pulse.messenger

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import com.pulse.messenger.cloud.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val StoryInk = Color(0xFF202431)
private val StoryMuted = Color(0xFF727A8A)
private val StoryAccent = Color(0xFF5865D8)

@Composable
fun StoryComposerDialog(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    friends: List<FriendUi>,
    onDismiss: () -> Unit,
    onPublished: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mediaUri by remember { mutableStateOf<Uri?>(null) }
    var mediaMime by remember { mutableStateOf("") }
    var mediaName by remember { mutableStateOf("story") }
    var caption by remember { mutableStateOf("") }
    val textLayers = remember { mutableStateListOf("") }
    val emojiLayers = remember { mutableStateListOf<String>() }
    val customStickerIds = remember { mutableStateListOf<String>() }
    var showStickerPicker by remember { mutableStateOf(false) }
    var audience by remember { mutableStateOf("friends") }
    val selectedUsers = remember { mutableStateListOf<String>() }
    val excludedUsers = remember { mutableStateListOf<String>() }
    val closeFriends = remember { mutableStateListOf<String>() }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var activeStroke by remember { mutableStateOf<MutableList<Offset>?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var drawingRevision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    var showAudienceOptions by remember { mutableStateOf(true) }

    LaunchedEffect(session.userId) {
        gateway.loadStoryCloseFriends(session).value?.let { ids -> closeFriends.clear(); closeFriends.addAll(ids) }
    }

    fun setPicked(uri: Uri?, fallbackMime: String) {
        if (uri == null) return
        mediaUri = uri
        mediaMime = context.contentResolver.getType(uri) ?: fallbackMime
        mediaName = uri.lastPathSegment?.substringAfterLast('/')?.take(80) ?: "story"
        strokes.clear(); textLayers.clear(); textLayers.add(""); emojiLayers.clear(); customStickerIds.clear()
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { setPicked(it, "image/jpeg") }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { setPicked(it, "video/mp4") }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { setPicked(it, "audio/mp4") }

    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) onError("Для записи голосовой истории требуется разрешение на микрофон.")
        else {
            try {
                val output = File(context.cacheDir, "story_voice_${System.currentTimeMillis()}.m4a")
                val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
                mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mediaRecorder.setAudioEncodingBitRate(96_000)
                mediaRecorder.setAudioSamplingRate(44_100)
                mediaRecorder.setOutputFile(output.absolutePath)
                mediaRecorder.prepare(); mediaRecorder.start()
                recorder = mediaRecorder; recordedFile = output; recording = true
            } catch (e: Exception) { onError(e.message ?: "Не удалось начать запись.") }
        }
    }

    fun stopRecording() {
        val current = recorder
        try { current?.stop() } catch (_: Exception) { recordedFile?.delete(); recordedFile = null }
        try { current?.reset(); current?.release() } catch (_: Exception) { }
        recorder = null; recording = false
        recordedFile?.takeIf { it.exists() && it.length() > 0L }?.let {
            mediaUri = Uri.fromFile(it); mediaMime = "audio/mp4"; mediaName = it.name
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { recorder?.stop() } catch (_: Exception) { }
            try { recorder?.release() } catch (_: Exception) { }
            recordedFile?.delete()
        }
    }

    Dialog(onDismissRequest = { if (!busy) { if (recording) stopRecording(); onDismiss() } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.94f).padding(10.dp), shape = RoundedCornerShape(22.dp), color = Color.White) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Новая история", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = StoryInk, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Default.Close, contentDescription = "Закрыть") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Image, null); Text("Фото") }
                    OutlinedButton(onClick = { videoPicker.launch("video/*") }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.VideoLibrary, null); Text("Видео") }
                    OutlinedButton(onClick = { audioPicker.launch("audio/*") }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.MusicNote, null); Text("Аудио") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (recording) {
                        Text("Идёт запись голоса…", color = Color(0xFFB3261E), modifier = Modifier.weight(1f))
                        Button(onClick = { stopRecording() }) { Icon(Icons.Default.Stop, null); Text("Стоп") }
                    } else {
                        Text("Голосовая история", color = StoryMuted, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { recordPermission.launch(android.Manifest.permission.RECORD_AUDIO) }) {
                            Icon(Icons.Default.Mic, null); Text("Записать")
                        }
                    }
                }
                mediaUri?.let {
                    Surface(color = Color(0xFFF3F4F8), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(when { mediaMime.startsWith("video/") -> Icons.Default.VideoFile; mediaMime.startsWith("audio/") -> Icons.Default.GraphicEq; else -> Icons.Default.Image }, null, tint = StoryAccent)
                            Text(mediaName, color = StoryInk, modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1)
                            IconButton(onClick = { mediaUri = null; mediaMime = "" }) { Icon(Icons.Default.Delete, "Убрать") }
                        }
                    }
                }
                OutlinedTextField(value = caption, onValueChange = { caption = it.take(1000) }, label = { Text("Подпись") }, modifier = Modifier.fillMaxWidth(), maxLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Текстовые слои", color = StoryInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { if (textLayers.size < 5) textLayers.add("") }, enabled = textLayers.size < 5) { Icon(Icons.Default.Add, null); Text("Добавить") }
                }
                textLayers.forEachIndexed { index, value ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value=value,onValueChange={textLayers[index]=it.take(160)},label={Text("Слой ${index+1}")},modifier=Modifier.weight(1f),singleLine=true)
                        if (textLayers.size > 1) IconButton(onClick={textLayers.removeAt(index)}) { Icon(Icons.Default.Delete,null) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Наклейки", color = StoryMuted, fontSize = 11.sp)
                    listOf("❤️","🔥","😂","✨","🌈","🎉","🥰").forEach { emoji ->
                        val selected = emoji in emojiLayers
                        Text(emoji, fontSize = 23.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                            if (selected) emojiLayers.remove(emoji) else if (emojiLayers.size < 7) emojiLayers.add(emoji)
                        }.background(if (selected) Color(0xFFE7E9FF) else Color.Transparent).padding(4.dp))
                    }
                    TextButton(onClick = { strokes.clear(); drawingRevision++ }) { Text("Очистить", fontSize = 10.sp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Стикеры из публичных паков: ${customStickerIds.size}/5", color = StoryMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { showStickerPicker = true }, enabled = customStickerIds.size < 5) { Icon(Icons.Default.StickyNote2, null); Text("Выбрать") }
                }
                if (customStickerIds.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Добавлено", color = StoryMuted, fontSize = 10.sp)
                        customStickerIds.toList().forEach { stickerId ->
                            Text("${stickerId.take(4)}…", color = StoryInk, fontSize = 10.sp)
                            IconButton(onClick = { customStickerIds.remove(stickerId) }, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, null, modifier=Modifier.size(14.dp)) }
                        }
                    }
                }
                Text("Рисование пальцем", color = StoryMuted, fontSize = 11.sp)
                Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF252A38))
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectDragGestures(onDragStart = { point ->
                            val newStroke = mutableListOf(point); strokes.add(newStroke); activeStroke = newStroke; drawingRevision++
                        }, onDrag = { change, _ ->
                            change.consume(); activeStroke?.add(change.position); drawingRevision++
                        }, onDragEnd = { activeStroke = null }, onDragCancel = { activeStroke = null })
                    }
                    .then(Modifier)) {
                    drawingRevision
                    strokes.forEach { points -> points.zipWithNext().forEach { (a,b) -> drawLine(Color.White,a,b,strokeWidth=5f) } }
                    activeStroke?.zipWithNext()?.forEach { (a,b) -> drawLine(Color.Cyan,a,b,strokeWidth=5f) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Кому показывать", fontWeight = FontWeight.SemiBold, color = StoryInk, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showAudienceOptions = !showAudienceOptions }) { Text(if (showAudienceOptions) "Свернуть" else "Настроить") }
                }
                if (showAudienceOptions) {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf("public" to "Все пользователи Pulse", "friends" to "Мои контакты", "close_friends" to "Близкие друзья", "selected" to "Выбранные пользователи").forEach { (value,label) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = audience == value, onClick = { audience = value })
                                Text(label, color = StoryInk, fontSize = 12.sp)
                            }
                        }
                        if (audience == "selected" || audience == "friends") {
                            Text(if (audience == "selected") "Выберите получателей" else "Исключить из контактов", color = StoryMuted, fontSize = 11.sp)
                            friends.forEach { friend ->
                                val selected = if (audience == "selected") friend.id in selectedUsers else friend.id in excludedUsers
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = selected, onCheckedChange = { checked ->
                                        val list = if (audience == "selected") selectedUsers else excludedUsers
                                        if (checked && friend.id !in list) list.add(friend.id) else list.remove(friend.id)
                                    })
                                    Text(friend.displayName, color = StoryInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    if (audience == "friends") TextButton(onClick = {
                                        val enabled = friend.id !in closeFriends
                                        scope.launch { val result = gateway.setStoryCloseFriend(session,friend.id,enabled); if(result.error!=null) onError(result.error) else if(enabled) closeFriends.add(friend.id) else closeFriends.remove(friend.id) }
                                    }) { Text(if (friend.id in closeFriends) "Близкий ✓" else "В близкие", fontSize = 9.sp) }
                                }
                            }
                        }
                        if (audience == "close_friends") {
                            Text("Близких друзей можно отметить в списке контактов.", color = StoryMuted, fontSize = 11.sp)
                            friends.filter { it.id in closeFriends }.forEach { Text("• ${it.displayName}", color = StoryInk, fontSize = 12.sp) }
                        }
                        if (friends.isNotEmpty() && audience != "selected") {
                            Text("Исключения", color = StoryMuted, fontSize = 11.sp)
                            friends.forEach { friend ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = friend.id in excludedUsers, onCheckedChange = { checked -> if (checked) excludedUsers.add(friend.id) else excludedUsers.remove(friend.id) })
                                    Text(friend.displayName, color = StoryInk, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                } else Spacer(Modifier.weight(1f))
                Button(
                    enabled = !busy && mediaUri != null && !recording,
                    onClick = {
                        val uri = mediaUri ?: return@Button
                        busy = true
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { input ->
                                    val out = java.io.ByteArrayOutputStream(); val buffer=ByteArray(64*1024); var total=0
                                    while(true){ val n=input.read(buffer); if(n<0) break; total+=n; if(total>50*1024*1024) throw IllegalArgumentException("Файл истории больше 50 МБ"); out.write(buffer,0,n) }; out.toByteArray()
                                } ?: throw IllegalStateException("Не удалось прочитать файл") }
                                val textRows = JSONArray()
                                textLayers.map(String::trim).filter(String::isNotBlank).forEachIndexed { index, text ->
                                    textRows.put(JSONObject().put("text", text).put("position", index).put("color", "#FFFFFF"))
                                }
                                val emojiRows = JSONArray()
                                emojiLayers.forEachIndexed { index, emoji -> emojiRows.put(JSONObject().put("emoji", emoji).put("position", index)) }
                                val stickerRows = JSONArray()
                                customStickerIds.forEach { stickerRows.put(it) }
                                val overlay = JSONObject()
                                    .put("text", textLayers.firstOrNull().orEmpty())
                                    .put("emoji", emojiLayers.firstOrNull().orEmpty())
                                    .put("textLayers", textRows)
                                    .put("emojiLayers", emojiRows)
                                    .put("stickers", stickerRows)
                                val strokeRows=JSONArray()
                                strokes.forEach { stroke ->
                                    val line=JSONArray(); stroke.forEach { point ->
                                        val nx=if(canvasSize.width>0) point.x/canvasSize.width else 0f
                                        val ny=if(canvasSize.height>0) point.y/canvasSize.height else 0f
                                        line.put(JSONArray().put(nx.toDouble()).put(ny.toDouble()))
                                    }; if(line.length()>1) strokeRows.put(line)
                                }
                                overlay.put("strokes",strokeRows)
                                val result=gateway.createStoryMedia(session,mediaName,mediaMime,bytes,audience,selectedUsers.toSet(),excludedUsers.toSet(),caption,overlay)
                                if(result.error!=null) onError(result.error) else { recordedFile?.delete(); onPublished(); onDismiss() }
                            } catch(e:Exception){ onError(e.message?:"Не удалось опубликовать историю.") }
                            finally { busy=false }
                        }
                    }, modifier = Modifier.fillMaxWidth()
                ) { if(busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Icon(Icons.Default.Send,null); Text(if(busy) "Публикация…" else "Опубликовать") }
            }
        }
    }
    if (showStickerPicker) {
        StickerPickerDialog(
            gateway = gateway, session = session,
            onDismiss = { showStickerPicker = false },
            onSend = { value ->
                if (value.startsWith("pulse-sticker:")) {
                    val id = value.substringAfter("pulse-sticker:").take(64)
                    if (id.isNotBlank() && id !in customStickerIds && customStickerIds.size < 5) customStickerIds.add(id)
                } else if (value.isNotBlank() && value !in emojiLayers && emojiLayers.size < 7) emojiLayers.add(value)
                showStickerPicker = false
            },
            onError = onError
        )
    }
}

@Composable
fun StoryViewerDialog(
    story: StoryUi,
    gateway: SupabaseGateway,
    session: SupabaseSession,
    replies: List<StoryReplyUi>,
    viewers: List<StoryViewerUi>,
    onDismiss: () -> Unit,
    onReply: (String) -> Unit,
    onReact: (String) -> Unit,
    onArchive: () -> Unit,
    onLoadViewers: () -> Unit
) {
    var reply by remember(story.id) { mutableStateOf("") }
    var showViewers by remember(story.id) { mutableStateOf(false) }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.96f).padding(8.dp),shape=RoundedCornerShape(22.dp),color=Color(0xFF121521)) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(story.authorName,color=Color.White,fontWeight=FontWeight.Bold)
                        Text(if(story.isMine) "Ваша история · ${story.viewsCount} просмотров" else "История · 24 часа",color=Color.LightGray,fontSize=10.sp)
                    }
                    if(story.isMine) {
                        IconButton(onClick=onLoadViewers){Icon(Icons.Default.Visibility,color=Color.White,contentDescription="Зрители")}
                        IconButton(onClick=onArchive){Icon(Icons.Default.Archive,color=Color.White,contentDescription="В архив")}
                    }
                    IconButton(onClick=onDismiss){Icon(Icons.Default.Close,color=Color.White,contentDescription="Закрыть")}
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black),contentAlignment=Alignment.Center) {
                    when {
                        story.mediaType.startsWith("video/") -> StoryPlayer(story.mediaUrl, audioOnly=false)
                        story.mediaType.startsWith("audio/") -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                            Icon(Icons.Default.GraphicEq,null,tint=Color.White,modifier=Modifier.size(80.dp))
                            Text("Голосовая история",color=Color.White)
                            StoryPlayer(story.mediaUrl,audioOnly=true)
                        }
                        else -> StoryImage(story.mediaUrl,Modifier.fillMaxSize())
                    }
                    StoryOverlay(story.overlayData, gateway, session, Modifier.fillMaxSize())
                    if(story.caption.isNotBlank()) Text(story.caption,color=Color.White,fontSize=14.sp,fontWeight=FontWeight.SemiBold,
                        modifier=Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x66000000)).padding(12.dp))
                }
                if(showViewers) {
                    Text("Зрители (${viewers.size})",color=Color.White,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=6.dp))
                    Column(Modifier.heightIn(max=120.dp).verticalScroll(rememberScrollState())) {
                        viewers.forEach { Text(it.displayName+(it.username?.let{" · @$it"}?:""),color=Color.LightGray,fontSize=12.sp) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly) {
                    listOf("❤️","😂","😍","🔥","👏","😮","😢").forEach { emoji ->
                        Text(emoji,fontSize=25.sp,modifier=Modifier.clip(RoundedCornerShape(8.dp)).background(if(story.myReaction==emoji) Color(0xFF414B76) else Color.Transparent).clickable{onReact(emoji)}.padding(4.dp))
                    }
                    if(story.reactionsCount>0) Text("${story.reactionsCount}",color=Color.White,fontSize=10.sp)
                }
                if(!story.isMine) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        OutlinedTextField(value=reply,onValueChange={reply=it.take(1000)},modifier=Modifier.weight(1f),placeholder={Text("Ответить на историю…",color=Color.LightGray)},maxLines=2)
                        IconButton(enabled=reply.isNotBlank(),onClick={onReply(reply);reply=""}){Icon(Icons.Default.Send,null,tint=Color.White)}
                    }
                } else {
                    Text("Ответы (${replies.size})",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=12.sp)
                    Column(Modifier.heightIn(max=100.dp).verticalScroll(rememberScrollState())) {
                        replies.forEach { Text("${it.authorName}: ${it.body}",color=Color.LightGray,fontSize=11.sp,modifier=Modifier.padding(vertical=3.dp)) }
                    }
                    TextButton(onClick={showViewers=!showViewers}){Text(if(showViewers) "Скрыть зрителей" else "Список зрителей",color=Color.White)}
                }
            }
        }
    }
}

@Composable
fun StoryArchiveDialog(
    stories: List<StoryArchiveUi>,
    onDismiss: () -> Unit,
    onRepublish: (String) -> Unit
) {
    AlertDialog(onDismissRequest=onDismiss,title={Text("Архив историй")},text={
        if(stories.isEmpty()) Text("Сохранённых историй пока нет.") else LazyColumn(Modifier.heightIn(max=480.dp)) {
            items(stories,key={it.id}) { item ->
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE9EBF4)),contentAlignment=Alignment.Center) {
                        if(item.mediaType.startsWith("video/")) Icon(Icons.Default.PlayCircle,null,tint=StoryAccent,modifier=Modifier.size(28.dp))
                        else if(item.mediaType.startsWith("audio/")) Icon(Icons.Default.GraphicEq,null,tint=StoryAccent,modifier=Modifier.size(28.dp))
                        else StoryImage(item.mediaUrl,Modifier.fillMaxSize(),crop=true)
                    }
                    Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
                        Text(item.caption.ifBlank { item.mediaType.substringBefore('/') },fontWeight=FontWeight.SemiBold,fontSize=12.sp)
                        Text("${item.viewsCount} просмотров",color=StoryMuted,fontSize=10.sp)
                    }
                    TextButton(onClick={onRepublish(item.id)}){Text("Повторить")}
                }
            }
        }
    },confirmButton={TextButton(onClick=onDismiss){Text("Закрыть")}})
}


@Composable
private fun StoryImage(url:String,modifier:Modifier,crop:Boolean=false) {
    val context=LocalContext.current
    val loader= remember { ImageLoader.Builder(context).components { add(GifDecoder.Factory()) }.build() }
    AsyncImage(model=url,imageLoader=loader,contentDescription="История",contentScale=if(crop) ContentScale.Crop else ContentScale.Fit,modifier=modifier)
}

@Composable
private fun StoryPlayer(url:String,audioOnly:Boolean,heightOverride:Int?=null) {
    val context= LocalContext.current
    val player= remember(url) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(url)); repeatMode=Player.REPEAT_MODE_OFF; prepare(); playWhenReady=!audioOnly } }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(factory={ ctx -> PlayerView(ctx).apply { this.player=player; useController=true; resizeMode=if(audioOnly) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_FIT } },modifier=Modifier.fillMaxWidth().height((heightOverride ?: if(audioOnly) 84 else 460).dp))
}

@Composable
private fun StoryOverlay(data:JSONObject,gateway:SupabaseGateway,session:SupabaseSession,modifier:Modifier=Modifier) {
    val legacyText=data.optString("text")
    val legacyEmoji=data.optString("emoji")
    val textRows=data.optJSONArray("textLayers")?:JSONArray()
    val emojiRows=data.optJSONArray("emojiLayers")?:JSONArray()
    val stickerRows=data.optJSONArray("stickers")?:JSONArray()
    val strokes=data.optJSONArray("strokes")?:JSONArray()
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            for(i in 0 until strokes.length()) {
                val line=strokes.optJSONArray(i)?:continue
                var previous:Offset?=null
                for(j in 0 until line.length()) {
                    val pair=line.optJSONArray(j)?:continue
                    val point=Offset(pair.optDouble(0).toFloat()*size.width,pair.optDouble(1).toFloat()*size.height)
                    previous?.let { drawLine(Color.White,it,point,strokeWidth=5f) }
                    previous=point
                }
            }
        }
        val texts=(0 until textRows.length()).mapNotNull { i -> textRows.optJSONObject(i)?.optString("text")?.takeIf(String::isNotBlank) }
            .ifEmpty { listOfNotNull(legacyText.takeIf(String::isNotBlank)) }
        if(texts.isNotEmpty()) Column(Modifier.align(Alignment.TopCenter).padding(18.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            texts.forEach { Text(it,color=Color.White,fontSize=25.sp,fontWeight=FontWeight.Bold) }
        }
        val emojis=(0 until emojiRows.length()).mapNotNull { i -> emojiRows.optJSONObject(i)?.optString("emoji")?.takeIf(String::isNotBlank) }
            .ifEmpty { listOfNotNull(legacyEmoji.takeIf(String::isNotBlank)) }
        if(emojis.isNotEmpty()) Row(Modifier.align(Alignment.Center),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            emojis.forEach { Text(it,fontSize=40.sp) }
        }
        if(stickerRows.length()>0) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp),horizontalArrangement=Arrangement.Center) {
            for (i in 0 until minOf(stickerRows.length(),5)) {
                val id=stickerRows.optString(i).takeIf { it.isNotBlank() && it!="null" } ?: continue
                StoryCustomSticker(gateway,session,id)
            }
        }
    }
}

@Composable
private fun StoryCustomSticker(gateway:SupabaseGateway,session:SupabaseSession,stickerId:String) {
    var asset by remember(stickerId) { mutableStateOf<StickerMediaUi?>(null) }
    LaunchedEffect(stickerId,session.userId) { asset=gateway.loadStickerMedia(session,stickerId).value }
    val value=asset
    if(value!=null) {
        Box(Modifier.size(76.dp).padding(3.dp),contentAlignment=Alignment.Center) {
            if(value.mimeType.startsWith("video/")) StoryPlayer(value.mediaUrl,audioOnly=false,heightOverride=70)
            else StoryImage(value.mediaUrl,Modifier.fillMaxSize())
        }
    }
}
