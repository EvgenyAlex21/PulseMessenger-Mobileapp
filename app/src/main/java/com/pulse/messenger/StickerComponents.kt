package com.pulse.messenger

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

@Composable
fun StickerPickerDialog(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
    onError: (String) -> Unit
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

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val pack = selectedPack ?: return@rememberLauncherForActivityResult
        if (uri != null) scope.launch {
            uploadBusy = true
            try {
                val mime = context.contentResolver.getType(uri) ?: "image/webp"
                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { input ->
                    val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(32*1024); var total=0
                    while(true){ val n=input.read(buffer); if(n<0) break; total+=n; if(total>StickerAssetPolicy.MAX_FILE_BYTES) throw IllegalArgumentException("Стикер больше 5 МБ"); out.write(buffer,0,n) }
                    out.toByteArray()
                } } ?: throw IllegalStateException("Не удалось прочитать файл")
                val dimensions = withContext(Dispatchers.IO) {
                    if (mime.startsWith("image/")) {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,options) }
                        if(options.outWidth !in 1..StickerAssetPolicy.MAX_DIMENSION || options.outHeight !in 1..StickerAssetPolicy.MAX_DIMENSION)
                            throw IllegalArgumentException("Размер изображения-стикера не должен превышать 2048×2048 px")
                        options.outWidth to options.outHeight
                    } else 512 to 512
                }
                val result = gateway.addStickerToPack(session,pack.id,uri.lastPathSegment?.substringAfterLast('/')?:"sticker",mime,bytes,dimensions.first,dimensions.second,selectedEmoji.takeIf { it.isNotBlank() })
                if (result.error != null) onError(result.error) else loadPack(pack)
            } catch (e: Exception) { onError(e.message ?: "Не удалось загрузить стикер.") }
            finally { uploadBusy = false; selectedEmoji = "" }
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
                    listOf("packs" to "Каталог","recent" to "Недавние","favorites" to "Избранное","emoji" to "Emoji").forEach { (value,label) ->
                        FilterChip(selected=tab==value,onClick={tab=value;selectedPack=null;if(value=="packs") scope.launch{refreshCatalog()} else if(value!="emoji") scope.launch{loadState(value)}},label={Text(label)})
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick={showCreatePack=true}){Icon(Icons.Default.AddBox,"Создать пак",tint=StickerAccent)}
                }
                when(tab) {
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
                            if(pack?.creatorId==session.userId) TextButton(enabled=!uploadBusy,onClick={uploadPicker.launch(arrayOf("image/*","video/*"))}) { Icon(Icons.Default.Add,null);Text("Добавить") }
                        }
                        if(loading||uploadBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(stickers.isEmpty()&&!loading) Text("В этом паке пока нет стикеров.",color=StickerMuted,fontSize=12.sp)
                        LazyVerticalGrid(columns=GridCells.Fixed(4),modifier=Modifier.weight(1f),contentPadding=PaddingValues(3.dp),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(stickers,key={it.id}) { sticker ->
                                StickerTile(sticker,imageLoader,onClick={
                                    if(pack?.isPublic==true) {
                                        scope.launch { gateway.recordStickerUsed(session,sticker.id) }
                                        onSend("pulse-sticker:${sticker.id}")
                                        onDismiss()
                                    } else onError("Личный пак хранится только у вас. Опубликуйте пак, чтобы отправлять его стикеры другим участникам.")
                                },onFavorite={favorite -> scope.launch {
                                    val result=gateway.setStickerFavorite(session,sticker.id,favorite)
                                    if(result.error!=null) onError(result.error) else loadPack(pack!!)
                                }})
                            }
                        }
                    }
                    else -> {
                        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(stateStickers.isEmpty()&&!loading) Text(if(tab=="favorites") "Избранных стикеров пока нет." else "Недавно отправленных стикеров пока нет.",color=StickerMuted,fontSize=12.sp)
                        LazyVerticalGrid(columns=GridCells.Fixed(4),modifier=Modifier.weight(1f),contentPadding=PaddingValues(3.dp),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                            items(stateStickers,key={it.id}) { sticker -> StickerTile(sticker,imageLoader,onClick={
                                if(sticker.isPublic){ scope.launch{gateway.recordStickerUsed(session,sticker.id)};onSend("pulse-sticker:${sticker.id}");onDismiss() }
                                else onError("Это ваш личный стикер. Опубликуйте пак, чтобы отправлять его в чаты.")
                            },onFavorite={favorite->scope.launch{val r=gateway.setStickerFavorite(session,sticker.id,favorite);if(r.error!=null)onError(r.error) else loadState(tab)}}) }
                        }
                    }
                }
                Text("Анимированные GIF/WebP и короткие видео-стикеры поддерживаются. Состояние паков синхронизируется через аккаунт.",color=StickerMuted,fontSize=10.sp)
            }
        }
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
}

@Composable
private fun StickerTile(sticker:StickerUi,imageLoader:ImageLoader,onClick:()->Unit,onFavorite:(Boolean)->Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFF5F6FA)).clickable(onClick=onClick).padding(5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(62.dp),contentAlignment=Alignment.Center) {
            if((sticker.mimeType.startsWith("video/") || sticker.mimeType == "image/webm")) {
                Icon(Icons.Default.PlayCircleFilled,null,tint=StickerAccent,modifier=Modifier.size(38.dp))
            } else AsyncImage(model=sticker.mediaUrl,imageLoader=imageLoader,contentDescription="Стикер",modifier=Modifier.fillMaxSize().padding(4.dp))
            IconButton(onClick={onFavorite(!sticker.isFavorite)},modifier=Modifier.align(Alignment.TopEnd).size(24.dp)) {
                Icon(if(sticker.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,null,tint=if(sticker.isFavorite) Color(0xFFD94E68) else StickerMuted,modifier=Modifier.size(14.dp))
            }
        }
        sticker.emoji?.let { Text(it,fontSize=11.sp,color=StickerMuted) }
    }
}

@Composable
fun StickerMessageAsset(gateway:SupabaseGateway?,session:SupabaseSession?,stickerId:String?) {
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
        media==null && !error -> CircularProgressIndicator(Modifier.size(30.dp),strokeWidth=2.dp)
        media==null -> Text("Стикер недоступен",color=StickerMuted,fontSize=11.sp)
        media!!.mimeType in setOf("image/webm","video/webm","video/mp4") -> StickerVideo(media!!.mediaUrl)
        else -> AsyncStickerImage(media!!.mediaUrl)
    }
}

@Composable
private fun AsyncStickerImage(url:String) {
    val context=LocalContext.current
    val loader= remember { ImageLoader.Builder(context).components { add(GifDecoder.Factory()) }.build() }
    AsyncImage(model=url,imageLoader=loader,contentDescription="Стикер",modifier=Modifier.size(150.dp))
}

@Composable
private fun StickerVideo(url:String) {
    val context=LocalContext.current
    val player= remember(url) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(url));repeatMode=Player.REPEAT_MODE_ONE;volume=0f;prepare();playWhenReady=true } }
    DisposableEffect(player){onDispose{player.release()}}
    AndroidView(factory={ctx->PlayerView(ctx).apply{this.player=player;useController=false}},modifier=Modifier.size(150.dp))
}
