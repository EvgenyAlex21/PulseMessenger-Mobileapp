package com.pulse.messenger

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.pulse.messenger.cloud.*
import com.pulse.messenger.media.MediaPreparation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.math.BigDecimal
import java.math.RoundingMode

private val FeedInk = Color(0xFF202431)
private val FeedMuted = Color(0xFF727A8A)
private val FeedLine = Color(0xFFE7EAF0)
private val FeedPrimary = Color(0xFF5865D8)
private val FeedCanvas = Color(0xFFF4F6FA)
private val FeedDanger = Color(0xFFB3261E)

private data class LocalSocialMedia(
    val file: File,
    val fileName: String,
    val mimeType: String,
    val durationMs: Long = 0L
)

@Composable
fun SocialFeedScreen(gateway: SupabaseGateway, session: SupabaseSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var posts by remember(session.userId) { mutableStateOf<List<SocialPostUi>>(emptyList()) }
    var trends by remember(session.userId) { mutableStateOf<List<SocialHashtagUi>>(emptyList()) }
    var friends by remember(session.userId) { mutableStateOf<List<FriendUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var publishing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var selectedMedia by remember { mutableStateOf<List<LocalSocialMedia>>(emptyList()) }
    var postKind by remember { mutableStateOf("post") }
    var audience by remember { mutableStateOf("public") }
    var excludedUsers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var audienceMenu by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showAnalytics by remember { mutableStateOf(false) }
    var analytics by remember { mutableStateOf<SocialAnalyticsUi?>(null) }
    var analyticsPeriodDays by remember(session.userId) { mutableIntStateOf(30) }
    var analyticsLoading by remember { mutableStateOf(false) }
    var showModeratorQueue by remember { mutableStateOf(false) }
    var moderationQueue by remember { mutableStateOf<List<SocialModerationReportUi>>(emptyList()) }
    var reportTarget by remember { mutableStateOf<SocialPostUi?>(null) }
    var reportReason by remember { mutableStateOf("spam") }
    var reportDetails by remember { mutableStateOf("") }
    var repostTarget by remember { mutableStateOf<SocialPostUi?>(null) }
    var selectedSort by remember { mutableStateOf("latest") }
    var clipsOnly by remember { mutableStateOf(false) }
    var showClipsViewer by remember { mutableStateOf(false) }
    var creatorProfile by remember { mutableStateOf<SocialPostUi?>(null) }
    var creatorClips by remember { mutableStateOf<List<SocialPostUi>>(emptyList()) }
    var creatorHasMore by remember { mutableStateOf(false) }
    var creatorLoadingMore by remember { mutableStateOf(false) }
    var creatorInsights by remember { mutableStateOf<List<SocialClipCreatorInsightUi>>(emptyList()) }
    var editingClip by remember { mutableStateOf<SocialPostUi?>(null) }
    var editingClipBody by remember { mutableStateOf("") }
    var creatorTiers by remember { mutableStateOf<List<CreatorSubscriptionTierUi>>(emptyList()) }
    var creatorMonetization by remember { mutableStateOf<CreatorMonetizationSettingsUi?>(null) }
    var creatorTipAmount by remember { mutableStateOf("5.00") }
    var creatorPurchaseBusy by remember { mutableStateOf(false) }
    var creatorLoading by remember { mutableStateOf(false) }
    var creatorError by remember { mutableStateOf<String?>(null) }
    var showCreatorProfile by remember { mutableStateOf(false) }
    var clipStartPostId by remember { mutableStateOf<String?>(null) }
    var selectedHashtag by remember { mutableStateOf<String?>(null) }
    var expandedComments by remember { mutableStateOf<Set<String>>(emptySet()) }
    var commentsByPost by remember { mutableStateOf<Map<String, List<SocialCommentUi>>>(emptyMap()) }
    var commentDrafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var publishingStory by remember { mutableStateOf(false) }
    var stories by remember(session.userId) { mutableStateOf<List<StoryUi>>(emptyList()) }
    var activeStory by remember { mutableStateOf<StoryUi?>(null) }
    var showStoryComposer by remember { mutableStateOf(false) }
    var showStoryArchive by remember { mutableStateOf(false) }
    var storyArchive by remember { mutableStateOf<List<StoryArchiveUi>>(emptyList()) }
    var storyReplies by remember { mutableStateOf<List<StoryReplyUi>>(emptyList()) }
    var storyViewers by remember { mutableStateOf<List<StoryViewerUi>>(emptyList()) }

    // Image editor controls: rotate, crop ratio and tonal adjustments are applied to a new JPEG.
    var photoUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showPhotoEditor by remember { mutableStateOf(false) }
    var photoRotation by remember { mutableIntStateOf(0) }
    var photoCrop by remember { mutableStateOf("original") }
    var photoBrightness by remember { mutableFloatStateOf(0f) }
    var photoContrast by remember { mutableFloatStateOf(1f) }
    var processingMedia by remember { mutableStateOf(false) }

    // Video editor: trim the source before H.264/AAC 720p export.
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var videoDuration by remember { mutableLongStateOf(0L) }
    var videoTrimStart by remember { mutableLongStateOf(0L) }
    var videoTrimEnd by remember { mutableLongStateOf(0L) }
    var showVideoEditor by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            photoUris = uris.take(10)
            photoRotation = 0
            photoCrop = "original"
            photoBrightness = 0f
            photoContrast = 1f
            showPhotoEditor = true
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                if (!mime.startsWith("video/")) error = "Выберите видеофайл."
                else {
                    val duration = MediaPreparation.readVideoDurationMs(context, uri)
                    if (duration < 1000L) error = "Не удалось определить длительность видео."
                    else if (duration > 15 * 60 * 1000L) error = "Для публикации поддерживаются видео до 15 минут."
                    else {
                        videoUri = uri
                        videoDuration = duration
                        videoTrimStart = 0L
                        videoTrimEnd = minOf(duration, if (postKind == "clip") 90_000L else duration)
                        showVideoEditor = true
                    }
                }
            } catch (e: Exception) { error = e.message ?: "Не удалось открыть видео." }
        }
    }

    suspend fun refresh() {
        loading = true
        val result = gateway.loadSocialFeedV2(session, selectedSort, selectedHashtag, clipsOnly)
        if (result.error == null) posts = result.value.orEmpty() else error = result.error
        val trendResult = gateway.loadSocialTrendingHashtags(session)
        trends = trendResult.value.orEmpty()
        val storyResult = gateway.loadActiveStories(session)
        stories = storyResult.value.orEmpty()
        if (error == null) error = trendResult.error ?: storyResult.error
        loading = false
    }

    LaunchedEffect(session.userId) {
        friends = gateway.loadFriends(session).value.orEmpty()
        refresh()
    }
    LaunchedEffect(selectedSort, selectedHashtag, clipsOnly) { refresh() }
    LaunchedEffect(creatorProfile?.authorId) {
        val authorId = creatorProfile?.authorId ?: return@LaunchedEffect
        creatorLoading = true
        val result = gateway.loadSocialAuthorClips(session, authorId, limit = 100)
        creatorClips = result.value.orEmpty()
        creatorHasMore = (result.value?.size ?: 0) >= 100
        creatorError = result.error
        creatorInsights = if (authorId == session.userId) gateway.loadSocialClipCreatorInsights(session, 30).value.orEmpty() else emptyList()
        val tiers = gateway.loadCreatorSubscriptionTiers(session, authorId)
        val monetization = gateway.loadPublicCreatorMonetization(session, authorId)
        creatorTiers = tiers.value.orEmpty()
        creatorMonetization = monetization.value
        if (tiers.error != null && creatorError == null) creatorError = tiers.error
        creatorTipAmount = monetization.value?.let { String.format(Locale.ROOT, "%.2f", it.minTipMinor / 100.0) } ?: "5.00"
        creatorLoading = false
    }

    val feedListState = rememberLazyListState()
    val recordedImpressions = remember(session.userId) { mutableSetOf<String>() }
    LaunchedEffect(feedListState, posts) {
        snapshotFlow { feedListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
            .collect { visibleIds ->
                visibleIds.forEach { id ->
                    if (recordedImpressions.add(id)) gateway.recordSocialPostImpression(session, id)
                }
            }
    }

    Column(Modifier.fillMaxSize().background(FeedCanvas).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Социальная лента", color = FeedInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Публикации, клипы и рекомендации", color = FeedMuted, fontSize = 11.sp)
            }
            IconButton(onClick = {
                scope.launch {
                    analyticsLoading = true
                    val result = gateway.loadMySocialAnalytics(session, analyticsPeriodDays)
                    if (result.error != null) error = result.error else { analytics = result.value; showAnalytics = true }
                    analyticsLoading = false
                }
            }) { Icon(Icons.Default.BarChart, contentDescription = "Моя аналитика", tint = FeedPrimary) }
            IconButton(onClick = {
                scope.launch {
                    val result = gateway.loadSocialModerationQueue(session)
                    if (result.error != null) error = result.error else { moderationQueue = result.value.orEmpty(); showModeratorQueue = true }
                }
            }) { Icon(Icons.Default.Policy, contentDescription = "Модерация", tint = FeedMuted) }
            IconButton(onClick = { scope.launch { refresh() } }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить", tint = FeedMuted) }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Истории", color = FeedInk, fontWeight = FontWeight.SemiBold)
                        Text("Исчезают через 24 часа", color = FeedMuted, fontSize = 10.sp)
                    }
                    TextButton(onClick = { showStoryArchive = true; scope.launch { storyArchive = gateway.loadStoryArchive(session).value.orEmpty() } }) {
                        Icon(Icons.Default.Archive, contentDescription = null)
                        Text("Архив")
                    }
                    TextButton(onClick = { showStoryComposer = true }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text("Добавить")
                    }
                }
                if (stories.isEmpty()) Text("Пока нет активных историй", color = FeedMuted, fontSize = 11.sp)
                else androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    items(stories, key = { it.id }) { story ->
                        Column(Modifier.width(68.dp).clickable {
                            activeStory = story
                            storyReplies = emptyList(); storyViewers = emptyList()
                            scope.launch {
                                gateway.markStoryViewed(session, story.id)
                                storyReplies = gateway.loadStoryReplies(session, story.id).value.orEmpty()
                                stories = gateway.loadActiveStories(session).value.orEmpty()
                            }
                        }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(58.dp).border(2.dp, if (story.viewedByMe) FeedLine else FeedPrimary, CircleShape).padding(3.dp).clip(CircleShape).background(Color(0xFFE9EBF4)), contentAlignment = Alignment.Center) {
                                when {
                                    story.mediaType.startsWith("video/") -> Icon(Icons.Default.PlayCircle, contentDescription = "Видеоистория", tint = FeedPrimary, modifier = Modifier.size(30.dp))
                                    story.mediaType.startsWith("audio/") -> Icon(Icons.Default.GraphicEq, contentDescription = "Голосовая история", tint = FeedPrimary, modifier = Modifier.size(30.dp))
                                    else -> coil.compose.AsyncImage(model = story.mediaUrl, contentDescription = "История ${story.authorName}", contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                }
                            }
                            Text(story.authorName, color = FeedInk, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 9.dp)) {
            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it.take(2000) },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                    placeholder = { Text(if (repostTarget == null) "Что нового? Добавьте #хэштег" else "Добавьте комментарий к репосту…") }
                )
                if (repostTarget != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Цитирование: ${repostTarget?.authorName}", color = FeedPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { repostTarget = null }) { Icon(Icons.Default.Close, contentDescription = "Отменить репост") }
                    }
                }
                if (selectedMedia.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(if (selectedMedia.first().mimeType.startsWith("video/")) Icons.Default.VideoLibrary else Icons.Default.Collections, contentDescription = null, tint = FeedPrimary)
                        Text("${selectedMedia.size} вложений · подготовлено для публикации", color = FeedMuted, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
                        IconButton(onClick = { selectedMedia.forEach { it.file.delete() }; selectedMedia = emptyList() }) { Icon(Icons.Default.Close, contentDescription = "Убрать вложения") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = selectedMedia.none { it.mimeType.startsWith("video/") } && !processingMedia,
                        onClick = { photoPicker.launch(arrayOf("image/*")) }) {
                        Icon(Icons.Default.Image, contentDescription = null); Text("Фото")
                    }
                    TextButton(enabled = selectedMedia.isEmpty() && !processingMedia,
                        onClick = { videoPicker.launch("video/*") }) {
                        Icon(Icons.Default.VideoLibrary, contentDescription = null); Text("Видео")
                    }
                    FilterChip(selected = postKind == "clip", onClick = {
                        postKind = if (postKind == "clip") "post" else "clip"
                        if (postKind == "clip" && videoDuration > 90_000L) videoTrimEnd = videoTrimStart + 90_000L
                    }, enabled = selectedMedia.isEmpty(), label = { Text("Клип ≤ 90 сек") })
                    Spacer(Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { audienceMenu = true }) {
                            Icon(when (audience) { "friends" -> Icons.Default.People; "only_me" -> Icons.Default.Lock; else -> Icons.Default.Public }, contentDescription = null)
                            Text(when (audience) { "friends" -> "Друзья"; "only_me" -> "Только я"; else -> "Все" })
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = audienceMenu, onDismissRequest = { audienceMenu = false }) {
                            DropdownMenuItem(text = { Text("Все пользователи") }, onClick = { audience = "public"; audienceMenu = false })
                            DropdownMenuItem(text = { Text("Только друзья") }, onClick = { audience = "friends"; audienceMenu = false })
                            DropdownMenuItem(text = { Text("Только я") }, onClick = { audience = "only_me"; audienceMenu = false })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPrivacyDialog = true }, enabled = friends.isNotEmpty()) {
                        Icon(Icons.Default.PersonOff, contentDescription = null)
                        Text(if (excludedUsers.isEmpty()) "Исключения приватности" else "Исключено: ${excludedUsers.size}/200")
                    }
                    Spacer(Modifier.weight(1f))
                    Text("${draft.length}/2000", color = FeedMuted, fontSize = 10.sp)
                    FilledIconButton(enabled = !publishing && !processingMedia &&
                        (draft.isNotBlank() || selectedMedia.isNotEmpty() || repostTarget != null) &&
                        (postKind != "clip" || selectedMedia.singleOrNull()?.mimeType == "video/mp4"), onClick = {
                        scope.launch {
                            publishing = true
                            val uploads = selectedMedia.map { local ->
                                SocialMediaUpload(local.fileName, local.mimeType, local.file, local.durationMs)
                            }
                            if (uploads.size == selectedMedia.size) {
                                val result = gateway.createSocialPostV2(session, draft, audience, excludedUsers.toList(), postKind, uploads, repostTarget?.id)
                                if (result.error == null) {
                                    selectedMedia.forEach { it.file.delete() }
                                    selectedMedia = emptyList()
                                    draft = ""
                                    repostTarget = null
                                    excludedUsers = emptySet()
                                    refresh()
                                } else error = result.error
                            }
                            publishing = false
                        }
                    }) { if (publishing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Send, contentDescription = "Опубликовать") }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            FilterChip(selected = !clipsOnly && selectedSort == "latest", onClick = { clipsOnly = false; selectedSort = "latest" }, label = { Text("Все") })
            FilterChip(selected = !clipsOnly && selectedSort == "recommended", onClick = { clipsOnly = false; selectedSort = "recommended" }, label = { Text("Для вас") })
            FilterChip(selected = clipsOnly, onClick = { clipsOnly = !clipsOnly; selectedSort = "recommended"; showClipsViewer = false; creatorProfile = null; creatorClips = emptyList() }, label = { Text("Клипы") })
            if (clipsOnly && posts.any { it.postKind == "clip" }) {
                TextButton(onClick = { showClipsViewer = true }) {
                    Icon(Icons.Default.Fullscreen, contentDescription = null)
                    Text("Смотреть")
                }
            }
            if (selectedHashtag != null) FilterChip(selected = true, onClick = { selectedHashtag = null }, label = { Text("#${selectedHashtag} ×") })
        }
        if (trends.isNotEmpty()) {
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 2.dp)) {
                items(trends, key = { it.tag }) { item ->
                    SuggestionChip(onClick = { selectedHashtag = if (selectedHashtag == item.tag) null else item.tag },
                        label = { Text("#${item.tag} · ${item.postsCount}", fontSize = 10.sp) })
                }
            }
        }
        error?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, color = FeedDanger, fontSize = 11.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { error = null }) { Icon(Icons.Default.Close, contentDescription = "Закрыть сообщение", tint = FeedMuted) }
            }
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            posts.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(if (selectedHashtag != null) "По этому хэштегу пока нет публикаций." else if (clipsOnly) "Пока нет коротких видео." else "Лента пока пуста.", color = FeedMuted)
            }
            else -> LazyColumn(
                state = feedListState,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 5.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(posts, key = { it.id }) { post ->
                    SocialPostCard(
                        post = post,
                        comments = commentsByPost[post.id],
                        commentsExpanded = post.id in expandedComments,
                        commentDraft = commentDrafts[post.id].orEmpty(),
                        onCommentDraftChange = { value -> commentDrafts = commentDrafts + (post.id to value.take(1000)) },
                        onLike = { scope.launch { val result = gateway.toggleSocialPostLike(session, post.id); if (result.error != null) error = result.error else refresh() } },
                        onToggleComments = {
                            if (post.id in expandedComments) expandedComments = expandedComments - post.id
                            else {
                                expandedComments = expandedComments + post.id
                                scope.launch { val result = gateway.loadSocialComments(session, post.id); if (result.error != null) error = result.error else commentsByPost = commentsByPost + (post.id to result.value.orEmpty()) }
                            }
                        },
                        onSendComment = {
                            scope.launch {
                                val result = gateway.createSocialComment(session, post.id, commentDrafts[post.id].orEmpty())
                                if (result.error != null) error = result.error else {
                                    commentDrafts = commentDrafts - post.id
                                    val updated = gateway.loadSocialComments(session, post.id)
                                    if (updated.error == null) commentsByPost = commentsByPost + (post.id to updated.value.orEmpty())
                                    refresh()
                                }
                            }
                        },
                        onRepost = { repostTarget = post; draft = "Рекомендую публикацию @${post.username ?: "автора"}"; postKind = "post" },
                        onQuote = { repostTarget = post; draft = ""; postKind = "post" },
                        onReport = { reportTarget = post },
                        onHashtag = { selectedHashtag = it },
                        onFollow = {
                            scope.launch { val result = gateway.followCreator(session,post.authorId,"feed"); if(result.error!=null) error=result.error else refresh() }
                        },
                        onFeedFeedback = { feedbackType ->
                            scope.launch {
                                val result = gateway.setSocialFeedFeedback(session, post.id, feedbackType)
                                if (result.error != null) error = result.error
                                else {
                                    posts = posts.filterNot { candidate ->
                                        if (feedbackType == "hide_author") candidate.authorId == post.authorId else candidate.id == post.id
                                    }
                                    error = if (feedbackType == "hide_author") "Публикации автора скрыты из вашей ленты." else "Публикация отмечена как неинтересная."
                                }
                            }
                        },
                        onShare = {
                            if (shareSocialPost(context, post)) {
                                scope.launch {
                                    val tracked = gateway.recordSocialPostShare(session, post.id, "external")
                                    if (tracked.error != null) error = tracked.error
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    if (showClipsViewer) {
        val clipPosts = (if (creatorProfile != null) creatorClips else posts)
            .filter { it.postKind == "clip" && it.mediaItems.any { media -> media.mimeType.startsWith("video/") } }
        SocialClipsViewer(
            posts = clipPosts,
            initialPostId = clipStartPostId,
            onDismiss = { showClipsViewer = false; clipStartPostId = null },
            onAuthor = { post ->
                showClipsViewer = false
                creatorProfile = post
                showCreatorProfile = true
                clipStartPostId = null
            },
            onLike = { post -> scope.launch {
                val result = gateway.toggleSocialPostLike(session, post.id)
                if (result.error != null) error = result.error else refresh()
            } },
            onShare = { post ->
                if (shareSocialPost(context, post)) scope.launch {
                    val result = gateway.recordSocialPostShare(session, post.id, "external")
                    if (result.error != null) error = result.error
                }
            },
            onWatch = { postId, watchSessionId, watchedMs, durationMs, completed, skipped -> scope.launch {
                gateway.recordSocialClipWatch(session, postId, watchSessionId, watchedMs, durationMs, completed, skipped)
            } }
        )
    }

    if (showCreatorProfile && creatorProfile != null) {
        val profile = creatorProfile!!
        AlertDialog(
            onDismissRequest = { showCreatorProfile = false },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(profile.authorName, fontWeight = FontWeight.Bold)
                    Text(profile.username?.let { "@$it" } ?: "Автор Pulse", color = FeedMuted, fontSize = 11.sp)
                }
            },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Короткие видео · ${creatorClips.size}", color = FeedMuted, fontSize = 12.sp)
                    if (creatorLoading || creatorPurchaseBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    creatorError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
                    if (profile.authorId != session.userId) {
                        if (creatorTiers.isNotEmpty()) {
                            Text("Поддержать автора подпиской", color = FeedInk, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            creatorTiers.forEach { tier ->
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        creatorPurchaseBusy = true
                                        val checkout = gateway.createCreatorSubscriptionCheckout(session, tier.id, tier.currency, UUID.randomUUID().toString())
                                        creatorPurchaseBusy = false
                                        if (checkout.value != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkout.value)))
                                        else error = checkout.error ?: "Не удалось открыть оплату подписки."
                                    }
                                }, enabled = !creatorPurchaseBusy, modifier = Modifier.fillMaxWidth()) {
                                    Text("${tier.title} · ${String.format(Locale.ROOT, "%.2f", tier.amountMinor / 100.0)} ${tier.currency} / ${if (tier.interval == "year") "год" else "месяц"}")
                                }
                            }
                        }
                        creatorMonetization?.takeIf { it.enabled }?.let { monetization ->
                            Text("Чаевые автору", color = FeedInk, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            OutlinedTextField(creatorTipAmount, { creatorTipAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) },
                                label = { Text("Сумма (${monetization.currency})") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            val tipMinor = runCatching { BigDecimal(creatorTipAmount.replace(',', '.')).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
                            Button(onClick = {
                                scope.launch {
                                    creatorPurchaseBusy = true
                                    val checkout = gateway.createCommerceCheckout(session, "tip", null, profile.authorId, tipMinor,
                                        monetization.currency, UUID.randomUUID().toString())
                                    creatorPurchaseBusy = false
                                    if (checkout.value != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkout.value)))
                                    else error = checkout.error ?: "Не удалось открыть оплату чаевых."
                                }
                            }, enabled = !creatorPurchaseBusy && tipMinor != null && tipMinor >= monetization.minTipMinor && tipMinor <= 100_000_000L,
                                modifier = Modifier.fillMaxWidth()) { Text("Отправить чаевые") }
                        }
                    }
                    if (profile.authorId == session.userId) {
                        val totalViews = creatorInsights.sumOf { it.views }
                        val uniqueViewers = creatorInsights.sumOf { it.uniqueViewers }
                        val watchTime = creatorInsights.sumOf { it.watchTimeMs }
                        val completions = creatorInsights.sumOf { it.completions }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Студия автора · последние 30 дней", fontWeight = FontWeight.SemiBold, color = FeedInk)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AnalyticsTile("Просмотры", totalViews.toString(), Modifier.weight(1f))
                                    AnalyticsTile("Зрители", uniqueViewers.toString(), Modifier.weight(1f))
                                    AnalyticsTile("Досмотры", completions.toString(), Modifier.weight(1f))
                                }
                                Text("Время просмотра: ${watchTime / 60000} мин · показывается только собственная аналитика автора.", color = FeedMuted, fontSize = 10.sp)
                            }
                        }
                    }
                    if (!creatorLoading && creatorClips.isEmpty()) Text("У автора пока нет доступных клипов.", color = FeedMuted)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(creatorClips, key = { it.id }) { clip ->
                            Card(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.VideoLibrary, null, tint = FeedPrimary, modifier = Modifier.size(30.dp))
                                    Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                                        Text(clip.body.ifBlank { "Короткое видео" }, color = FeedInk, maxLines = 2, fontSize = 12.sp)
                                        val insight = creatorInsights.firstOrNull { it.clipId == clip.id }
                                        Text("${clip.views} просмотров · ${clip.likes} отметок" + (insight?.let { " · ${it.completions} досмотров" }.orEmpty()), color = FeedMuted, fontSize = 10.sp)
                                    }
                                    if (profile.authorId == session.userId) TextButton(onClick = { editingClip = clip; editingClipBody = clip.body }) { Text("Изменить") }
                                    TextButton(onClick = {
                                        clipStartPostId = clip.id
                                        showCreatorProfile = false
                                        showClipsViewer = true
                                    }) { Text("Смотреть") }
                                }
                            }
                        }
                    }
                    if (creatorHasMore) TextButton(enabled = !creatorLoadingMore, onClick = {
                        val cursorClip = creatorClips.lastOrNull() ?: return@TextButton
                        val cursor = cursorClip.createdAt
                        scope.launch {
                            creatorLoadingMore = true
                            val more = gateway.loadSocialAuthorClips(session, profile.authorId, before = cursor, beforeId = cursorClip.id, limit = 100)
                            if (more.error != null) creatorError = more.error
                            else {
                                val existing = creatorClips.map { it.id }.toSet()
                                creatorClips = creatorClips + more.value.orEmpty().filterNot { it.id in existing }
                                creatorHasMore = (more.value?.size ?: 0) >= 100
                            }
                            creatorLoadingMore = false
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (creatorLoadingMore) "Загрузка…" else "Загрузить ещё") }
                }
            },
            confirmButton = { TextButton(onClick = { showCreatorProfile = false }) { Text("Закрыть") } }
        )
    }

    editingClip?.let { clip ->
        AlertDialog(
            onDismissRequest = { editingClip = null },
            title = { Text("Редактирование клипа") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(editingClipBody, { editingClipBody = it.take(2000) },
                        modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5, label = { Text("Описание") })
                    Text("Изменение применяется только к описанию. Исходный видеофайл и реакции зрителей сохраняются.", color = FeedMuted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val result = gateway.updateOwnSocialClip(session, clip.id, editingClipBody)
                        if (result.error != null || result.value != true) error = result.error ?: "Клип не удалось изменить."
                        else {
                            creatorClips = creatorClips.map { if (it.id == clip.id) it.copy(body = editingClipBody.trim()) else it }
                            error = "Описание клипа обновлено."
                            editingClip = null
                        }
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editingClip = null }) { Text("Отмена") } }
        )
    }

    if (showPhotoEditor) {
        AlertDialog(
            onDismissRequest = { showPhotoEditor = false; photoUris = emptyList() },
            title = { Text("Редактор фотографий") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Выбрано фотографий: ${photoUris.size.coerceAtMost(10)}. Исходные файлы не изменяются.", color = FeedMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = photoCrop == "original", onClick = { photoCrop = "original" }, label = { Text("Оригинал") })
                        FilterChip(selected = photoCrop == "square", onClick = { photoCrop = "square" }, label = { Text("1:1") })
                        FilterChip(selected = photoCrop == "portrait", onClick = { photoCrop = "portrait" }, label = { Text("4:5") })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Поворот", modifier = Modifier.weight(1f), color = FeedInk)
                        TextButton(onClick = { photoRotation = (photoRotation + 90) % 360 }) { Icon(Icons.Default.RotateRight, contentDescription = null); Text("90°") }
                    }
                    Text("Яркость", color = FeedInk, fontSize = 12.sp)
                    Slider(value = photoBrightness, onValueChange = { photoBrightness = it }, valueRange = -0.25f..0.25f)
                    Text("Контраст", color = FeedInk, fontSize = 12.sp)
                    Slider(value = photoContrast, onValueChange = { photoContrast = it }, valueRange = 0.65f..1.45f)
                    Text("Файлы будут автоматически уменьшены до 2048 px и сжаты в JPEG.", color = FeedMuted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !processingMedia, onClick = {
                    showPhotoEditor = false
                    scope.launch {
                        processingMedia = true
                        try {
                            val preparedItems = mutableListOf<LocalSocialMedia>()
                            photoUris.take(10).forEach { uri ->
                                val prepared = MediaPreparation.prepareImage(context, uri, photoRotation, photoCrop, photoBrightness, photoContrast)
                                if (prepared.file.length() > 15L * 1024L * 1024L) error("Подготовленное изображение превышает 15 МБ.")
                                preparedItems += LocalSocialMedia(prepared.file, prepared.displayName, "image/jpeg")
                            }
                            selectedMedia.forEach { it.file.delete() }
                            selectedMedia = preparedItems
                            postKind = "post"
                            photoUris = emptyList()
                            error = null
                        } catch (e: Exception) { error = e.message ?: "Не удалось обработать фотографии." }
                        finally { processingMedia = false }
                    }
                }) { Text("Применить") }
            },
            dismissButton = { TextButton(onClick = { showPhotoEditor = false; photoUris = emptyList() }) { Text("Отмена") } }
        )
    }

    if (showVideoEditor) {
        AlertDialog(
            onDismissRequest = { showVideoEditor = false; videoUri = null },
            title = { Text(if (postKind == "clip") "Редактор короткого видео" else "Редактор видео") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Исходная длительность: ${formatFeedDuration(videoDuration)}", color = FeedMuted, fontSize = 12.sp)
                    Text("Начало: ${formatFeedDuration(videoTrimStart)}", color = FeedInk, fontSize = 12.sp)
                    Slider(value = videoTrimStart.toFloat(), onValueChange = { videoTrimStart = it.toLong().coerceIn(0L, (videoTrimEnd-1000L).coerceAtLeast(0L)) }, valueRange = 0f..(videoDuration-1000L).coerceAtLeast(1L).toFloat())
                    Text("Конец: ${formatFeedDuration(videoTrimEnd)}", color = FeedInk, fontSize = 12.sp)
                    val maxEnd = if (postKind == "clip") minOf(videoDuration, videoTrimStart+90_000L) else videoDuration
                    Slider(value = videoTrimEnd.coerceIn((videoTrimStart+1000L).coerceAtMost(videoDuration), maxEnd).toFloat(),
                        onValueChange = { videoTrimEnd = it.toLong().coerceIn(videoTrimStart+1000L, maxEnd) },
                        valueRange = (videoTrimStart+1000L).coerceAtMost(maxEnd-1L).toFloat().coerceAtLeast(0f)..maxEnd.toFloat().coerceAtLeast(1f))
                    if (postKind == "clip") Text("Клип будет ограничен 90 секундами и показан в вертикальной ленте.", color = FeedPrimary, fontSize = 11.sp)
                    Text("Экспорт: MP4, H.264/AAC, до 720p. Монтаж не меняет оригинал.", color = FeedMuted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !processingMedia && videoTrimEnd-videoTrimStart >= 1000L && (postKind != "clip" || videoTrimEnd-videoTrimStart <= 90_000L), onClick = {
                    val uri = videoUri
                    showVideoEditor = false
                    if (uri != null) scope.launch {
                        processingMedia = true
                        try {
                            val prepared = MediaPreparation.prepareVideo(context, uri, videoTrimStart, videoTrimEnd, verticalClip = postKind == "clip")
                            if (prepared.file.length() > 100L*1024L*1024L) error("Подготовленное видео превышает 100 МБ.")
                            selectedMedia.forEach { it.file.delete() }
                            selectedMedia = listOf(LocalSocialMedia(prepared.file, prepared.displayName, "video/mp4", videoTrimEnd-videoTrimStart))
                            videoUri = null
                            error = null
                        } catch (e: Exception) { error = e.message ?: "Не удалось обработать видео." }
                        finally { processingMedia = false }
                    }
                }) { Text("Обрезать и подготовить") }
            },
            dismissButton = { TextButton(onClick = { showVideoEditor = false; videoUri = null }) { Text("Отмена") } }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Исключения приватности") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Выбранные друзья не увидят эту публикацию независимо от выбранной аудитории.", color = FeedMuted, fontSize = 11.sp)
                    friends.forEach { friend ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                            if (friend.id in excludedUsers) excludedUsers = excludedUsers - friend.id
                            else if (excludedUsers.size < 200) excludedUsers = excludedUsers + friend.id
                            else error = "Можно исключить не более 200 друзей."
                        }.padding(vertical = 3.dp)) {
                            Checkbox(checked = friend.id in excludedUsers, onCheckedChange = { checked ->
                                if (!checked) excludedUsers = excludedUsers - friend.id
                                else if (excludedUsers.size < 200) excludedUsers = excludedUsers + friend.id
                                else error = "Можно исключить не более 200 друзей."
                            })
                            Column {
                                Text(friend.displayName, color = FeedInk, fontSize = 13.sp)
                                friend.username?.let { Text("@$it", color = FeedMuted, fontSize = 10.sp) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPrivacyDialog = false }) { Text("Готово") } }
        )
    }

    reportTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { reportTarget = null },
            title = { Text("Пожаловаться на публикацию") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf("spam" to "Спам", "harassment" to "Травля", "hate" to "Ненависть", "violence" to "Насилие", "sexual_content" to "Неприемлемый контент", "scam" to "Мошенничество", "copyright" to "Нарушение авторских прав", "other" to "Другое").forEach { (key,label) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { reportReason = key }) {
                            RadioButton(selected = reportReason == key, onClick = { reportReason = key })
                            Text(label, color = FeedInk, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(reportDetails, { reportDetails = it.take(1000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Комментарий (необязательно)") }, minLines = 2)
                }
            },
            confirmButton = { TextButton(onClick = {
                reportTarget = null
                scope.launch { val result = gateway.reportSocialPost(session,target.id,reportReason,reportDetails); if (result.error != null) error = result.error else error = "Жалоба отправлена модераторам."; reportDetails = "" }
            }) { Text("Отправить жалобу") } },
            dismissButton = { TextButton(onClick = { reportTarget = null }) { Text("Отмена") } }
        )
    }

    if (showAnalytics) {
        val stats = analytics
        AlertDialog(
            onDismissRequest = { showAnalytics = false },
            title = { Text("Аналитика автора") },
            text = {
                if (stats == null) Text("Нет данных.") else Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(7, 30, 90, 365).forEach { period ->
                            FilterChip(selected = analyticsPeriodDays == period, onClick = {
                                if (analyticsPeriodDays != period) {
                                    analyticsPeriodDays = period
                                    scope.launch {
                                        analyticsLoading = true
                                        val result = gateway.loadMySocialAnalytics(session, period)
                                        if (result.error != null) error = result.error else analytics = result.value
                                        analyticsLoading = false
                                    }
                                }
                            }, label = { Text(when(period) { 7 -> "7 дн."; 30 -> "30 дн."; 90 -> "90 дн."; else -> "Год" }, fontSize = 10.sp) })
                        }
                    }
                    if (analyticsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Публикации", stats.postsCount.toString(), Modifier.weight(1f))
                        AnalyticsTile("Просмотры", stats.viewsCount.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Охват", stats.reachCount.toString(), Modifier.weight(1f))
                        AnalyticsTile("Лайки", stats.likesCount.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Комментарии", stats.commentsCount.toString(), Modifier.weight(1f))
                        AnalyticsTile("Репосты", stats.sharesCount.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Подписчики", stats.followersTotal.toString(), Modifier.weight(1f))
                        AnalyticsTile("Платные подписки", stats.paidSubscribers.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Чаевые", java.text.NumberFormat.getCurrencyInstance(java.util.Locale("ru","RU")).apply { currency = java.util.Currency.getInstance(stats.tipCurrency) }.format(stats.tipRevenueMinor / 100.0), Modifier.weight(1f))
                        AnalyticsTile("Прирост", if (stats.netFollowerGrowth >= 0) "+${stats.netFollowerGrowth}" else stats.netFollowerGrowth.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnalyticsTile("Вовлечённость", "${(stats.engagementRate * 100).coerceIn(0.0, 1000.0).let { String.format(java.util.Locale.US, "%.1f%%", it) }}", Modifier.weight(1f))
                        AnalyticsTile("Досмотры клипов", "${(stats.clipCompletionRate * 100).coerceIn(0.0, 100.0).toInt()}%", Modifier.weight(1f))
                    }
                    Text("Средний просмотр клипа: ${(stats.averageClipWatchRatio * 100).coerceIn(0.0,100.0).toInt()}% · время просмотра: ${stats.clipWatchTimeMs / 3_600_000} ч", color = FeedMuted, fontSize = 10.sp)
                    if (stats.followerSources.isNotEmpty()) {
                        Text("Источники новых подписок", color = FeedInk, fontWeight = FontWeight.SemiBold)
                        stats.followerSources.forEach { (source, count) -> Text("${when(source){"profile"->"Профиль";"feed"->"Лента";"search"->"Поиск";"shared_link"->"Ссылка";"suggested"->"Рекомендации";else->"Старые подписки"}} · $count", color = FeedMuted, fontSize = 11.sp) }
                    }
                    Text("Динамика за ${stats.periodDays} дней", color = FeedInk, fontWeight = FontWeight.SemiBold)
                    stats.daily.takeLast(14).forEach { day ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(day.day.takeLast(5), color = FeedMuted, fontSize = 10.sp, modifier = Modifier.width(48.dp))
                            Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(8.dp)).background(FeedLine)) {
                                Box(Modifier.fillMaxWidth((day.views.toFloat() / (stats.daily.maxOfOrNull { it.views }?.coerceAtLeast(1) ?: 1)).coerceIn(0f,1f)).fillMaxHeight().background(FeedPrimary, RoundedCornerShape(8.dp)))
                            }
                            Text("${day.views}", color = FeedMuted, fontSize = 10.sp, modifier = Modifier.width(40.dp).padding(start = 5.dp))
                        }
                    }
                    if (stats.topPosts.isNotEmpty()) {
                        Text("Популярные публикации", color = FeedInk, fontWeight = FontWeight.SemiBold)
                        stats.topPosts.take(5).forEach { post -> Text("${post.views} просмотров · ${post.likes} лайков — ${post.body}", color = FeedMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    OutlinedButton(onClick = {
                        val csv = buildString {
                            append("day,views,reach\n")
                            stats.daily.forEach { append("${it.day},${it.views},${it.reach}\n") }
                            append("\nfollowers_total,paid_subscribers,tip_revenue_minor,tip_currency\n")
                            append("${stats.followersTotal},${stats.paidSubscribers},${stats.tipRevenueMinor},${stats.tipCurrency}\n")
                            append("\nsource,count\n")
                            stats.followerSources.forEach { append("${it.first},${it.second}\n") }
                        }
                        val share = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_SUBJECT,"Pulse creator analytics").putExtra(Intent.EXTRA_TEXT,csv)
                        context.startActivity(Intent.createChooser(share,"Экспорт аналитики автора"))
                    }) { Text("Экспортировать CSV") }
                    Text("Охват и просмотры рассчитываются по зарегистрированным пользователям приложения.", color = FeedMuted, fontSize = 10.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showAnalytics = false }) { Text("Закрыть") } }
        )
    }

    if (showModeratorQueue) {
        AlertDialog(
            onDismissRequest = { showModeratorQueue = false },
            title = { Text("Очередь модерации") },
            text = {
                if (moderationQueue.isEmpty()) Text("Открытых жалоб нет.", color = FeedMuted)
                else Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    moderationQueue.forEach { report ->
                        Column(Modifier.fillMaxWidth().border(1.dp, FeedLine, RoundedCornerShape(10.dp)).padding(9.dp)) {
                            Text("${report.reason} · ${report.authorName}", color = FeedInk, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(report.postBody, color = FeedMuted, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (report.details.isNotBlank()) Text("Комментарий: ${report.details}", color = FeedMuted, fontSize = 10.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { scope.launch { val result=gateway.reviewSocialReport(session,report.id,"dismiss_report"); if(result.error!=null) error=result.error else { moderationQueue=gateway.loadSocialModerationQueue(session).value.orEmpty() } } }) { Text("Отклонить") }
                                TextButton(onClick = { scope.launch { val result=gateway.reviewSocialReport(session,report.id,"limit_post"); if(result.error!=null) error=result.error else { moderationQueue=gateway.loadSocialModerationQueue(session).value.orEmpty() } } }) { Text("Ограничить") }
                                TextButton(onClick = { scope.launch { val result=gateway.reviewSocialReport(session,report.id,"remove_post"); if(result.error!=null) error=result.error else { moderationQueue=gateway.loadSocialModerationQueue(session).value.orEmpty() } } }) { Text("Удалить", color = FeedDanger) }
                                if (report.status == "removed" || report.status == "reviewing") {
                                    TextButton(onClick = { scope.launch { val result=gateway.reviewSocialReport(session,report.id,"restore_post"); if(result.error!=null) error=result.error else { moderationQueue=gateway.loadSocialModerationQueue(session).value.orEmpty() } } }) { Text("Восстановить") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showModeratorQueue = false }) { Text("Закрыть") } }
        )
    }

    if (showStoryComposer) {
        StoryComposerDialog(
            gateway = gateway, session = session, friends = friends,
            onDismiss = { showStoryComposer = false },
            onPublished = { scope.launch { stories = gateway.loadActiveStories(session).value.orEmpty() } },
            onError = { error = it }
        )
    }

    activeStory?.let { story ->
        StoryViewerDialog(
            story = story, gateway = gateway, session = session, replies = storyReplies, viewers = storyViewers,
            onDismiss = { activeStory = null },
            onReply = { body -> scope.launch {
                val result = gateway.replyToStory(session, story.id, body)
                if (result.error != null) error = result.error
                else storyReplies = gateway.loadStoryReplies(session, story.id).value.orEmpty()
            } },
            onReact = { emoji -> scope.launch {
                val result = gateway.toggleStoryReaction(session, story.id, emoji)
                if (result.error != null) error = result.error else {
                    val refreshed = gateway.loadActiveStories(session).value.orEmpty()
                    stories = refreshed
                    activeStory = refreshed.firstOrNull { it.id == story.id } ?: story
                }
            } },
            onArchive = { scope.launch {
                val result = gateway.archiveStory(session, story.id)
                if (result.error != null) error = result.error else { activeStory = null; stories = gateway.loadActiveStories(session).value.orEmpty() }
            } },
            onLoadViewers = { scope.launch {
                val result = gateway.loadStoryViewers(session, story.id)
                if (result.error != null) error = result.error else storyViewers = result.value.orEmpty()
            } }
        )
    }

    if (showStoryArchive) {
        StoryArchiveDialog(stories = storyArchive, onDismiss = { showStoryArchive = false }, onRepublish = { storyId ->
            scope.launch {
                val result = gateway.republishArchivedStory(session, storyId)
                if (result.error != null) error = result.error else {
                    storyArchive = gateway.loadStoryArchive(session).value.orEmpty()
                    stories = gateway.loadActiveStories(session).value.orEmpty()
                }
            }
        })
    }
}

@Composable
private fun SocialPostCard(
    post: SocialPostUi,
    comments: List<SocialCommentUi>?,
    commentsExpanded: Boolean,
    commentDraft: String,
    onCommentDraftChange: (String) -> Unit,
    onLike: () -> Unit,
    onToggleComments: () -> Unit,
    onSendComment: () -> Unit,
    onRepost: () -> Unit,
    onQuote: () -> Unit,
    onReport: () -> Unit,
    onHashtag: (String) -> Unit,
    onFollow: () -> Unit,
    onFeedFeedback: (String) -> Unit,
    onShare: () -> Unit
) {
    var actionsExpanded by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(17.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp)) {
            if (post.repostOfId != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Repeat, contentDescription = null, tint = FeedMuted, modifier = Modifier.size(14.dp))
                Text("Репост публикации ${post.originalAuthorName ?: "пользователя"}", color = FeedMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 5.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).background(FeedPrimary.copy(alpha=.12f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(post.authorName.take(1).uppercase(), color = FeedPrimary, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f).padding(start = 9.dp)) {
                    Text(post.authorName, color = FeedInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("@${post.username ?: "user"} · ${post.createdAt.replace('T',' ').take(16)}", color = FeedMuted, fontSize = 10.sp)
                }
                if (post.postKind == "clip") Surface(color = FeedPrimary.copy(alpha=.1f), shape = RoundedCornerShape(9.dp)) {
                    Text("КЛИП", color = FeedPrimary, fontWeight = FontWeight.Bold, fontSize = 9.sp, modifier = Modifier.padding(horizontal=7.dp, vertical=4.dp))
                }
                if (post.authorId.isNotBlank()) TextButton(onClick=onFollow,contentPadding=PaddingValues(horizontal=4.dp)) {
                    Text(if(post.isFollowing) "Вы подписаны" else "Подписаться",fontSize=9.sp)
                }
                Box {
                    IconButton(onClick = { actionsExpanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Действия", tint = FeedMuted) }
                    DropdownMenu(expanded = actionsExpanded, onDismissRequest = { actionsExpanded = false }) {
                        DropdownMenuItem(text={Text("Цитировать")},onClick={actionsExpanded=false;onQuote()})
                        DropdownMenuItem(text={Text("Репост")},onClick={actionsExpanded=false;onRepost()})
                        DropdownMenuItem(text={Text("Поделиться…")},onClick={actionsExpanded=false;onShare()})
                        DropdownMenuItem(text={Text("Не интересно")},onClick={actionsExpanded=false;onFeedFeedback("not_interested")})
                        DropdownMenuItem(text={Text("Скрыть публикации автора")},onClick={actionsExpanded=false;onFeedFeedback("hide_author")})
                        DropdownMenuItem(text={Text("Пожаловаться")},onClick={actionsExpanded=false;onReport()})
                    }
                }
            }
            if (post.body.isNotBlank()) HashtagText(post.body, post.hashtags, onHashtag, Modifier.padding(top=10.dp))
            if (post.originalAuthorName != null && post.repostOfId != null) {
                Column(Modifier.fillMaxWidth().padding(top=8.dp).border(1.dp,FeedLine,RoundedCornerShape(10.dp)).padding(9.dp)) {
                    Text(post.originalAuthorName, color=FeedMuted, fontSize=11.sp, fontWeight=FontWeight.SemiBold)
                    post.originalBody?.let { Text(it,color=FeedInk,fontSize=13.sp) }
                }
            }
            post.mediaItems.forEach { media ->
                if (media.mimeType.startsWith("video/")) {
                    SocialVideoPlayer(media.url, post.postKind == "clip")
                } else {
                    coil.compose.AsyncImage(model=media.url, contentDescription="Изображение публикации",
                        contentScale=androidx.compose.ui.layout.ContentScale.Crop,
                        modifier=Modifier.fillMaxWidth().padding(top=8.dp).heightIn(min=140.dp,max=380.dp).clip(RoundedCornerShape(12.dp)))
                }
            }
            if (post.hashtags.isNotEmpty()) {
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp),modifier=Modifier.padding(top=6.dp)) {
                    post.hashtags.take(6).forEach { tag -> Text("#$tag",color=FeedPrimary,fontSize=10.sp,modifier=Modifier.clickable { onHashtag(tag) }) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=onLike,contentPadding=PaddingValues(horizontal=7.dp)) {
                    Icon(Icons.Default.Favorite,contentDescription=null,tint=if(post.likedByMe) Color(0xFFE34B68) else FeedMuted)
                    Text("${post.likes}",color=FeedMuted,modifier=Modifier.padding(start=4.dp))
                }
                TextButton(onClick=onToggleComments,contentPadding=PaddingValues(horizontal=7.dp)) {
                    Icon(Icons.Default.ChatBubbleOutline,contentDescription=null,tint=FeedMuted)
                    Text("${post.comments}",color=FeedMuted,modifier=Modifier.padding(start=4.dp))
                }
                TextButton(onClick=onRepost,contentPadding=PaddingValues(horizontal=7.dp)) {
                    Icon(Icons.Default.Repeat,contentDescription=null,tint=FeedMuted)
                    Text("${post.shares}",color=FeedMuted,modifier=Modifier.padding(start=4.dp))
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.Visibility,color=FeedMuted,contentDescription=null,modifier=Modifier.size(14.dp))
                Text("${post.views}",color=FeedMuted,fontSize=10.sp,modifier=Modifier.padding(start=3.dp))
            }
            if (commentsExpanded) {
                Divider(color=FeedLine)
                comments.orEmpty().forEach { comment ->
                    Column(Modifier.fillMaxWidth().padding(vertical=5.dp)) {
                        Text(comment.authorName+(comment.username?.let{" · @$it"}?:""),color=FeedInk,fontSize=11.sp,fontWeight=FontWeight.SemiBold)
                        Text(comment.body,color=FeedInk,fontSize=12.sp)
                    }
                }
                if (comments == null) Text("Загружаем комментарии…",color=FeedMuted,fontSize=11.sp)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    OutlinedTextField(value=commentDraft,onValueChange=onCommentDraftChange,modifier=Modifier.weight(1f),placeholder={Text("Комментарий")},maxLines=3)
                    IconButton(enabled=commentDraft.isNotBlank(),onClick=onSendComment) { Icon(Icons.Default.Send,contentDescription="Отправить комментарий",tint=FeedPrimary) }
                }
            }
        }
    }
}

@Composable
private fun HashtagText(body: String, hashtags: List<String>, onHashtag: (String) -> Unit, modifier: Modifier = Modifier) {
    Text(body, color=FeedInk, fontSize=14.sp, modifier=modifier)
}

@Composable
private fun SocialVideoPlayer(url: String, isClip: Boolean) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(url)); playWhenReady=false; prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { viewContext -> PlayerView(viewContext).apply {
            useController=true
            resizeMode=if(isClip) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            this.player=player
        } },
        update = { it.player=player; it.resizeMode=if(isClip) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
        modifier=Modifier.fillMaxWidth().padding(top=8.dp).height(if(isClip) 500.dp else 250.dp).clip(RoundedCornerShape(12.dp))
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SocialClipsViewer(
    posts: List<SocialPostUi>,
    initialPostId: String? = null,
    onDismiss: () -> Unit,
    onAuthor: (SocialPostUi) -> Unit,
    onLike: (SocialPostUi) -> Unit,
    onShare: (SocialPostUi) -> Unit,
    onWatch: (String, String, Long, Long, Boolean, Boolean) -> Unit
) {
    if (posts.isEmpty()) return
    val initialPage = remember(posts, initialPostId) { posts.indexOfFirst { it.id == initialPostId }.coerceAtLeast(0) }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { posts.size })
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VerticalPager(
                state = pagerState,
                key = { index -> posts[index].id },
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val post = posts[page]
                val video = post.mediaItems.firstOrNull { it.mimeType.startsWith("video/") }
                if (video != null) {
                    SocialClipPage(
                        post = post,
                        videoUrl = video.url,
                        active = pagerState.currentPage == page,
                        onLike = { onLike(post) },
                        onShare = { onShare(post) },
                        onAuthor = { onAuthor(post) },
                        onWatch = onWatch
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Закрыть клипы", tint = Color.White)
            }
            Surface(
                color = Color.Black.copy(alpha = 0.48f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.TopStart).padding(14.dp)
            ) {
                Text("${pagerState.currentPage + 1} / ${posts.size}", color = Color.White, fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun SocialClipPage(
    post: SocialPostUi,
    videoUrl: String,
    active: Boolean,
    onLike: () -> Unit,
    onShare: () -> Unit,
    onAuthor: () -> Unit,
    onWatch: (String, String, Long, Long, Boolean, Boolean) -> Unit
) {
    val context = LocalContext.current
    val player = remember(videoUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(videoUrl))
            // A clip must reach STATE_ENDED so completion/watch-ratio analytics are recorded.
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = false
            prepare()
        }
    }
    val watchSessionId = remember(post.id) { java.util.UUID.randomUUID().toString() }
    var watchedMs by remember(post.id) { mutableLongStateOf(0L) }
    var durationMs by remember(post.id) { mutableLongStateOf(0L) }
    var completionReported by remember(post.id) { mutableStateOf(false) }
    var startedViewing by remember(post.id) { mutableStateOf(false) }
    val onWatchState = rememberUpdatedState(onWatch)
    DisposableEffect(player, post.id) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val duration = player.duration.takeIf { it > 0L }?.coerceAtMost(90_000L) ?: return
                durationMs = duration
                if (playbackState == Player.STATE_ENDED && !completionReported) {
                    completionReported = true
                    // STATE_ENDED is emitted after natural playback; it also covers short clips
                    // that finish before the periodic watch sampler's first tick.
                    onWatchState.value(post.id, watchSessionId, duration, duration, true, false)
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    LaunchedEffect(active, player, post.id) {
        if (active) {
            startedViewing = true
            player.playWhenReady = true
            player.play()
            var lastPosition = player.currentPosition.coerceAtLeast(0L)
            while (true) {
                kotlinx.coroutines.delay(5_000L)
                val duration = player.duration.takeIf { it > 0L }?.coerceAtMost(90_000L) ?: continue
                durationMs = duration
                val position = player.currentPosition.coerceAtLeast(0L)
                if (player.isPlaying) {
                    val delta = position - lastPosition
                    if (delta in 0L..10_000L) watchedMs = (watchedMs + delta).coerceAtMost(duration)
                    if (watchedMs > 0L) onWatchState.value(post.id, watchSessionId, watchedMs, duration, false, false)
                }
                lastPosition = position
                if (player.playbackState == Player.STATE_ENDED) break
            }
        } else {
            player.pause()
            player.playWhenReady = false
            val duration = player.duration.takeIf { it > 0L }?.coerceAtMost(90_000L) ?: durationMs
            if (startedViewing && duration > 0L) {
                if (!completionReported) onWatchState.value(post.id, watchSessionId, watchedMs.coerceAtMost(duration), duration, false, watchedMs < 10_000L)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext -> PlayerView(viewContext).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                this.player = player
            } },
            update = { it.player = player; it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM },
            modifier = Modifier.fillMaxSize()
        )
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.48f)).padding(horizontal = 18.dp, vertical = 20.dp)
        ) {
            Text(post.authorName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onAuthor))
            if (post.body.isNotBlank()) Text(post.body, color = Color.White, fontSize = 13.sp,
                maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            if (post.hashtags.isNotEmpty()) Text(post.hashtags.take(6).joinToString(" ") { "#$it" },
                color = Color.White.copy(alpha = 0.84f), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 7.dp)) {
                TextButton(onClick = onLike) {
                    Icon(Icons.Default.Favorite, contentDescription = null, tint = Color.White)
                    Text(" ${post.likes}", color = Color.White)
                }
                TextButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = null, tint = Color.White)
                    Text(" Поделиться", color = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Text("${post.views} просмотров", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun AnalyticsTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(color=FeedCanvas,shape=RoundedCornerShape(10.dp),modifier=modifier) {
        Column(Modifier.padding(9.dp)) {
            Text(value,color=FeedInk,fontWeight=FontWeight.Bold,fontSize=19.sp)
            Text(label,color=FeedMuted,fontSize=10.sp)
        }
    }
}

private fun shareSocialPost(context: Context, post: SocialPostUi): Boolean {
    val text = buildString {
        append(post.authorName).append("\n")
        append(post.body)
        if (post.hashtags.isNotEmpty()) append("\n").append(post.hashtags.joinToString(" ") { "#$it" })
        append("\n\nPulse Messenger · пост ").append(post.id)
    }
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text)
    return runCatching {
        context.startActivity(Intent.createChooser(intent,"Поделиться публикацией"))
        true
    }.getOrDefault(false)
}

private fun formatFeedDuration(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0L)/1000L
    return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60)
}
