package com.pulse.messenger

import com.pulse.messenger.cloud.*

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.telephony.PhoneNumberUtils
import android.graphics.Bitmap
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.ContactsContract
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.credentials.CredentialManager
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.BusinessCenter
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.BotInlineButtonUi
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.ContactUi
import com.pulse.messenger.data.LocalMessengerStore
import com.pulse.messenger.data.MainTab
import com.pulse.messenger.data.PortableDraftCrypto
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.PendingChatMutation
import com.pulse.messenger.data.PendingTextMessage
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.data.RichMessageText
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.organizeChats
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.ProfileRules
import com.pulse.messenger.media.MediaPreparation
import com.pulse.messenger.media.MediaCacheManager
import com.pulse.messenger.cloud.PulseAuthScreen
import com.pulse.messenger.cloud.PulsePasswordRecoveryScreen
import com.pulse.messenger.cloud.CloudNewChatDialog
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.OAuthPkceStore
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.account.AccountBackupCrypto
import com.pulse.messenger.account.AccountBackupArchive
import com.pulse.messenger.account.ChunkedBackupCrypto
import com.pulse.messenger.cloud.SavedGlobalSearchCloudUi
import com.pulse.messenger.cloud.CloudUserProfile
import com.pulse.messenger.cloud.BlockedUserUi
import com.pulse.messenger.cloud.MessagingPrivacyUi
import com.pulse.messenger.cloud.PasskeyUi
import com.pulse.messenger.cloud.PasskeyInputPolicy
import com.pulse.messenger.cloud.MfaGateUiState
import com.pulse.messenger.cloud.PulseMfaChallengeScreen
import com.pulse.messenger.cloud.MfaGateUnavailableScreen
import com.pulse.messenger.cloud.TotpSecurityPanel
import com.pulse.messenger.cloud.ChannelUi
import com.pulse.messenger.cloud.ChannelMessageUi
import com.pulse.messenger.cloud.ChannelMemberUi
import com.pulse.messenger.cloud.ChannelUpload
import com.pulse.messenger.cloud.ChannelCommentUi
import com.pulse.messenger.cloud.ChannelStatisticsUi
import com.pulse.messenger.cloud.ChannelScheduledPostUi
import com.pulse.messenger.cloud.ChannelAdminActionUi
import com.pulse.messenger.cloud.ChannelSubscriptionTierUi
import com.pulse.messenger.cloud.AppNotificationUi
import com.pulse.messenger.cloud.NotificationPreferenceUi
import com.pulse.messenger.cloud.NotificationMasterSettingUi
import com.pulse.messenger.cloud.NotificationQuietHoursUi
import com.pulse.messenger.cloud.GlobalSearchResultUi
import com.pulse.messenger.cloud.GroupMemberUi
import com.pulse.messenger.cloud.GroupAdminActionUi
import com.pulse.messenger.cloud.GroupPermissionsUi
import com.pulse.messenger.cloud.FriendUi
import com.pulse.messenger.cloud.FriendRequestUi
import com.pulse.messenger.cloud.SocialPostUi
import com.pulse.messenger.cloud.SocialCommentUi
import com.pulse.messenger.cloud.StoryUi
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.cloud.AuthSessionUi
import com.pulse.messenger.cloud.DeviceProofUi
import com.pulse.messenger.cloud.SessionRefreshCoordinator
import com.pulse.messenger.cloud.SessionRefreshOutcome
import java.util.UUID
import java.util.Calendar
import java.util.TimeZone
import java.text.SimpleDateFormat
import java.util.Locale
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.firebase.messaging.FirebaseMessaging
import com.pulse.messenger.push.PulseMessagingService
import com.pulse.messenger.location.awaitCurrentLocation
import com.pulse.messenger.push.NotificationQuietHours
import com.pulse.messenger.calls.CallController
import com.pulse.messenger.calls.GroupCallDialog
import com.pulse.messenger.calls.ActiveCallUi
import org.webrtc.SurfaceViewRenderer
import androidx.compose.ui.window.DialogProperties
import okhttp3.WebSocket
import kotlinx.coroutines.Job
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NorthWest



internal data class SavedGlobalSearch(
    val query: String,
    val fromDate: String?,
    val toDate: String?,
    val author: String,
    val messageType: String,
    val minSizeMb: String,
    val maxSizeMb: String,
    val sortMode: String
)

@Composable
internal fun GlobalSearchScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onClose: () -> Unit,
    onSelect: (GlobalSearchResultUi) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<GlobalSearchResultUi>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(false) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var searchGeneration by remember { mutableStateOf(0) }
    var sortMode by remember { mutableStateOf("relevance") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("Всё") }
    var filtersExpanded by remember { mutableStateOf(false) }
    var fromDate by remember { mutableStateOf<String?>(null) }
    var toDate by remember { mutableStateOf<String?>(null) }
    var authorFilter by remember { mutableStateOf("") }
    var messageTypeFilter by remember { mutableStateOf("") }
    var minFileSizeMb by remember { mutableStateOf("") }
    var maxFileSizeMb by remember { mutableStateOf("") }
    val context = LocalContext.current
    val searchScope = rememberCoroutineScope()
    val searchPrefs = remember(session.userId) {
        context.getSharedPreferences("pulse_global_search_${session.userId}", android.content.Context.MODE_PRIVATE)
    }

    fun readRecentQueries(): List<String> {
        val array = runCatching { JSONArray(searchPrefs.getString("recent_queries", "[]")) }.getOrNull()
            ?: JSONArray()
        return (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { value -> value.isNotBlank() } }
            .distinct().take(12)
    }

    fun readSavedSearches(): List<SavedGlobalSearch> {
        val array = runCatching { JSONArray(searchPrefs.getString("saved_searches", "[]")) }.getOrNull()
            ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val savedQuery = item.optString("query").trim()
            if (savedQuery.isBlank()) return@mapNotNull null
            SavedGlobalSearch(
                query = savedQuery,
                fromDate = item.optString("fromDate").takeIf { it.isNotBlank() && it != "null" },
                toDate = item.optString("toDate").takeIf { it.isNotBlank() && it != "null" },
                author = item.optString("author"),
                messageType = item.optString("messageType"),
                minSizeMb = item.optString("minSizeMb"),
                maxSizeMb = item.optString("maxSizeMb"),
                sortMode = if (item.optString("sortMode") == "newest") "newest" else "relevance"
            )
        }.distinctBy { listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType, it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|") }
            .take(20)
    }

    var recentQueries by remember(session.userId) { mutableStateOf(readRecentQueries()) }
    var savedSearches by remember(session.userId) { mutableStateOf(readSavedSearches()) }
    var savedSearchSyncStatus by remember(session.userId) { mutableStateOf("Синхронизация сохранённых поисков…") }
    var recentSearchSyncStatus by remember(session.userId) { mutableStateOf("Синхронизация истории…") }

    fun persistSavedSearches() {
        val array = JSONArray()
        savedSearches.forEach { saved ->
            array.put(JSONObject()
                .put("query", saved.query)
                .put("fromDate", saved.fromDate ?: JSONObject.NULL)
                .put("toDate", saved.toDate ?: JSONObject.NULL)
                .put("author", saved.author)
                .put("messageType", saved.messageType)
                .put("minSizeMb", saved.minSizeMb)
                .put("maxSizeMb", saved.maxSizeMb)
                .put("sortMode", saved.sortMode))
        }
        searchPrefs.edit().putString("saved_searches", array.toString()).apply()
    }

    fun toCloudSavedSearch(saved: SavedGlobalSearch) = SavedGlobalSearchCloudUi(
        saved.query, saved.fromDate, saved.toDate, saved.author, saved.messageType,
        saved.minSizeMb, saved.maxSizeMb, saved.sortMode
    )

    LaunchedEffect(session.userId) {
        val clearPending = searchPrefs.getBoolean("pending_clear_recent_queries", false)
        if (clearPending) {
            val cleared = gateway.clearRecentGlobalSearches(session)
            if (cleared.isSuccess) searchPrefs.edit().putBoolean("pending_clear_recent_queries", false).apply()
        }
        if (!searchPrefs.getBoolean("pending_clear_recent_queries", false)) {
            val cloudHistory = gateway.listRecentGlobalSearches(session)
            if (cloudHistory.error == null) {
                val localOnly = recentQueries.filterNot { local ->
                    cloudHistory.value.orEmpty().any { it.equals(local, ignoreCase = true) }
                }
                recentQueries = (cloudHistory.value.orEmpty() + localOnly).distinctBy { it.lowercase(Locale.ROOT) }.take(12)
                val historyJson = JSONArray().apply { recentQueries.forEach { put(it) } }
                searchPrefs.edit().putString("recent_queries", historyJson.toString()).apply()
                var failed = false
                localOnly.forEach { local ->
                    if (!gateway.upsertRecentGlobalSearch(session, local).isSuccess) failed = true
                }
                recentSearchSyncStatus = if (failed) "История сохранена локально; часть запросов ожидает синхронизации" else "История синхронизирована"
            } else {
                recentSearchSyncStatus = "Облако недоступно — история хранится на устройстве"
            }
        } else {
            recentSearchSyncStatus = "Ожидается очистка истории в облаке"
        }
    }

    LaunchedEffect(session.userId) {
        val response = gateway.listSavedGlobalSearches(session)
        if (response.error != null) {
            savedSearchSyncStatus = "Облако недоступно — используются локальные поиски"
        } else {
            val pendingArray = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
            val pendingDeleteKeys = (0 until pendingArray.length()).mapNotNull { pendingArray.optString(it).takeIf(String::isNotBlank) }.toMutableSet()
            val fetchedCloud = response.value.orEmpty()
            fetchedCloud.filter { gateway.savedGlobalSearchKey(it) in pendingDeleteKeys }.forEach { deletedPreset ->
                if (gateway.deleteSavedGlobalSearch(session, deletedPreset).isSuccess) {
                    pendingDeleteKeys.remove(gateway.savedGlobalSearchKey(deletedPreset))
                }
            }
            val pendingJson = JSONArray().apply { pendingDeleteKeys.forEach { put(it) } }
            searchPrefs.edit().putString("pending_delete_keys", pendingJson.toString()).apply()
            val remote = fetchedCloud.filter { gateway.savedGlobalSearchKey(it) !in pendingDeleteKeys }.map { cloud ->
                SavedGlobalSearch(cloud.query, cloud.fromDate, cloud.toDate, cloud.author,
                    cloud.messageType, cloud.minSizeMb, cloud.maxSizeMb, cloud.sortMode)
            }
            val remoteKeys = remote.map {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|")
            }.toSet()
            val localOnly = savedSearches.filter {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|") !in remoteKeys
            }
            savedSearches = (remote + localOnly).distinctBy {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|")
            }.take(20)
            persistSavedSearches()
            var uploadFailed = false
            localOnly.forEach { localPreset ->
                if (!gateway.upsertSavedGlobalSearch(session, toCloudSavedSearch(localPreset)).isSuccess) {
                    uploadFailed = true
                }
            }
            savedSearchSyncStatus = if (uploadFailed) "Часть локальных поисков пока не удалось отправить в облако" else
                "Сохранённые поиски синхронизированы"
        }
    }

    fun rememberRecentQuery(value: String) {
        val clean = value.trim()
        if (clean.length < 2) return
        recentQueries = (listOf(clean) + recentQueries.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
        val array = JSONArray()
        recentQueries.forEach { value -> array.put(value) }
        searchPrefs.edit().putString("recent_queries", array.toString()).apply()
        searchScope.launch {
            val result = gateway.upsertRecentGlobalSearch(session, clean)
            recentSearchSyncStatus = if (result.isSuccess) "История синхронизирована" else
                "Запрос сохранён на устройстве; синхронизация повторится позже"
        }
    }

    fun saveCurrentSearch() {
        val clean = query.trim()
        if (clean.length < 2) return
        val preset = SavedGlobalSearch(
            clean, fromDate, toDate, authorFilter.trim(), messageTypeFilter,
            minFileSizeMb, maxFileSizeMb, sortMode
        )
        savedSearches = (listOf(preset) + savedSearches.filterNot {
            it.query == preset.query && it.fromDate == preset.fromDate && it.toDate == preset.toDate &&
                it.author == preset.author && it.messageType == preset.messageType &&
                it.minSizeMb == preset.minSizeMb && it.maxSizeMb == preset.maxSizeMb &&
                it.sortMode == preset.sortMode
        }).take(20)
        persistSavedSearches()
        val presetKey = gateway.savedGlobalSearchKey(toCloudSavedSearch(preset))
        val pendingKeys = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
        val remainingPending = (0 until pendingKeys.length()).map { pendingKeys.optString(it) }.filterNot { it == presetKey }
        searchPrefs.edit().putString("pending_delete_keys", JSONArray(remainingPending).toString()).apply()
        searchScope.launch {
            val cloudResult = gateway.upsertSavedGlobalSearch(session, toCloudSavedSearch(preset))
            savedSearchSyncStatus = if (cloudResult.isSuccess) "Поиск сохранён в облаке" else
                "Сохранено на устройстве; облако недоступно"
        }
    }

    fun applySavedSearch(saved: SavedGlobalSearch) {
        query = saved.query
        fromDate = saved.fromDate
        toDate = saved.toDate
        authorFilter = saved.author
        messageTypeFilter = saved.messageType
        minFileSizeMb = saved.minSizeMb
        maxFileSizeMb = saved.maxSizeMb
        sortMode = saved.sortMode
        filtersExpanded = saved.fromDate != null || saved.toDate != null || saved.author.isNotBlank() ||
            saved.messageType.isNotBlank() || saved.minSizeMb.isNotBlank() || saved.maxSizeMb.isNotBlank()
        filter = "Всё"
    }

    fun removeSavedSearch(saved: SavedGlobalSearch) {
        savedSearches = savedSearches.filterNot { it == saved }
        persistSavedSearches()
        searchScope.launch {
            val cloudSaved = toCloudSavedSearch(saved)
            val cloudResult = gateway.deleteSavedGlobalSearch(session, cloudSaved)
            if (!cloudResult.isSuccess) {
                val pending = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
                val keys = (0 until pending.length()).map { pending.optString(it) }.toMutableSet()
                keys.add(gateway.savedGlobalSearchKey(cloudSaved))
                searchPrefs.edit().putString("pending_delete_keys", JSONArray(keys.toList()).toString()).apply()
            }
            savedSearchSyncStatus = if (cloudResult.isSuccess) "Удалено на всех устройствах" else
                "Удаление сохранено и будет повторено при следующей синхронизации"
        }
    }

    fun openDatePicker(isFromDate: Boolean) {
        val currentDate = if (isFromDate) fromDate else toDate
        val calendar = Calendar.getInstance()
        if (!currentDate.isNullOrBlank()) {
            val parsed = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(currentDate)
            }.getOrNull()
            if (parsed != null) calendar.time = parsed
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val selected = Calendar.getInstance().apply {
                    set(year, month, day, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val value = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(selected.time)
                if (isFromDate) fromDate = value else toDate = value
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun sizeMbToBytes(value: String): Long? {
        if (value.isBlank()) return null
        val mb = value.trim().toLongOrNull() ?: return null
        if (mb < 0 || mb > Long.MAX_VALUE / (1024L * 1024L)) return null
        return mb * 1024L * 1024L
    }

    val minBytes = sizeMbToBytes(minFileSizeMb)
    val maxBytes = sizeMbToBytes(maxFileSizeMb)
    val hasSizeInput = minFileSizeMb.isNotBlank() || maxFileSizeMb.isNotBlank()
    val hasAdvancedFilters = fromDate != null || toDate != null ||
        authorFilter.isNotBlank() || messageTypeFilter.isNotBlank() || hasSizeInput
    val hasInvalidSize = hasSizeInput &&
        ((minFileSizeMb.isNotBlank() && minBytes == null) ||
            (maxFileSizeMb.isNotBlank() && maxBytes == null))
    val invalidSizeRange = minBytes != null && maxBytes != null && minBytes > maxBytes
    val invalidDateRange = fromDate != null && toDate != null && fromDate!! > toDate!!

    LaunchedEffect(
        query, session.userId, fromDate, toDate, authorFilter,
        messageTypeFilter, minFileSizeMb, maxFileSizeMb, sortMode
    ) {
        searchGeneration += 1
        val generation = searchGeneration
        val clean = query.trim()
        loadingMore = false
        hasMore = false
        loadMoreError = null
        if (clean.length < 2) {
            results = emptyList()
            loading = false
            error = null
        } else if (hasInvalidSize || invalidSizeRange || invalidDateRange) {
            results = emptyList()
            loading = false
            error = when {
                hasInvalidSize -> "Укажите размер файла целым неотрицательным числом в МБ."
                invalidSizeRange -> "Минимальный размер не может быть больше максимального."
                else -> "Начальная дата не может быть позже конечной."
            }
        } else {
            delay(350)
            loading = true
            rememberRecentQuery(clean)
            results = emptyList()
            error = null
            val response = gateway.searchEverythingAdvanced(
                session = session,
                query = clean,
                fromDate = fromDate,
                toDate = toDate,
                authorQuery = authorFilter,
                messageType = messageTypeFilter,
                minSizeBytes = minBytes,
                maxSizeBytes = maxBytes,
                sortMode = sortMode,
                pageSize = 51,
                offset = 0
            )
            if (generation == searchGeneration) {
                val fetched = response.value.orEmpty()
                results = fetched.take(50)
                hasMore = fetched.size > 50
                error = response.error
                loading = false
            }
        }
    }

    fun loadMoreResults() {
        if (loading || loadingMore || !hasMore) return
        val generation = searchGeneration
        searchScope.launch {
            loadingMore = true
            loadMoreError = null
            val response = gateway.searchEverythingAdvanced(
                session = session,
                query = query.trim(),
                fromDate = fromDate,
                toDate = toDate,
                authorQuery = authorFilter,
                messageType = messageTypeFilter,
                minSizeBytes = minBytes,
                maxSizeBytes = maxBytes,
                sortMode = sortMode,
                pageSize = 51,
                offset = results.size
            )
            if (generation == searchGeneration) {
                if (response.error != null) {
                    loadMoreError = response.error
                } else {
                    val fetched = response.value.orEmpty()
                    val nextPage = fetched.take(50)
                    results = (results + nextPage).distinctBy { "${it.type}:${it.id}" }
                    hasMore = fetched.size > 50
                }
                loadingMore = false
            }
        }
    }

    val filters = listOf("Всё", "Сообщения", "Вложения", "Чаты", "Лента", "Каналы", "Люди")
    val filtered = results.filter { item ->
        when (filter) {
            "Сообщения" -> item.type == "message"
            "Вложения" -> item.type == "message_attachment"
            "Чаты" -> item.type == "chat"
            "Лента" -> item.type == "social_post"
            "Каналы" -> item.type == "channel" || item.type == "channel_message"
            "Люди" -> item.type == "profile"
            else -> true
        }
    }
    val messageTypeOptions = listOf(
        "" to "Любой тип",
        "text" to "Текст",
        "image" to "Фото",
        "video" to "Видео",
        "audio" to "Аудио",
        "file" to "Файл",
        "voice" to "Голосовое",
        "system" to "Системное"
    )

    Column(Modifier.fillMaxSize().background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk)
            }
            Text("Поиск", color = PulseInk, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            singleLine = true,
            placeholder = { Text("Сообщения, файлы, люди, каналы…", color = PulseMuted) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = PulseMuted) },
            trailingIcon = {
                if (query.isNotBlank()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Default.Close, contentDescription = "Очистить")
                }
            },
            shape = RoundedCornerShape(22.dp),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedContainerColor = PulseBackground,
                unfocusedContainerColor = PulseBackground,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent
            )
        )
        Text(
            "Операторы: from:@имя · after:ГГГГ-ММ-ДД · before:ГГГГ-ММ-ДД · type:photo · in:\"Название чата\"",
            color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEach { option ->
                Surface(
                    color = if (filter == option) PulsePrimary else Color.White,
                    shape = RoundedCornerShape(24.dp),
                    border = if (filter == option) null else androidx.compose.foundation.BorderStroke(1.dp, PulseLine),
                    modifier = Modifier.clickable { filter = option }
                ) {
                    Text(option, color = if (filter == option) Color.White else PulseMuted,
                        fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }


        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Сортировка", color = PulseMuted, fontSize = 12.sp)
            listOf("relevance" to "По релевантности", "newest" to "Сначала новые").forEach { (value, label) ->
                Surface(
                    color = if (sortMode == value) PulsePrimary else Color(0xFFF4F6FA),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.clickable { sortMode = value }
                ) {
                    Text(
                        label,
                        color = if (sortMode == value) Color.White else PulseMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { saveCurrentSearch() },
                enabled = query.trim().length >= 2
            ) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Сохранить", fontSize = 11.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { filtersExpanded = !filtersExpanded }) {
                Text(if (filtersExpanded) "Скрыть фильтры" else "Дополнительные фильтры")
            }
            if (hasAdvancedFilters) {
                TextButton(onClick = {
                    fromDate = null
                    toDate = null
                    authorFilter = ""
                    messageTypeFilter = ""
                    minFileSizeMb = ""
                    maxFileSizeMb = ""
                }) {
                    Text("Сбросить")
                }
            }
        }

        if (filtersExpanded) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Период", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { openDatePicker(true) }) {
                            Text(fromDate?.let { "С: $it" } ?: "С даты")
                        }
                        TextButton(onClick = { openDatePicker(false) }) {
                            Text(toDate?.let { "По: $it" } ?: "По дату")
                        }
                    }

                    OutlinedTextField(
                        value = authorFilter,
                        onValueChange = { authorFilter = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Автор (имя или username)") },
                        placeholder = { Text("Например, @alex") },
                        shape = RoundedCornerShape(12.dp)
                    )

                    Text(
                        "Тип сообщения",
                        color = PulseInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        messageTypeOptions.forEach { (value, label) ->
                            Surface(
                                color = if (messageTypeFilter == value) PulsePrimary else Color(0xFFF4F6FA),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.clickable { messageTypeFilter = value }
                            ) {
                                Text(
                                    label,
                                    color = if (messageTypeFilter == value) Color.White else PulseMuted,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Text(
                        "Размер вложения, МБ",
                        color = PulseInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = minFileSizeMb,
                            onValueChange = { minFileSizeMb = it.filter { char -> char.isDigit() } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("От") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp)
                        )
                        OutlinedTextField(
                            value = maxFileSizeMb,
                            onValueChange = { maxFileSizeMb = it.filter { char -> char.isDigit() } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("До") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                    Text(
                        "Дополнительные фильтры применяются к сообщениям и вложениям.",
                        color = PulseMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }

        when {
            query.trim().length < 2 -> Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Введите минимум два символа для поиска.", color = PulseMuted, fontSize = 13.sp)
                Text(savedSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                if (savedSearches.isNotEmpty()) {
                    Text("Сохранённые поиски", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(savedSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                    savedSearches.forEach { saved ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().clickable { applySavedSearch(saved) }.padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(saved.query, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    val details = buildList {
                                        if (saved.author.isNotBlank()) add("Автор: ${saved.author}")
                                        if (saved.fromDate != null || saved.toDate != null) add("${saved.fromDate ?: "…"} — ${saved.toDate ?: "…"}")
                                        if (saved.messageType.isNotBlank()) add("Тип: ${saved.messageType}")
                                        if (saved.minSizeMb.isNotBlank() || saved.maxSizeMb.isNotBlank()) add("Размер: ${saved.minSizeMb.ifBlank { "0" }}–${saved.maxSizeMb.ifBlank { "∞" }} МБ")
                                        add(if (saved.sortMode == "newest") "Сначала новые" else "По релевантности")
                                    }.joinToString(" · ")
                                    Text(details, color = PulseMuted, fontSize = 10.sp, maxLines = 2)
                                }
                                IconButton(onClick = { removeSavedSearch(saved) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Удалить сохранённый поиск", tint = PulseMuted)
                                }
                            }
                        }
                    }
                }
                if (recentQueries.isNotEmpty()) {
                    Text("Недавние запросы", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    recentQueries.forEach { recent ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { query = recent }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(18.dp))
                            Text(recent, color = PulseInk, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                            Icon(Icons.Default.NorthWest, contentDescription = "Повторить поиск", tint = PulseMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(recentSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                    TextButton(onClick = {
                        recentQueries = emptyList()
                        searchPrefs.edit().remove("recent_queries").putBoolean("pending_clear_recent_queries", true).apply()
                        searchScope.launch {
                            val cleared = gateway.clearRecentGlobalSearches(session)
                            if (cleared.isSuccess) {
                                searchPrefs.edit().putBoolean("pending_clear_recent_queries", false).apply()
                                recentSearchSyncStatus = "История очищена на всех устройствах"
                            } else {
                                recentSearchSyncStatus = "История очищена здесь; очистка облака будет повторена при следующем входе"
                            }
                        }
                    }) { Text("Очистить историю на всех устройствах") }
                }
            }
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(error.orEmpty(), color = Color(0xFFB3261E), fontSize = 13.sp)
            }
            filtered.isEmpty() && !hasMore -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    if (results.isEmpty()) "Ничего не найдено." else "В этой категории результатов нет.",
                    color = PulseMuted,
                    fontSize = 13.sp
                )
            }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filtered.isEmpty()) {
                    item(key = "empty_page_category") {
                        Text(
                            "В этой странице нет результатов выбранной категории. Можно загрузить следующую.",
                            color = PulseMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)
                        )
                    }
                }
                items(filtered, key = { "${it.type}:${it.id}" }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(item) },
                        shape = RoundedCornerShape(15.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xFFEAF0FF)),
                                contentAlignment = Alignment.Center) {
                                Icon(
                                    when (item.type) {
                                        "message", "chat" -> Icons.Default.Chat
                                        "message_attachment" -> Icons.Default.AttachFile
                                        "social_post" -> Icons.Default.Forum
                                        "channel", "channel_message" -> Icons.Default.Groups
                                        else -> Icons.Default.Person
                                    },
                                    contentDescription = null, tint = PulsePrimary
                                )
                            }
                            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                                Text(item.title, color = PulseInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(item.subtitle, color = PulseMuted, fontSize = 11.sp)
                                if (item.preview.isNotBlank()) Text(item.preview, color = PulseInk,
                                    fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = PulseMuted)
                        }
                    }
                }
                item(key = "search_pagination_footer") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Загружено результатов: ${results.size}", color = PulseMuted, fontSize = 11.sp)
                        if (loadMoreError != null) {
                            Text(loadMoreError.orEmpty(), color = Color(0xFFB3261E), fontSize = 11.sp)
                        }
                        if (hasMore) {
                            TextButton(
                                onClick = { loadMoreResults() },
                                enabled = !loadingMore
                            ) {
                                if (loadingMore) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("Загрузить ещё")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NotificationCenterScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession
) {
    var notifications by remember(session.userId) { mutableStateOf<List<AppNotificationUi>>(emptyList()) }
    var preferences by remember(session.userId) { mutableStateOf<List<NotificationPreferenceUi>>(emptyList()) }
    var showPreferences by remember(session.userId) { mutableStateOf(false) }
    var editingDeliveryPreference by remember(session.userId) { mutableStateOf<NotificationPreferenceUi?>(null) }
    var savingDeliveryPreference by remember(session.userId) { mutableStateOf(false) }
    var quietHours by remember(session.userId) { mutableStateOf(NotificationQuietHoursUi()) }
    var savingQuietHours by remember(session.userId) { mutableStateOf(false) }
    var loadingQuietHours by remember(session.userId) { mutableStateOf(false) }
    var showQuietHoursDetails by remember(session.userId) { mutableStateOf(false) }
    val context = LocalContext.current
    var loading by remember(session.userId) { mutableStateOf(true) }
    var error by remember(session.userId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        loading = true
        val result = gateway.loadNotifications(session)
        notifications = result.value.orEmpty()
        error = result.error
        loading = false
    }

    LaunchedEffect(session.userId) {
        NotificationQuietHours.readCache(context, session.userId)?.let { quietHours = it }
        refresh()
        val prefs = gateway.loadNotificationPreferences(session)
        preferences = prefs.value.orEmpty()
        if (prefs.error != null) error = prefs.error
        loadingQuietHours = true
        val quietResult = gateway.loadNotificationQuietHours(session)
        quietResult.value?.let {
            quietHours = it
            NotificationQuietHours.cache(context, session.userId, it)
        }
        if (quietResult.error != null) error = quietResult.error
        loadingQuietHours = false
    }

    Column(Modifier.fillMaxSize().background(Color.White).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Уведомления", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val unread = notifications.count { !it.isRead }
                Text(if (unread == 0) "Все события просмотрены" else "$unread непрочитанных", color = PulseMuted, fontSize = 12.sp)
            }
            IconButton(onClick = {
                val opening = !showPreferences
                showPreferences = opening
                if (opening) scope.launch {
                    val latestPreferences = gateway.loadNotificationPreferences(session)
                    latestPreferences.value?.let { preferences = it }
                    if (latestPreferences.error != null) error = latestPreferences.error
                    loadingQuietHours = true
                    val latestQuietHours = gateway.loadNotificationQuietHours(session)
                    latestQuietHours.value?.let {
                        quietHours = it
                        NotificationQuietHours.cache(context, session.userId, it)
                    }
                    if (latestQuietHours.error != null) error = latestQuietHours.error
                    loadingQuietHours = false
                }
            }) {
                Icon(Icons.Default.Settings, contentDescription = "Настройки уведомлений")
            }
            TextButton(
                enabled = notifications.any { !it.isRead },
                onClick = {
                    scope.launch {
                        val result = gateway.markAllNotificationsRead(session)
                        if (result.value == true) refresh() else error = result.error
                    }
                }
            ) { Text("Прочитать всё") }
            IconButton(onClick = { scope.launch { refresh() } }) {
                Icon(Icons.Default.Notifications, contentDescription = "Обновить")
            }
        }
        if (showPreferences) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("Какие события показывать", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    val labels = mapOf(
                        "new_message" to ("Новые сообщения" to "Push-уведомления о сообщениях в личных и групповых чатах"),
                        "message_mention" to ("Упоминания в группах" to "Когда участник упоминает вас через @username"),
                        "incoming_call" to ("Входящие звонки" to "Уведомления о входящих аудио- и видеозвонках"),
                        "social_comment" to ("Комментарии" to "Когда кто-то комментирует вашу публикацию"),
                        "social_like" to ("Отметки «Нравится»" to "Реакции на ваши публикации"),
                        "friend_request" to ("Заявки в друзья" to "Новые входящие заявки"),
                        "channel_post" to ("Публикации каналов" to "Новые записи в каналах, на которые вы подписаны")
                    )
                    val categoryOrder = listOf("new_message", "message_mention", "incoming_call", "social_comment", "social_like", "friend_request", "channel_post")
                    preferences.sortedBy { categoryOrder.indexOf(it.eventType).let { index -> if (index < 0) Int.MAX_VALUE else index } }.forEach { preference ->
                        val label = labels[preference.eventType]
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(label?.first ?: preference.eventType, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(label?.second.orEmpty(), color = PulseMuted, fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Switch(
                                    checked = preference.enabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            val result = gateway.setNotificationPreference(session, preference.eventType, enabled)
                                            if (result.value == true) {
                                                preferences = preferences.map { if (it.eventType == preference.eventType) it.copy(enabled = enabled) else it }
                                            } else error = result.error
                                        }
                                    }
                                )
                                TextButton(
                                    onClick = { editingDeliveryPreference = preference },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                ) { Text("Звук · вибрация · важность", fontSize = 10.sp) }
                            }
                        }
                    }
                    Text("Настройки категорий и параметры звука синхронизируются между устройствами. Android также позволяет отдельно переопределить канал уведомлений в системных настройках.", color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        if (showPreferences) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Не беспокоить", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Автоматически скрывать push в выбранные часы", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(
                            checked = quietHours.enabled,
                            enabled = !loadingQuietHours && !savingQuietHours,
                            onCheckedChange = { quietHours = quietHours.copy(enabled = it) }
                        )
                    }
                    TextButton(
                        onClick = { showQuietHoursDetails = !showQuietHoursDetails },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                    ) { Text(if (showQuietHoursDetails) "Свернуть настройки" else "Настроить расписание", fontSize = 11.sp) }
                    if (showQuietHoursDetails) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Начало", color = PulseMuted, fontSize = 10.sp)
                            TextButton(
                                enabled = !savingQuietHours,
                                onClick = {
                                    val parts = quietHours.startTime.split(":")
                                    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 22
                                    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                    TimePickerDialog(context, { _, h, m -> quietHours = quietHours.copy(startTime = "%02d:%02d".format(Locale.ROOT, h, m)) }, hour, minute, true).show()
                                }
                            ) { Text(quietHours.startTime, color = PulsePrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Окончание", color = PulseMuted, fontSize = 10.sp)
                            TextButton(
                                enabled = !savingQuietHours,
                                onClick = {
                                    val parts = quietHours.endTime.split(":")
                                    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
                                    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                    TimePickerDialog(context, { _, h, m -> quietHours = quietHours.copy(endTime = "%02d:%02d".format(Locale.ROOT, h, m)) }, hour, minute, true).show()
                                }
                            ) { Text(quietHours.endTime, color = PulsePrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    Text("Дни недели", color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    val dayOptions = listOf("Пн" to 1, "Вт" to 2, "Ср" to 4, "Чт" to 8, "Пт" to 16, "Сб" to 32, "Вс" to 64)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        dayOptions.forEach { (label, bit) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Checkbox(
                                    checked = (quietHours.daysMask and bit) != 0,
                                    enabled = !savingQuietHours,
                                    onCheckedChange = { checked -> quietHours = quietHours.copy(daysMask = if (checked) quietHours.daysMask or bit else quietHours.daysMask and bit.inv()) }
                                )
                                Text(label, color = PulseMuted, fontSize = 9.sp)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Разрешать входящие звонки", color = PulseInk, fontSize = 12.sp)
                            Text("Звонки не будут заглушаться расписанием", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(checked = quietHours.allowCalls, enabled = !savingQuietHours, onCheckedChange = { quietHours = quietHours.copy(allowCalls = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Разрешать важные уведомления", color = PulseInk, fontSize = 12.sp)
                            Text("Пропускать категории с высокой важностью", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(checked = quietHours.allowHighPriority, enabled = !savingQuietHours, onCheckedChange = { quietHours = quietHours.copy(allowHighPriority = it) })
                    }
                    Text("При сохранении используется часовой пояс этого устройства. Расписание синхронизируется с ним между устройствами и поддерживает переход через полночь.", color = PulseMuted, fontSize = 10.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            enabled = !savingQuietHours && !loadingQuietHours,
                            onClick = {
                                if (quietHours.daysMask == 0) {
                                    error = "Выберите хотя бы один день недели."
                                } else if (quietHours.startTime == quietHours.endTime) {
                                    error = "Время начала и окончания не должно совпадать."
                                } else {
                                    savingQuietHours = true
                                    val updated = quietHours.copy(timeZone = TimeZone.getDefault().id)
                                    quietHours = updated
                                    NotificationQuietHours.cache(context, session.userId, updated)
                                    scope.launch {
                                        val result = gateway.setNotificationQuietHours(session, updated)
                                        if (result.value == true) {
                                            quietHours = updated
                                            error = null
                                        } else {
                                            error = "Настройки сохранены на этом устройстве, но не синхронизированы: ${result.error ?: "ошибка сервера"}"
                                        }
                                        savingQuietHours = false
                                    }
                                }
                            }
                        ) { Text(if (savingQuietHours) "Сохранение…" else "Сохранить расписание") }
                    }
                }
            }
        }
        editingDeliveryPreference?.let { initialPreference ->
            var soundEnabled by remember(initialPreference.eventType) { mutableStateOf(initialPreference.soundEnabled) }
            var vibrationEnabled by remember(initialPreference.eventType) { mutableStateOf(initialPreference.vibrationEnabled) }
            var importance by remember(initialPreference.eventType) { mutableStateOf(initialPreference.importance.coerceIn(1, 3)) }
            val categoryTitle = when (initialPreference.eventType) {
                "new_message" -> "Новые сообщения"
                "message_mention" -> "Упоминания в группах"
                "incoming_call" -> "Входящие звонки"
                "social_comment" -> "Комментарии"
                "social_like" -> "Отметки «Нравится»"
                "friend_request" -> "Заявки в друзья"
                "channel_post" -> "Публикации каналов"
                else -> initialPreference.eventType
            }
            AlertDialog(
                onDismissRequest = { if (!savingDeliveryPreference) editingDeliveryPreference = null },
                title = { Text("Параметры: $categoryTitle") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Звуковой сигнал", modifier = Modifier.weight(1f), color = PulseInk)
                            Checkbox(checked = soundEnabled, onCheckedChange = { soundEnabled = it })
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Вибрация", modifier = Modifier.weight(1f), color = PulseInk)
                            Checkbox(checked = vibrationEnabled, onCheckedChange = { vibrationEnabled = it })
                        }
                        Text("Важность уведомления", color = PulseInk, fontWeight = FontWeight.SemiBold)
                        listOf(1 to "Низкая", 2 to "Обычная", 3 to "Высокая").forEach { (value, label) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { importance = value },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = importance == value, onClick = { importance = value })
                                Text(label, color = PulseInk, fontSize = 13.sp)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !savingDeliveryPreference,
                        onClick = {
                            savingDeliveryPreference = true
                            scope.launch {
                                val result = gateway.setNotificationDeliveryPreference(
                                    session, initialPreference.eventType, soundEnabled, vibrationEnabled, importance
                                )
                                if (result.value == true) {
                                    preferences = preferences.map {
                                        if (it.eventType == initialPreference.eventType) it.copy(
                                            soundEnabled = soundEnabled,
                                            vibrationEnabled = vibrationEnabled,
                                            importance = importance
                                        ) else it
                                    }
                                    editingDeliveryPreference = null
                                } else {
                                    error = result.error
                                }
                                savingDeliveryPreference = false
                            }
                        }
                    ) { Text(if (savingDeliveryPreference) "Сохранение…" else "Сохранить") }
                },
                dismissButton = {
                    TextButton(enabled = !savingDeliveryPreference, onClick = { editingDeliveryPreference = null }) {
                        Text("Отмена")
                    }
                }
            )
        }
        error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp)) }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            notifications.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(42.dp))
                    Text("Пока нет уведомлений", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    Text("Здесь появятся заявки в друзья, упоминания, реакции и события каналов.", color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(notifications, key = { it.id }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = if (item.isRead) Color.White else Color(0xFFEAF1FF))
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(if (item.isRead) Color(0xFFF0F2F7) else Color(0xFFDCE7FF)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when (item.type) {
                                        "social_like" -> Icons.Default.Favorite
                                        "social_comment" -> Icons.Default.ChatBubbleOutline
                                        "friend_request" -> Icons.Default.Person
                                        "channel_post" -> Icons.Default.Groups
                                        "message_mention" -> Icons.Default.AlternateEmail
                                        else -> Icons.Default.Notifications
                                    },
                                    contentDescription = null,
                                    tint = PulsePrimary
                                )
                            }
                            Column(Modifier.weight(1f).padding(start = 11.dp).clickable {
                                if (!item.isRead) scope.launch {
                                    val result = gateway.markNotificationRead(session, item.id)
                                    if (result.value == true) notifications = notifications.map { if (it.id == item.id) it.copy(isRead = true) else it }
                                    else error = result.error
                                }
                            }) {
                                Text(item.title, color = PulseInk, fontWeight = if (item.isRead) FontWeight.Medium else FontWeight.Bold, fontSize = 13.sp)
                                if (item.body.isNotBlank()) Text(item.body, color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                                Text(item.createdAt.replace("T", " ").take(16), color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
                            }
                            if (!item.isRead) {
                                Box(Modifier.padding(end = 4.dp).size(7.dp).clip(CircleShape).background(PulsePrimary))
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val result = gateway.deleteNotification(session, item.id)
                                    if (result.value == true) notifications = notifications.filterNot { it.id == item.id }
                                    else error = result.error
                                }
                            }) { Icon(Icons.Default.Close, contentDescription = "Удалить уведомление", tint = PulseMuted) }
                        }
                    }
                }
            }
        }
    }
}
