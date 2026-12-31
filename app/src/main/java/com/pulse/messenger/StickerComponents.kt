package com.pulse.messenger

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.StickerAssetPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val StickerAccent = Color(0xFF5865D8)
private val StickerInk = Color(0xFF202431)
private val StickerMuted = Color(0xFF727A8A)

private data class PendingStickerAsset(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val width: Int,
    val height: Int
)

@Composable
fun StickerPickerDialog(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
    onError: (String) -> Unit,
    asReaction: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageLoader = remember { ImageLoader.Builder(context).components { add(GifDecoder.Factory()) }.build() }
    var query by remember { mutableStateOf("") }
    var packs by remember { mutableStateOf<List<StickerPackUi>>(emptyList()) }
    var selectedPack by remember { mutableStateOf<StickerPackUi?>(null) }
    var stickers by remember { mutableStateOf<List<StickerUi>>(emptyList()) }
    var stateStickers by remember { mutableStateOf<List<StickerUi>>(emptyList()) }
    var tab by remember { mutableStateOf("packs") }
    var loading by remember { mutableStateOf(false) }
    var showCreatePack by remember { mutableStateOf(false) }
    var newPackTitle by remember { mutableStateOf("") }
    var newPackDescription by remember { mutableStateOf("") }
    var newPackPublic by remember { mutableStateOf(true) }
    var uploadBusy by remember { mutableStateOf(false) }
    var selectedEmoji by remember { mutableStateOf("") }
    var pendingAsset by remember { mutableStateOf<PendingStickerAsset?>(null) }
    var cropSquare by remember { mutableStateOf(true) }
    var gifItems by remember { mutableStateOf<List<GifSearchItem>>(emptyList()) }
    var showRenamePack by remember { mutableStateOf(false) }
    var renameTitle by remember { mutableStateOf("") }
    var renameDescription by remember { mutableStateOf("") }
    var animationUri by remember { mutableStateOf<Uri?>(null) }
    var animationFileName by remember { mutableStateOf("animated-sticker.mp4") }
    var animationDurationMs by remember { mutableLongStateOf(0L) }
    var animationRange by remember { mutableStateOf(0f..0f) }
    var showAnimationEditor by remember { mutableStateOf(false) }

    suspend fun refreshCatalog() {
        loading = true
        val result = gateway.listStickerCatalog(session, query)
        if (result.error != null) onError(result.error) else packs = result.value.orEmpty()
        loading = false
    }
    suspend fun loadPack(pack: StickerPackUi) {
        selectedPack = pack; tab = "pack"; loading = true
        val result = gateway.loadStickersForPack(session, pack.id)
        if (result.error != null) onError(result.error) else stickers = result.value.orEmpty()
        loading = false
    }
    suspend fun loadState(which: String) {
        loading = true
        val result = gateway.loadMyStickerState(session, which)
        if (result.error != null) onError(result.error) else stateStickers = result.value.orEmpty()
        loading = false
    }

    LaunchedEffect(session.userId) { refreshCatalog() }
    LaunchedEffect(query) {
        kotlinx.coroutines.delay(250)
        refreshCatalog()
    }
    LaunchedEffect(query, tab) {
        if (tab == "gif" && query.trim().length >= 2) {
            kotlinx.coroutines.delay(300)
            loading = true
            val result = gateway.searchGifs(session, query)
            gifItems = result.value.orEmpty()
            if (result.error != null) onError(result.error)
            loading = false
        } else if (tab == "gif") gifItems = emptyList()
    }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val pack = selectedPack ?: return@rememberLauncherForActivityResult
        if (uri != null) scope.launch {
            uploadBusy = true
            try {
                val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT) ?: "image/webp"
                require(mime in StickerAssetPolicy.supportedMimeTypes) { "Поддерживаются PNG, WebP, JPEG, GIF, WebM и MP4." }
                if (mime.startsWith("video/")) {
                    val duration = com.pulse.messenger.media.MediaPreparation.readVideoDurationMs(context, uri)
                    require(duration in 1000L..30_000L) { "Для анимированного видео-стикера выберите ролик длительностью от 1 до 30 секунд." }
                    animationUri = uri
                    animationFileName = uri.lastPathSegment?.substringAfterLast('/')?.take(100) ?: "animated-sticker.mp4"
                    animationDurationMs = duration
                    animationRange = 0f..minOf(duration, 8_000L).toFloat()
                    showAnimationEditor = true
                    selectedEmoji = ""
                    return@launch
                }
                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { input ->
                    val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(32*1024); var total=0
                    while(true){ val n=input.read(buffer); if(n<0) break; total+=n; if(total>StickerAssetPolicy.MAX_FILE_BYTES) throw IllegalArgumentException("Стикер больше 5 МБ"); out.write(buffer,0,n) }
                    out.toByteArray()
                } } ?: throw IllegalStateException("Не удалось прочитать файл")
                val dimensions = withContext(Dispatchers.IO) {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                    if(options.outWidth !in 1..StickerAssetPolicy.MAX_DIMENSION || options.outHeight !in 1..StickerAssetPolicy.MAX_DIMENSION)
                        throw IllegalArgumentException("Размер изображения-стикера не должен превышать 2048×2048 px")
                    options.outWidth to options.outHeight
                }
                pendingAsset = PendingStickerAsset(uri, uri.lastPathSegment?.substringAfterLast('/')?.take(100) ?: "sticker", mime, bytes, dimensions.first, dimensions.second)
                cropSquare = mime in setOf("image/png","image/jpeg","image/webp")
                selectedEmoji = ""
            } catch (e: Exception) { onError(e.message ?: "Не удалось прочитать стикер.") }
            finally { uploadBusy = false }
        }
    }

    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.82f).padding(10.dp),shape=RoundedCornerShape(22.dp),color=Color.White) {
            Column(Modifier.fillMaxSize().padding(15.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Стикеры",fontSize=21.sp,fontWeight=FontWeight.Bold,color=StickerInk,modifier=Modifier.weight(1f))
                    IconButton(onClick=onDismiss){Icon(Icons.Default.Close,"Закрыть")}
                }
                OutlinedTextField(value=query,onValueChange={query=it.take(80)},modifier=Modifier.fillMaxWidth(),singleLine=true,
                    placeholder={Text("Поиск публичных паков")},leadingIcon={Icon(Icons.Default.Search,null)})
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf("packs" to "Каталог","recent" to "Недавние","favorites" to "Избранное","gif" to "GIF","emoji" to "Emoji").forEach { (value,label) ->
                        FilterChip(selected=tab==value,onClick={tab=value;selectedPack=null;when(value){"packs"->scope.launch{refreshCatalog()};"recent","favorites"->scope.launch{loadState(value)};else->Unit}},label={Text(label)})
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick={showCreatePack=true}){Icon(Icons.Default.AddBox,"Создать пак",tint=StickerAccent)}
                }
                when(tab) {
                    "gif" -> {
                        if (query.trim().length < 2) Text("Введите минимум два символа для поиска GIF. Каталог предоставляется Tenor.", color=StickerMuted, fontSize=12.sp)
                        Text("GIF powered by Tenor", color=StickerMuted, fontSize=9.sp)
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (gifItems.isEmpty() && query.trim().length >= 2 && !loading) Text("GIF не найдены.", color=StickerMuted, fontSize=12.sp)
                        LazyVerticalGrid(columns=GridCells.Fixed(3), modifier=Modifier.weight(1f), contentPadding=PaddingValues(3.dp), horizontalArrangement=Arrangement.spacedBy(7.dp), verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(gifItems, key={it.id}) { gif ->
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFF5F6FA)).clickable {
                                    onSend("pulse-gif-url:${gif.mediaUrl}"); onDismiss()
                                }.padding(5.dp)) {
                                    AsyncImage(model=gif.mediaUrl, imageLoader=imageLoader, contentDescription="GIF ${gif.title}", modifier=Modifier.fillMaxWidth().height(78.dp))
                                    Text(gif.title.ifBlank { "GIF" }, color=StickerMuted, fontSize=9.sp, maxLines=1)
                                }
                            }
                        }
                    }
                    "emoji" -> {
                        val builtIn = listOf("😀","😃","😄","😁","😆","😅","😂","🤣","🥰","😍","😘","😎","🤔","🤗","😭","😡","👍","👎","👏","🙌","🙏","🔥","💯","🎉","❤️","💔","✨","🌈","🚀","☕")
                        LazyVerticalGrid(columns=GridCells.Fixed(5),modifier=Modifier.weight(1f),contentPadding=PaddingValues(3.dp),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(builtIn) { emoji ->
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF5F6FA)).clickable { onSend(emoji); onDismiss() },contentAlignment=Alignment.Center) {
                                    Text(emoji,fontSize=30.sp)
                                }
                            }
                        }
                    }
                    "packs" -> {
                        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(packs.isEmpty()&&!loading) Text("Публичных паков пока нет. Создайте свой!",color=StickerMuted,fontSize=12.sp)
                        Column(Modifier.weight(1f).fillMaxWidth()) {
                            packs.forEach { pack ->
                                Row(Modifier.fillMaxWidth().clickable { scope.launch { loadPack(pack) } }.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Surface(color=Color(0xFFE9EBFF),shape=RoundedCornerShape(12.dp),modifier=Modifier.size(42.dp)){Box(contentAlignment=Alignment.Center){Icon(Icons.Default.StickyNote2,null,tint=StickerAccent)}}
                                    Column(Modifier.weight(1f).padding(horizontal=9.dp)) {
                                        Text(pack.title,color=StickerInk,fontWeight=FontWeight.SemiBold,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Text("${pack.stickerCount} стикеров · ${pack.creatorName}",color=StickerMuted,fontSize=10.sp,maxLines=1)
                                    }
                                    if(pack.isInstalled) TextButton(onClick={scope.launch{val r=gateway.setStickerPackInstalled(session,pack.id,false);if(r.error!=null)onError(r.error) else refreshCatalog()}}){Text("Убрать",fontSize=10.sp)}
                                    else TextButton(onClick={scope.launch{val r=gateway.setStickerPackInstalled(session,pack.id,true);if(r.error!=null)onError(r.error) else {refreshCatalog();loadPack(pack)}}}){Text("Добавить",fontSize=10.sp)}
                                }
                                HorizontalDivider(color=Color(0xFFE7EAF0))
                            }
                        }
                    }
                    "pack" -> {
                        val pack=selectedPack
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={tab="packs";selectedPack=null;scope.launch{refreshCatalog()}}){Icon(Icons.Default.ArrowBack,null);Text("Паки")}
                            Text(pack?.title.orEmpty(),color=StickerInk,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f),maxLines=1)
                            if(pack?.creatorId==session.userId) {
                                TextButton(onClick={ renameTitle = pack.title; renameDescription = pack.description; showRenamePack = true }) { Icon(Icons.Default.Edit,null); Text("Изменить") }
                                TextButton(enabled=!uploadBusy,onClick={uploadPicker.launch(arrayOf("image/*","video/*"))}) { Icon(Icons.Default.Add,null);Text("Добавить") }
                            }
                        }
                        if(loading||uploadBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(stickers.isEmpty()&&!loading) Text("В этом паке пока нет стикеров.",color=StickerMuted,fontSize=12.sp)
                        LazyVerticalGrid(columns=GridCells.Fixed(4),modifier=Modifier.weight(1f),contentPadding=PaddingValues(3.dp),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(stickers,key={it.id}) { sticker ->
                                StickerTile(sticker,imageLoader,onClick={
                                    if(pack?.isPublic==true) {
                                        scope.launch { gateway.recordStickerUsed(session,sticker.id) }
                                        onSend(if (asReaction) "sticker:${sticker.id}" else "pulse-sticker:${sticker.id}")
                                        onDismiss()
                                    } else onError("Личный пак хранится только у вас. Опубликуйте пак, чтобы отправлять его стикеры другим участникам.")
                                },onFavorite={favorite -> scope.launch {
                                    val result=gateway.setStickerFavorite(session,sticker.id,favorite)
                                    if(result.error!=null) onError(result.error) else loadPack(pack!!)
                                }},onDelete=if(pack?.creatorId==session.userId) ({ scope.launch {
                                    val removed=gateway.deleteSticker(session,sticker.id)
                                    if(removed.error!=null) onError(removed.error) else loadPack(pack!!)
                                } }) else null)
                            }
                        }
                    }
                    else -> {
                        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(stateStickers.isEmpty()&&!loading) Text(if(tab=="favorites") "Избранных стикеров пока нет." else "Недавно отправленных стикеров пока нет.",color=StickerMuted,fontSize=12.sp)
                        LazyVerticalGrid(columns=GridCells.Fixed(4),modifier=Modifier.weight(1f),contentPadding=PaddingValues(3.dp),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(stateStickers,key={it.id}) { sticker -> StickerTile(sticker,imageLoader,onClick={
                                if(sticker.isPublic){ scope.launch{gateway.recordStickerUsed(session,sticker.id)};onSend(if(asReaction) "sticker:${sticker.id}" else "pulse-sticker:${sticker.id}");onDismiss() }
                                else onError("Это ваш личный стикер. Опубликуйте пак, чтобы отправлять его в чаты.")
                            },onFavorite={favorite->scope.launch{val r=gateway.setStickerFavorite(session,sticker.id,favorite);if(r.error!=null)onError(r.error) else loadState(tab)}}) }
                        }
                    }
                }
                Text("Анимированные GIF/WebP и короткие видео-стикеры поддерживаются. Состояние паков синхронизируется через аккаунт.",color=StickerMuted,fontSize=10.sp)
            }
        }
    }

    if (showAnimationEditor && animationUri != null) {
        val uri = animationUri!!
        AlertDialog(
            onDismissRequest = { if (!uploadBusy) { showAnimationEditor = false; animationUri = null } },
            title = { Text("Монтаж анимированного стикера") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Выберите фрагмент на временной шкале. Результат будет обрезан, приведён к квадрату и перекодирован в MP4 (H.264/AAC). Максимум 8 секунд и 5 МБ.", style = MaterialTheme.typography.bodySmall)
                    Text("Начало: ${String.format(Locale.ROOT, "%.1f", animationRange.start / 1000f)} с", style = MaterialTheme.typography.labelMedium)
                    Text("Конец: ${String.format(Locale.ROOT, "%.1f", animationRange.endInclusive / 1000f)} с", style = MaterialTheme.typography.labelMedium)
                    RangeSlider(
                        value = animationRange,
                        onValueChange = { range ->
                            val start = range.start.coerceIn(0f, (animationDurationMs - 1000L).toFloat())
                            val end = range.endInclusive.coerceIn(start + 1000f, minOf(animationDurationMs, start.toLong() + 8000L).toFloat())
                            animationRange = start..end
                        },
                        valueRange = 0f..animationDurationMs.toFloat(),
                        steps = ((animationDurationMs / 1000L).toInt() - 1).coerceIn(0, 29)
                    )
                    Text("Файл: $animationFileName", style = MaterialTheme.typography.labelSmall, color = StickerMuted)
                }
            },
            confirmButton = {
                TextButton(enabled = !uploadBusy && animationRange.endInclusive - animationRange.start >= 1000f && animationRange.endInclusive - animationRange.start <= 8000f, onClick = {
                    scope.launch {
                        uploadBusy = true
                        try {
                            val prepared = com.pulse.messenger.media.MediaPreparation.prepareVideo(
                                context, uri, animationRange.start.toLong(), animationRange.endInclusive.toLong(), squareSticker = true
                            )
                            require(prepared.file.length() in 1..StickerAssetPolicy.MAX_FILE_BYTES) { "После перекодирования анимированный стикер превышает 5 МБ. Выберите более короткий фрагмент." }
                            val bytes = withContext(Dispatchers.IO) { prepared.file.readBytes() }
                            pendingAsset = PendingStickerAsset(uri, animationFileName.substringBeforeLast('.') + ".mp4", "video/mp4", bytes, 512, 512)
                            cropSquare = false
                            showAnimationEditor = false
                            animationUri = null
                        } catch (e: Exception) { onError(e.message ?: "Не удалось подготовить анимированный стикер.") }
                        finally { uploadBusy = false }
                    }
                }) { Text(if (uploadBusy) "Обработка…" else "Обрезать и продолжить") }
            },
            dismissButton = { TextButton(enabled = !uploadBusy, onClick = { showAnimationEditor = false; animationUri = null }) { Text("Отмена") } }
        )
    }

    if (pendingAsset != null) {
        val asset = pendingAsset!!
        val pack = selectedPack
        AlertDialog(onDismissRequest={ if(!uploadBusy) pendingAsset=null }, title={Text("Редактор стикера")}, text={
            Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                if (asset.mimeType.startsWith("image/")) {
                    AsyncImage(model=asset.uri,imageLoader=imageLoader,contentDescription="Предпросмотр исходного изображения",modifier=Modifier.fillMaxWidth().height(170.dp))
                    if (asset.mimeType in setOf("image/png","image/jpeg","image/webp")) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(checked=cropSquare,onCheckedChange={cropSquare=it})
                            Text("Центрировать и обрезать в квадрат 512×512",fontSize=12.sp)
                        }
                    } else Text("Анимация GIF будет сохранена без обрезки.",fontSize=11.sp,color=StickerMuted)
                } else {
                    Box(Modifier.fillMaxWidth().height(100.dp),contentAlignment=Alignment.Center) { Icon(Icons.Default.PlayCircleFilled,null,tint=StickerAccent,modifier=Modifier.size(44.dp)) }
                    Text("Видео-стикер · ${(asset.bytes.size/1024)} КБ",fontSize=12.sp,color=StickerMuted)
                }
                OutlinedTextField(selectedEmoji,{selectedEmoji=it.take(8)},label={Text("Связанный emoji (необязательно)")},singleLine=true)
                Text("Исходный файл: ${asset.fileName}",fontSize=10.sp,color=StickerMuted,maxLines=2)
            }
        }, confirmButton={
            TextButton(enabled=!uploadBusy&&pack!=null,onClick={scope.launch {
                val target=pack ?: return@launch
                uploadBusy=true
                try {
                    val processed = withContext(Dispatchers.IO) {
                        if(cropSquare && asset.mimeType in setOf("image/png","image/jpeg","image/webp")) {
                            val source=BitmapFactory.decodeByteArray(asset.bytes,0,asset.bytes.size) ?: throw IllegalArgumentException("Не удалось декодировать изображение.")
                            val side=minOf(source.width,source.height)
                            val cropped=Bitmap.createBitmap(source,(source.width-side)/2,(source.height-side)/2,side,side)
                            val scaled=Bitmap.createScaledBitmap(cropped,512,512,true)
                            val out=java.io.ByteArrayOutputStream()
                            val ok=scaled.compress(Bitmap.CompressFormat.WEBP,88,out)
                            if(source!==cropped) source.recycle()
                            if(cropped!==scaled) cropped.recycle()
                            scaled.recycle()
                            if(!ok) throw IllegalStateException("Не удалось сформировать WebP-стикер.")
                            Triple(out.toByteArray(),"image/webp",512 to 512)
                        } else Triple(asset.bytes,asset.mimeType,asset.width to asset.height)
                    }
                    val policyError=StickerAssetPolicy.validate(processed.second,processed.first.size.toLong(),processed.third.first,processed.third.second,stickers.size)
                    if(policyError!=null) throw IllegalArgumentException(policyError)
                    val result=gateway.addStickerToPack(session,target.id,asset.fileName,processed.second,processed.first,processed.third.first,processed.third.second,selectedEmoji.takeIf{it.isNotBlank()})
                    if(result.error!=null) onError(result.error) else { pendingAsset=null; selectedEmoji=""; loadPack(target) }
                } catch(e:Exception) { onError(e.message?:"Не удалось сохранить стикер.") }
                finally { uploadBusy=false }
            }}) { Text(if(uploadBusy) "Сохраняем…" else "Сохранить стикер") }
        }, dismissButton={TextButton(enabled=!uploadBusy,onClick={pendingAsset=null;selectedEmoji=""}){Text("Отмена")}})
    }

    if(showCreatePack) {
        AlertDialog(onDismissRequest={showCreatePack=false},title={Text("Новый стикерпак")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value=newPackTitle,onValueChange={newPackTitle=it.take(80)},label={Text("Название")},singleLine=true)
                OutlinedTextField(value=newPackDescription,onValueChange={newPackDescription=it.take(300)},label={Text("Описание")},maxLines=3)
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=newPackPublic,onCheckedChange={newPackPublic=it});Text("Опубликовать в общей галерее",fontSize=12.sp)}
            }
        },confirmButton={TextButton(enabled=newPackTitle.isNotBlank(),onClick={scope.launch {
            val result=gateway.createStickerPack(session,newPackTitle,newPackDescription,newPackPublic)
            if(result.error!=null) onError(result.error) else {
                val packId=result.value!!; newPackTitle="";newPackDescription="";showCreatePack=false;refreshCatalog()
                val created=packs.firstOrNull{it.id==packId} ?: StickerPackUi(packId,"Новый пак","",session.userId,"Вы",newPackPublic,true,0)
                loadPack(created)
            }
        }}){Text("Создать")}},dismissButton={TextButton(onClick={showCreatePack=false}){Text("Отмена")}})
    }
    if (showRenamePack && selectedPack != null) {
        AlertDialog(onDismissRequest={showRenamePack=false}, title={Text("Редактировать стикерпак")}, text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(renameTitle,onValueChange={renameTitle=it.take(80)},label={Text("Название")},singleLine=true)
                OutlinedTextField(renameDescription,onValueChange={renameDescription=it.take(300)},label={Text("Описание")},maxLines=3)
            }
        }, confirmButton={TextButton(enabled=renameTitle.isNotBlank(),onClick={scope.launch {
            val pack=selectedPack ?: return@launch
            val result=gateway.renameStickerPack(session,pack.id,renameTitle,renameDescription)
            if(result.error!=null) onError(result.error) else {
                showRenamePack=false
                val refreshed=gateway.listStickerCatalog(session,query).value.orEmpty(); packs=refreshed
                selectedPack=refreshed.firstOrNull{it.id==pack.id} ?: pack.copy(title=renameTitle,description=renameDescription)
                loadPack(selectedPack!!)
            }
        }}){Text("Сохранить")}}, dismissButton={TextButton(onClick={showRenamePack=false}){Text("Отмена")}})
    }
}

@Composable
private fun StickerTile(sticker:StickerUi,imageLoader:ImageLoader,onClick:()->Unit,onFavorite:(Boolean)->Unit,onDelete:(()->Unit)?=null) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFF5F6FA)).clickable(onClick=onClick).padding(5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(62.dp),contentAlignment=Alignment.Center) {
            if((sticker.mimeType.startsWith("video/") || sticker.mimeType == "image/webm")) {
                Icon(Icons.Default.PlayCircleFilled,null,tint=StickerAccent,modifier=Modifier.size(38.dp))
            } else AsyncImage(model=sticker.mediaUrl,imageLoader=imageLoader,contentDescription="Стикер",modifier=Modifier.fillMaxSize().padding(4.dp))
            Row(Modifier.align(Alignment.TopEnd)) {
                IconButton(onClick={onFavorite(!sticker.isFavorite)},modifier=Modifier.size(24.dp)) {
                    Icon(if(sticker.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,null,tint=if(sticker.isFavorite) Color(0xFFD94E68) else StickerMuted,modifier=Modifier.size(14.dp))
                }
                if (onDelete != null) IconButton(onClick=onDelete,modifier=Modifier.size(24.dp)) { Icon(Icons.Default.Delete,null,tint=Color(0xFFB54747),modifier=Modifier.size(14.dp)) }
            }
        }
        sticker.emoji?.let { Text(it,fontSize=11.sp,color=StickerMuted) }
    }
}

@Composable
fun StickerMessageAsset(gateway:SupabaseGateway?,session:SupabaseSession?,stickerId:String?,size: androidx.compose.ui.unit.Dp = 150.dp, animated: Boolean = true) {
    val scope= rememberCoroutineScope()
    var media by remember(stickerId) { mutableStateOf<StickerMediaUi?>(null) }
    var error by remember(stickerId) { mutableStateOf(false) }
    LaunchedEffect(gateway,session?.userId,stickerId) {
        val api=gateway;val active=session;val id=stickerId
        if(api!=null && active!=null && !id.isNullOrBlank()) {
            val result=api.loadStickerMedia(active,id)
            media=result.value;error=result.error!=null
        }
    }
    when {
        media==null && !error -> CircularProgressIndicator(Modifier.size(size * .35f),strokeWidth=2.dp)
        media==null -> Text("—",color=StickerMuted,fontSize=9.sp)
        media!!.mimeType in setOf("image/webm","video/webm","video/mp4") -> StickerVideo(media!!.mediaUrl,size, play = animated)
        else -> AsyncStickerImage(media!!.mediaUrl,size, animated = animated)
    }
}

@Composable
private fun AsyncStickerImage(url:String,size: androidx.compose.ui.unit.Dp = 150.dp, animated: Boolean = true) {
    val context=LocalContext.current
    val loader= remember(animated) { ImageLoader.Builder(context).apply { if (animated) components { add(GifDecoder.Factory()) } }.build() }
    AsyncImage(model=url,imageLoader=loader,contentDescription="Стикер",modifier=Modifier.size(size))
}

@Composable
private fun StickerVideo(url:String,size: androidx.compose.ui.unit.Dp = 150.dp, play: Boolean = true) {
    val context=LocalContext.current
    val player= remember(url) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(url));repeatMode=Player.REPEAT_MODE_ONE;volume=0f;prepare();playWhenReady=play } }
    LaunchedEffect(player, play) { player.playWhenReady = play }
    DisposableEffect(player){onDispose{player.release()}}
    AndroidView(factory={ctx->PlayerView(ctx).apply{this.player=player;useController=false}},modifier=Modifier.size(size))
}
