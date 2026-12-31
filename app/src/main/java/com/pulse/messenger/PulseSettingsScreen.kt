package com.pulse.messenger

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import org.json.JSONArray
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.cloud.AuthSessionUi

private val PulseSettingsBg = Color.White
private val PulseSettingsCard = Color(0xFFF4F6F8)
private val PulseSettingsText = PulseInk
private val PulseSettingsMuted = PulseMuted
private val PulseSettingsAccent = PulsePrimary
private val PulseSettingsLine = PulseLine
private val PulseSettingsAccentSoft = Color(0xFFE7F4FC)

/** Preferences and controls that belong to Pulse. */
data class PulseSettings(
    val showChatSearch: Boolean = true,
    val showChatFilters: Boolean = true,
    val hideAllChatsTab: Boolean = false,
    val folderHeaderStyle: String = "Только названия",
    val folderUnreadCounter: String = "Все чаты",
    val showChatAvatars: Boolean = true,
    val centerChatTitle: Boolean = false,
    val hideProfileStatus: Boolean = false,
    val hideStories: Boolean = false,
    val hideNewChatButton: Boolean = false,
    val showMiniAvatars: Boolean = true,
    val avatarRounding: Int = 100,
    val forceSnow: Boolean = false,
    val chatHeaderText: String = "Pulse",
    val systemFonts: Boolean = true,
    val systemEmoji: Boolean = false,
    val materialDesign3: Boolean = true,
    val stickyAvatarAnimation: Boolean = true,
    val perChatThemes: Boolean = true,
    val showTranslateButton: Boolean = true,
    val translateWholeChat: Boolean = false,
    val translationService: String = "Pulse",
    val targetLanguage: String = "Русский",
    val disableNumberRounding: Boolean = false,
    val showTimeSeconds: Boolean = false,
    val inAppVibration: Boolean = true,
    val disableNotificationDelay: Boolean = false,
    val zalgoFilter: Boolean = true,
    val loadingAcceleration: Int = 1,
    val sendAcceleration: Boolean = true,
    val storageFolder: String = "Pulse",
    val relativeOnlineTime: Boolean = false,
    val hidePhoneNumber: Boolean = false,
    val showIds: Boolean = false,
    val hideArchiveFromList: Boolean = false,
    val openArchiveOnPull: Boolean = false,
    val disableBackGesture: Boolean = true,
    val stickerSize: Int = 12,
    val stickerTime: Boolean = true,
    val stickerReplies: Boolean = true,
    val stickerShape: String = "Закруглённая",
    val bottomChatButton: String = "Обсудить",
    val widePosts: Boolean = true,
    val aiFunctions: Boolean = true,
    val quickAdminActions: Boolean = true,
    val quickSwipeNavigation: Boolean = true,
    val hideWelcomeSticker: Boolean = false,
    val hideKeyboardOnScroll: Boolean = true,
    val commaAfterMention: Boolean = true,
    val hideSendAsButton: Boolean = false,
    val removeMessageTail: Boolean = true,
    val replaceKxIcon: Boolean = true,
    val showOnlineIndicator: Boolean = false,
    val showForwardCount: Boolean = false,
    val hideSideShareButton: Boolean = true,
    val pollResultsBeforeVote: Boolean = false,
    val groupMessageMenu: Boolean = true,
    val menuCopyPhoto: Boolean = true,
    val menuSave: Boolean = false,
    val menuRepeat: Boolean = false,
    val menuClear: Boolean = true,
    val menuHistory: Boolean = false,
    val menuPin: Boolean = true,
    val menuDetails: Boolean = false,
    val voiceRecognitionLanguage: String = "Русский",
    val cameraType: String = "Встроенная",
    val videoCamera: String = "Фронтальная",
    val rememberLastCamera: Boolean = false,
    val zoomControl: Boolean = true,
    val staticZoom: Boolean = false,
    val sendHdPhotos: Boolean = true,
    val hideCameraTile: Boolean = false,
    val rewindSeconds: Int = 10,
    val preferOriginalVideo: Boolean = false,
    val pictureInPicture: Boolean = false,
    val volumeButtonsControlSound: Boolean = false,
    val autoPause: Boolean = true,
    val aiChatEnabled: Boolean = true,
    // Optional local preferences for Pulse functionality.
    val ghostModeEnabled: Boolean = false,
    val ghostDontReadMessages: Boolean = true,
    val ghostDontReadStories: Boolean = true,
    val ghostDontSendOnline: Boolean = true,
    val ghostDontSendTyping: Boolean = true,
    val ghostAutomaticOffline: Boolean = true,
    val ghostReadOnActions: Boolean = false,
    val ghostUseDelay: Boolean = false,
    val ghostDelaySeconds: Int = 12,
    val ghostSendWithoutSound: String = "Никогда",
    val ghostSuggestForStories: Boolean = true,
    val spySaveDeletedMessages: Boolean = true,
    val spySaveEditHistory: Boolean = true,
    val spySaveAttachments: Boolean = true,
    val spyAttachmentFolder: String = "Вложения Pulse",
    val spyAttachmentQuota: Int = 5,
    val spySaveReadDate: Boolean = true,
    val spySaveLastOnline: Boolean = true,
    val spyExcludedChats: String = "",
    val filtersEnabled: Boolean = false,
    val filterKeywords: String = "",
    val filterUseRegex: Boolean = false,
    val filterHideBlockedSenders: Boolean = false,
    val semiTransparentDeleted: Boolean = true,
    val deletedMarkerColor: String = "#F44336",
    val glassMessageMenu: Boolean = true,
    val forceBlur: Boolean = false,
    val glassEdgeStyle: String = "Блики",
    val sectionHeaderSpacing: Int = 20,
    val separateSectionHeaders: Boolean = true,
    val sectionDividerStyle: String = "Линия",
    val runInBackground: Boolean = true,
    val localPremiumBadge: Boolean = false,
    val hideSponsoredCards: Boolean = false,
    val showGhostStatusInChatList: Boolean = true,
    // Chat behaviour and media controls
    val sendByEnter: Boolean = false,
    val chatMessageTextSize: Int = 16,
    val chatBubbleRadius: Int = 17,
    val chatListStyle: String = "Трёхстрочный",
    val mediaSwipeNavigation: Boolean = true,
    val raiseToListen: Boolean = true,
    val raiseToRecord: Boolean = false,
    val pauseMusicDuringVoiceRecording: Boolean = false,
    val pauseMusicOnMediaStart: Boolean = false,
    val microphoneMode: String = "Системный",
    val directShareEnabled: Boolean = true,
    val showAdultMedia: Boolean = true,
    val distanceUnit: String = "Автоматически",
    // Data / memory
    val autoDownloadMobile: Boolean = false,
    val autoDownloadWifi: Boolean = true,
    val autoDownloadRoaming: Boolean = false,
    val saveGalleryPersonal: Boolean = false,
    val saveGalleryGroups: Boolean = false,
    val saveGalleryChannels: Boolean = false,
    val streamAudioVideo: Boolean = true,
    val streamMkvVideos: Boolean = false,
    val streamAllVideos: Boolean = true,
    // Energy / accessibility
    val energySaverEnabled: Boolean = false,
    val energySaverThreshold: Int = 10,
    val stickerAnimationsEnabled: Boolean = true,
    val emojiAnimationsEnabled: Boolean = true,
    val chatAnimationsEnabled: Boolean = true,
    val callAnimationsEnabled: Boolean = true,
    val autoPlayVideos: Boolean = true,
    val autoPlayGifs: Boolean = true,
    val particleEffectsEnabled: Boolean = true,
    val smoothTransitionsEnabled: Boolean = true,
    // Notification display preferences (the server-side event preferences remain authoritative)
    val notificationsAllAccounts: Boolean = true,
    val notifyPersonalChats: Boolean = true,
    val notifyGroups: Boolean = true,
    val notifyChannels: Boolean = true,
    val notifyStories: Boolean = false,
    val notifyReactions: Boolean = true,
    val notificationSound: Boolean = true,
    val notificationVibration: Boolean = true,
    val notificationTextPreview: Boolean = true,
    val notificationChatSounds: Boolean = true,
    val notificationPopups: Boolean = true,
    val eventContactJoined: Boolean = false,
    val eventPinnedMessage: Boolean = true,
    val backgroundConnectionEnabled: Boolean = true,
    val restartForNotifications: Boolean = true,
    val repeatNotificationDelay: String = "1 час",
    // Language preference (the app currently ships Russian UI strings only)
    val interfaceLanguage: String = "Русский"
)

object PulseSettingsStore {
    private const val PREFS = "pulse_settings_v2"
    private const val LEGACY_PREFS = "pulse_ayu_settings_v1"
    private const val KEY = "settings_json"

    fun load(context: Context): PulseSettings {
        val json = runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY, null) ?: legacy.getString(KEY, "{}") ?: "{}"
            JSONObject(raw)
        }.getOrElse { JSONObject() }
        val defaults = PulseSettings()
        fun bool(name: String, default: Boolean) = json.optBoolean(name, default)
        fun int(name: String, default: Int) = json.optInt(name, default)
        fun string(name: String, default: String) = json.optString(name, default).takeIf { it.isNotBlank() } ?: default
        return defaults.copy(
            showChatSearch = bool("showChatSearch", defaults.showChatSearch),
            showChatFilters = bool("showChatFilters", defaults.showChatFilters),
            hideAllChatsTab = bool("hideAllChatsTab", defaults.hideAllChatsTab),
            folderHeaderStyle = string("folderHeaderStyle", defaults.folderHeaderStyle),
            folderUnreadCounter = string("folderUnreadCounter", defaults.folderUnreadCounter),
            showChatAvatars = bool("showChatAvatars", defaults.showChatAvatars),
            centerChatTitle = bool("centerChatTitle", defaults.centerChatTitle),
            hideProfileStatus = bool("hideProfileStatus", defaults.hideProfileStatus),
            hideStories = bool("hideStories", defaults.hideStories),
            hideNewChatButton = bool("hideNewChatButton", defaults.hideNewChatButton),
            showMiniAvatars = bool("showMiniAvatars", defaults.showMiniAvatars),
            avatarRounding = int("avatarRounding", defaults.avatarRounding).coerceIn(0, 100),
            forceSnow = bool("forceSnow", defaults.forceSnow),
            chatHeaderText = string("chatHeaderText", defaults.chatHeaderText),
            systemFonts = bool("systemFonts", defaults.systemFonts),
            systemEmoji = bool("systemEmoji", defaults.systemEmoji),
            materialDesign3 = bool("materialDesign3", defaults.materialDesign3),
            stickyAvatarAnimation = bool("stickyAvatarAnimation", defaults.stickyAvatarAnimation),
            perChatThemes = bool("perChatThemes", defaults.perChatThemes),
            showTranslateButton = bool("showTranslateButton", defaults.showTranslateButton),
            translateWholeChat = bool("translateWholeChat", defaults.translateWholeChat),
            translationService = string("translationService", defaults.translationService),
            targetLanguage = string("targetLanguage", defaults.targetLanguage),
            disableNumberRounding = bool("disableNumberRounding", defaults.disableNumberRounding),
            showTimeSeconds = bool("showTimeSeconds", defaults.showTimeSeconds),
            inAppVibration = bool("inAppVibration", defaults.inAppVibration),
            disableNotificationDelay = bool("disableNotificationDelay", defaults.disableNotificationDelay),
            zalgoFilter = bool("zalgoFilter", defaults.zalgoFilter),
            loadingAcceleration = int("loadingAcceleration", defaults.loadingAcceleration).coerceIn(0, 2),
            sendAcceleration = bool("sendAcceleration", defaults.sendAcceleration),
            storageFolder = string("storageFolder", defaults.storageFolder),
            relativeOnlineTime = bool("relativeOnlineTime", defaults.relativeOnlineTime),
            hidePhoneNumber = bool("hidePhoneNumber", defaults.hidePhoneNumber),
            showIds = bool("showIds", defaults.showIds),
            hideArchiveFromList = bool("hideArchiveFromList", defaults.hideArchiveFromList),
            openArchiveOnPull = bool("openArchiveOnPull", defaults.openArchiveOnPull),
            disableBackGesture = bool("disableBackGesture", defaults.disableBackGesture),
            stickerSize = int("stickerSize", defaults.stickerSize).coerceIn(6, 24),
            stickerTime = bool("stickerTime", defaults.stickerTime),
            stickerReplies = bool("stickerReplies", defaults.stickerReplies),
            stickerShape = string("stickerShape", defaults.stickerShape),
            bottomChatButton = string("bottomChatButton", defaults.bottomChatButton),
            widePosts = bool("widePosts", defaults.widePosts),
            aiFunctions = bool("aiFunctions", defaults.aiFunctions),
            quickAdminActions = bool("quickAdminActions", defaults.quickAdminActions),
            quickSwipeNavigation = bool("quickSwipeNavigation", defaults.quickSwipeNavigation),
            hideWelcomeSticker = bool("hideWelcomeSticker", defaults.hideWelcomeSticker),
            hideKeyboardOnScroll = bool("hideKeyboardOnScroll", defaults.hideKeyboardOnScroll),
            commaAfterMention = bool("commaAfterMention", defaults.commaAfterMention),
            hideSendAsButton = bool("hideSendAsButton", defaults.hideSendAsButton),
            removeMessageTail = bool("removeMessageTail", defaults.removeMessageTail),
            replaceKxIcon = bool("replaceKxIcon", defaults.replaceKxIcon),
            showOnlineIndicator = bool("showOnlineIndicator", defaults.showOnlineIndicator),
            showForwardCount = bool("showForwardCount", defaults.showForwardCount),
            hideSideShareButton = bool("hideSideShareButton", defaults.hideSideShareButton),
            pollResultsBeforeVote = bool("pollResultsBeforeVote", defaults.pollResultsBeforeVote),
            groupMessageMenu = bool("groupMessageMenu", defaults.groupMessageMenu),
            menuCopyPhoto = bool("menuCopyPhoto", defaults.menuCopyPhoto),
            menuSave = bool("menuSave", defaults.menuSave),
            menuRepeat = bool("menuRepeat", defaults.menuRepeat),
            menuClear = bool("menuClear", defaults.menuClear),
            menuHistory = bool("menuHistory", defaults.menuHistory),
            menuPin = bool("menuPin", defaults.menuPin),
            menuDetails = bool("menuDetails", defaults.menuDetails),
            voiceRecognitionLanguage = string("voiceRecognitionLanguage", defaults.voiceRecognitionLanguage),
            cameraType = string("cameraType", defaults.cameraType),
            videoCamera = string("videoCamera", defaults.videoCamera),
            rememberLastCamera = bool("rememberLastCamera", defaults.rememberLastCamera),
            zoomControl = bool("zoomControl", defaults.zoomControl),
            staticZoom = bool("staticZoom", defaults.staticZoom),
            sendHdPhotos = bool("sendHdPhotos", defaults.sendHdPhotos),
            hideCameraTile = bool("hideCameraTile", defaults.hideCameraTile),
            rewindSeconds = int("rewindSeconds", defaults.rewindSeconds).coerceIn(5, 60),
            preferOriginalVideo = bool("preferOriginalVideo", defaults.preferOriginalVideo),
            pictureInPicture = bool("pictureInPicture", defaults.pictureInPicture),
            volumeButtonsControlSound = bool("volumeButtonsControlSound", defaults.volumeButtonsControlSound),
            autoPause = bool("autoPause", defaults.autoPause),
            aiChatEnabled = bool("aiChatEnabled", defaults.aiChatEnabled),
            ghostModeEnabled = bool("ghostModeEnabled", defaults.ghostModeEnabled),
            ghostDontReadMessages = bool("ghostDontReadMessages", defaults.ghostDontReadMessages),
            ghostDontReadStories = bool("ghostDontReadStories", defaults.ghostDontReadStories),
            ghostDontSendOnline = bool("ghostDontSendOnline", defaults.ghostDontSendOnline),
            ghostDontSendTyping = bool("ghostDontSendTyping", defaults.ghostDontSendTyping),
            ghostAutomaticOffline = bool("ghostAutomaticOffline", defaults.ghostAutomaticOffline),
            ghostReadOnActions = bool("ghostReadOnActions", defaults.ghostReadOnActions),
            ghostUseDelay = bool("ghostUseDelay", defaults.ghostUseDelay),
            ghostDelaySeconds = int("ghostDelaySeconds", defaults.ghostDelaySeconds).coerceIn(1, 120),
            ghostSendWithoutSound = string("ghostSendWithoutSound", defaults.ghostSendWithoutSound),
            ghostSuggestForStories = bool("ghostSuggestForStories", defaults.ghostSuggestForStories),
            spySaveDeletedMessages = bool("spySaveDeletedMessages", defaults.spySaveDeletedMessages),
            spySaveEditHistory = bool("spySaveEditHistory", defaults.spySaveEditHistory),
            spySaveAttachments = bool("spySaveAttachments", defaults.spySaveAttachments),
            spyAttachmentFolder = string("spyAttachmentFolder", defaults.spyAttachmentFolder),
            spyAttachmentQuota = int("spyAttachmentQuota", defaults.spyAttachmentQuota).coerceIn(0, 5),
            spySaveReadDate = bool("spySaveReadDate", defaults.spySaveReadDate),
            spySaveLastOnline = bool("spySaveLastOnline", defaults.spySaveLastOnline),
            spyExcludedChats = json.optString("spyExcludedChats", defaults.spyExcludedChats),
            filtersEnabled = bool("filtersEnabled", defaults.filtersEnabled),
            filterKeywords = json.optString("filterKeywords", defaults.filterKeywords),
            filterUseRegex = bool("filterUseRegex", defaults.filterUseRegex),
            filterHideBlockedSenders = bool("filterHideBlockedSenders", defaults.filterHideBlockedSenders),
            semiTransparentDeleted = bool("semiTransparentDeleted", defaults.semiTransparentDeleted),
            deletedMarkerColor = string("deletedMarkerColor", defaults.deletedMarkerColor),
            glassMessageMenu = bool("glassMessageMenu", defaults.glassMessageMenu),
            forceBlur = bool("forceBlur", defaults.forceBlur),
            glassEdgeStyle = string("glassEdgeStyle", defaults.glassEdgeStyle),
            sectionHeaderSpacing = int("sectionHeaderSpacing", defaults.sectionHeaderSpacing).coerceIn(0, 40),
            separateSectionHeaders = bool("separateSectionHeaders", defaults.separateSectionHeaders),
            sectionDividerStyle = string("sectionDividerStyle", defaults.sectionDividerStyle),
            runInBackground = bool("runInBackground", defaults.runInBackground),
            localPremiumBadge = bool("localPremiumBadge", defaults.localPremiumBadge),
            hideSponsoredCards = bool("hideSponsoredCards", defaults.hideSponsoredCards),
            showGhostStatusInChatList = bool("showGhostStatusInChatList", defaults.showGhostStatusInChatList),
            sendByEnter = bool("sendByEnter", defaults.sendByEnter),
            chatMessageTextSize = int("chatMessageTextSize", defaults.chatMessageTextSize).coerceIn(12, 22),
            chatBubbleRadius = int("chatBubbleRadius", defaults.chatBubbleRadius).coerceIn(0, 24),
            chatListStyle = string("chatListStyle", defaults.chatListStyle),
            mediaSwipeNavigation = bool("mediaSwipeNavigation", defaults.mediaSwipeNavigation),
            raiseToListen = bool("raiseToListen", defaults.raiseToListen),
            raiseToRecord = bool("raiseToRecord", defaults.raiseToRecord),
            pauseMusicDuringVoiceRecording = bool("pauseMusicDuringVoiceRecording", defaults.pauseMusicDuringVoiceRecording),
            pauseMusicOnMediaStart = bool("pauseMusicOnMediaStart", defaults.pauseMusicOnMediaStart),
            microphoneMode = string("microphoneMode", defaults.microphoneMode),
            directShareEnabled = bool("directShareEnabled", defaults.directShareEnabled),
            showAdultMedia = bool("showAdultMedia", defaults.showAdultMedia),
            distanceUnit = string("distanceUnit", defaults.distanceUnit),
            autoDownloadMobile = bool("autoDownloadMobile", defaults.autoDownloadMobile),
            autoDownloadWifi = bool("autoDownloadWifi", defaults.autoDownloadWifi),
            autoDownloadRoaming = bool("autoDownloadRoaming", defaults.autoDownloadRoaming),
            saveGalleryPersonal = bool("saveGalleryPersonal", defaults.saveGalleryPersonal),
            saveGalleryGroups = bool("saveGalleryGroups", defaults.saveGalleryGroups),
            saveGalleryChannels = bool("saveGalleryChannels", defaults.saveGalleryChannels),
            streamAudioVideo = bool("streamAudioVideo", defaults.streamAudioVideo),
            streamMkvVideos = bool("streamMkvVideos", defaults.streamMkvVideos),
            streamAllVideos = bool("streamAllVideos", defaults.streamAllVideos),
            energySaverEnabled = bool("energySaverEnabled", defaults.energySaverEnabled),
            energySaverThreshold = int("energySaverThreshold", defaults.energySaverThreshold).coerceIn(5, 50),
            stickerAnimationsEnabled = bool("stickerAnimationsEnabled", defaults.stickerAnimationsEnabled),
            emojiAnimationsEnabled = bool("emojiAnimationsEnabled", defaults.emojiAnimationsEnabled),
            chatAnimationsEnabled = bool("chatAnimationsEnabled", defaults.chatAnimationsEnabled),
            callAnimationsEnabled = bool("callAnimationsEnabled", defaults.callAnimationsEnabled),
            autoPlayVideos = bool("autoPlayVideos", defaults.autoPlayVideos),
            autoPlayGifs = bool("autoPlayGifs", defaults.autoPlayGifs),
            particleEffectsEnabled = bool("particleEffectsEnabled", defaults.particleEffectsEnabled),
            smoothTransitionsEnabled = bool("smoothTransitionsEnabled", defaults.smoothTransitionsEnabled),
            notificationsAllAccounts = bool("notificationsAllAccounts", defaults.notificationsAllAccounts),
            notifyPersonalChats = bool("notifyPersonalChats", defaults.notifyPersonalChats),
            notifyGroups = bool("notifyGroups", defaults.notifyGroups),
            notifyChannels = bool("notifyChannels", defaults.notifyChannels),
            notifyStories = bool("notifyStories", defaults.notifyStories),
            notifyReactions = bool("notifyReactions", defaults.notifyReactions),
            notificationSound = bool("notificationSound", defaults.notificationSound),
            notificationVibration = bool("notificationVibration", defaults.notificationVibration),
            notificationTextPreview = bool("notificationTextPreview", defaults.notificationTextPreview),
            notificationChatSounds = bool("notificationChatSounds", defaults.notificationChatSounds),
            notificationPopups = bool("notificationPopups", defaults.notificationPopups),
            eventContactJoined = bool("eventContactJoined", defaults.eventContactJoined),
            eventPinnedMessage = bool("eventPinnedMessage", defaults.eventPinnedMessage),
            backgroundConnectionEnabled = bool("backgroundConnectionEnabled", defaults.backgroundConnectionEnabled),
            restartForNotifications = bool("restartForNotifications", defaults.restartForNotifications),
            repeatNotificationDelay = string("repeatNotificationDelay", defaults.repeatNotificationDelay),
            interfaceLanguage = string("interfaceLanguage", defaults.interfaceLanguage)
        )
    }

    fun save(context: Context, value: PulseSettings) {
        val json = JSONObject().apply {
            put("showChatSearch", value.showChatSearch); put("showChatFilters", value.showChatFilters)
            put("hideAllChatsTab", value.hideAllChatsTab); put("folderHeaderStyle", value.folderHeaderStyle)
            put("folderUnreadCounter", value.folderUnreadCounter); put("showChatAvatars", value.showChatAvatars)
            put("centerChatTitle", value.centerChatTitle); put("hideProfileStatus", value.hideProfileStatus)
            put("hideStories", value.hideStories); put("hideNewChatButton", value.hideNewChatButton)
            put("showMiniAvatars", value.showMiniAvatars); put("avatarRounding", value.avatarRounding)
            put("forceSnow", value.forceSnow); put("chatHeaderText", value.chatHeaderText)
            put("systemFonts", value.systemFonts); put("systemEmoji", value.systemEmoji)
            put("materialDesign3", value.materialDesign3); put("stickyAvatarAnimation", value.stickyAvatarAnimation)
            put("perChatThemes", value.perChatThemes); put("showTranslateButton", value.showTranslateButton)
            put("translateWholeChat", value.translateWholeChat); put("translationService", value.translationService)
            put("targetLanguage", value.targetLanguage); put("disableNumberRounding", value.disableNumberRounding)
            put("showTimeSeconds", value.showTimeSeconds); put("inAppVibration", value.inAppVibration)
            put("disableNotificationDelay", value.disableNotificationDelay); put("zalgoFilter", value.zalgoFilter)
            put("loadingAcceleration", value.loadingAcceleration); put("sendAcceleration", value.sendAcceleration)
            put("storageFolder", value.storageFolder); put("relativeOnlineTime", value.relativeOnlineTime)
            put("hidePhoneNumber", value.hidePhoneNumber); put("showIds", value.showIds)
            put("hideArchiveFromList", value.hideArchiveFromList); put("openArchiveOnPull", value.openArchiveOnPull)
            put("disableBackGesture", value.disableBackGesture); put("stickerSize", value.stickerSize)
            put("stickerTime", value.stickerTime); put("stickerReplies", value.stickerReplies)
            put("stickerShape", value.stickerShape); put("bottomChatButton", value.bottomChatButton)
            put("widePosts", value.widePosts); put("aiFunctions", value.aiFunctions)
            put("quickAdminActions", value.quickAdminActions); put("quickSwipeNavigation", value.quickSwipeNavigation)
            put("hideWelcomeSticker", value.hideWelcomeSticker); put("hideKeyboardOnScroll", value.hideKeyboardOnScroll)
            put("commaAfterMention", value.commaAfterMention); put("hideSendAsButton", value.hideSendAsButton)
            put("removeMessageTail", value.removeMessageTail); put("replaceKxIcon", value.replaceKxIcon)
            put("showOnlineIndicator", value.showOnlineIndicator); put("showForwardCount", value.showForwardCount)
            put("hideSideShareButton", value.hideSideShareButton); put("pollResultsBeforeVote", value.pollResultsBeforeVote)
            put("groupMessageMenu", value.groupMessageMenu); put("menuCopyPhoto", value.menuCopyPhoto)
            put("menuSave", value.menuSave); put("menuRepeat", value.menuRepeat)
            put("menuClear", value.menuClear); put("menuHistory", value.menuHistory)
            put("menuPin", value.menuPin); put("menuDetails", value.menuDetails)
            put("voiceRecognitionLanguage", value.voiceRecognitionLanguage); put("cameraType", value.cameraType)
            put("videoCamera", value.videoCamera); put("rememberLastCamera", value.rememberLastCamera)
            put("zoomControl", value.zoomControl); put("staticZoom", value.staticZoom)
            put("sendHdPhotos", value.sendHdPhotos); put("hideCameraTile", value.hideCameraTile)
            put("rewindSeconds", value.rewindSeconds); put("preferOriginalVideo", value.preferOriginalVideo)
            put("pictureInPicture", value.pictureInPicture); put("volumeButtonsControlSound", value.volumeButtonsControlSound)
            put("autoPause", value.autoPause); put("aiChatEnabled", value.aiChatEnabled)
            put("ghostModeEnabled", value.ghostModeEnabled); put("ghostDontReadMessages", value.ghostDontReadMessages)
            put("ghostDontReadStories", value.ghostDontReadStories); put("ghostDontSendOnline", value.ghostDontSendOnline)
            put("ghostDontSendTyping", value.ghostDontSendTyping); put("ghostAutomaticOffline", value.ghostAutomaticOffline)
            put("ghostReadOnActions", value.ghostReadOnActions); put("ghostUseDelay", value.ghostUseDelay)
            put("ghostDelaySeconds", value.ghostDelaySeconds); put("ghostSendWithoutSound", value.ghostSendWithoutSound)
            put("ghostSuggestForStories", value.ghostSuggestForStories); put("spySaveDeletedMessages", value.spySaveDeletedMessages)
            put("spySaveEditHistory", value.spySaveEditHistory); put("spySaveAttachments", value.spySaveAttachments)
            put("spyAttachmentFolder", value.spyAttachmentFolder); put("spyAttachmentQuota", value.spyAttachmentQuota)
            put("spySaveReadDate", value.spySaveReadDate); put("spySaveLastOnline", value.spySaveLastOnline)
            put("spyExcludedChats", value.spyExcludedChats); put("filtersEnabled", value.filtersEnabled)
            put("filterKeywords", value.filterKeywords); put("filterUseRegex", value.filterUseRegex)
            put("filterHideBlockedSenders", value.filterHideBlockedSenders)
            put("semiTransparentDeleted", value.semiTransparentDeleted); put("deletedMarkerColor", value.deletedMarkerColor)
            put("glassMessageMenu", value.glassMessageMenu); put("forceBlur", value.forceBlur)
            put("glassEdgeStyle", value.glassEdgeStyle); put("sectionHeaderSpacing", value.sectionHeaderSpacing)
            put("separateSectionHeaders", value.separateSectionHeaders); put("sectionDividerStyle", value.sectionDividerStyle)
            put("runInBackground", value.runInBackground); put("localPremiumBadge", value.localPremiumBadge)
            put("hideSponsoredCards", value.hideSponsoredCards); put("showGhostStatusInChatList", value.showGhostStatusInChatList)
            put("sendByEnter", value.sendByEnter); put("chatMessageTextSize", value.chatMessageTextSize)
            put("chatBubbleRadius", value.chatBubbleRadius); put("chatListStyle", value.chatListStyle)
            put("mediaSwipeNavigation", value.mediaSwipeNavigation); put("raiseToListen", value.raiseToListen)
            put("raiseToRecord", value.raiseToRecord); put("pauseMusicDuringVoiceRecording", value.pauseMusicDuringVoiceRecording)
            put("pauseMusicOnMediaStart", value.pauseMusicOnMediaStart); put("microphoneMode", value.microphoneMode)
            put("directShareEnabled", value.directShareEnabled); put("showAdultMedia", value.showAdultMedia)
            put("distanceUnit", value.distanceUnit); put("autoDownloadMobile", value.autoDownloadMobile)
            put("autoDownloadWifi", value.autoDownloadWifi); put("autoDownloadRoaming", value.autoDownloadRoaming)
            put("saveGalleryPersonal", value.saveGalleryPersonal); put("saveGalleryGroups", value.saveGalleryGroups)
            put("saveGalleryChannels", value.saveGalleryChannels); put("streamAudioVideo", value.streamAudioVideo)
            put("streamMkvVideos", value.streamMkvVideos); put("streamAllVideos", value.streamAllVideos)
            put("energySaverEnabled", value.energySaverEnabled); put("energySaverThreshold", value.energySaverThreshold)
            put("stickerAnimationsEnabled", value.stickerAnimationsEnabled); put("emojiAnimationsEnabled", value.emojiAnimationsEnabled)
            put("chatAnimationsEnabled", value.chatAnimationsEnabled); put("callAnimationsEnabled", value.callAnimationsEnabled)
            put("autoPlayVideos", value.autoPlayVideos); put("autoPlayGifs", value.autoPlayGifs)
            put("particleEffectsEnabled", value.particleEffectsEnabled); put("smoothTransitionsEnabled", value.smoothTransitionsEnabled)
            put("notificationsAllAccounts", value.notificationsAllAccounts); put("notifyPersonalChats", value.notifyPersonalChats)
            put("notifyGroups", value.notifyGroups); put("notifyChannels", value.notifyChannels)
            put("notifyStories", value.notifyStories); put("notifyReactions", value.notifyReactions)
            put("notificationSound", value.notificationSound); put("notificationVibration", value.notificationVibration)
            put("notificationTextPreview", value.notificationTextPreview); put("notificationChatSounds", value.notificationChatSounds)
            put("notificationPopups", value.notificationPopups); put("eventContactJoined", value.eventContactJoined)
            put("eventPinnedMessage", value.eventPinnedMessage); put("backgroundConnectionEnabled", value.backgroundConnectionEnabled)
            put("restartForNotifications", value.restartForNotifications); put("repeatNotificationDelay", value.repeatNotificationDelay)
            put("interfaceLanguage", value.interfaceLanguage)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json.toString()).apply()
    }
}

@Composable
internal fun PulseSettingsScreen(
    settings: PulseSettings,
    onSettingsChange: (PulseSettings) -> Unit,
    onBack: () -> Unit,
    chats: List<ChatUi> = emptyList(),
    onUpdateChatFolder: (ChatUi, String?) -> Unit = { _, _ -> },
    authSessions: List<AuthSessionUi> = emptyList(),
    authSessionsError: String? = null,
    authSessionsBusy: Boolean = false,
    onRefreshAuthSessions: () -> Unit = {},
    onRevokeOtherAuthSessions: () -> Unit = {},
    onRevokeAuthSession: (String) -> Unit = {},
    mediaCacheUsageBytes: Long = 0L,
    mediaCacheQuotaMb: Int = 200,
    onMediaCacheQuotaChange: (Int) -> Unit = {},
    autoDownloadEnabled: Boolean = false,
    onAutoDownloadChange: (Boolean) -> Unit = {},
    onClearMediaCache: () -> Unit = {},
    notificationsEnabled: Boolean = true,
    onNotificationsChanged: (Boolean) -> Unit = {},
    onOpenNotificationCenter: () -> Unit = {},
    accountControlsEnabled: Boolean = true,
    showOnlineStatus: Boolean = true,
    showLastSeen: Boolean = true,
    onPrivacyChanged: (Boolean, Boolean) -> Unit = { _, _ -> },
    onOpenProfileSecurity: () -> Unit = {}
) {
    BackHandler(enabled = true, onBack = onBack)

    Column(Modifier.fillMaxSize().background(PulseSettingsBg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 18.dp, top = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(PulseSettingsCard).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseSettingsText)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Настройки Pulse", color = PulseSettingsText, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("Все параметры приложения в одном месте", color = PulseSettingsMuted, fontSize = 11.sp)
            }
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(PulseSettingsAccentSoft).padding(16.dp)
            ) {
                Text("Pulse", color = PulseSettingsAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Оформление, сообщения, приватность и хранилище", color = PulseSettingsText, fontSize = 13.sp)
                Text("Изменения применяются сразу. Параметры интерфейса сохраняются на этом устройстве.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }

            PulseSettingsSection("Аккаунт и уведомления") {
                PulseSettingsToggle(
                    "Push-уведомления",
                    notificationsEnabled,
                    onNotificationsChanged,
                    if (accountControlsEnabled) "Главный переключатель синхронизируется с настройками аккаунта Pulse."
                    else "Войдите в облачный аккаунт, чтобы включить push-уведомления.",
                    enabled = accountControlsEnabled
                )
                PulseSettingsActionRow(
                    "Дополнительные уведомления",
                    "Переход к настройке событий и уведомлений по чатам",
                    enabled = accountControlsEnabled,
                    onClick = onOpenNotificationCenter
                )
            }

            PulseGhostSettings(settings, onSettingsChange)

            PulseLocalHistorySettings(settings, onSettingsChange)
            PulseMessageFiltersSettings(settings, onSettingsChange)
            PulseCustomizationSettings(settings, onSettingsChange)
            PulseAppearanceSettings(settings, onSettingsChange)
            PulseChatSettings(settings, onSettingsChange)
            PulseEnergySettings(settings, onSettingsChange)
            PulseDataMemorySettings(
                settings,
                onSettingsChange,
                mediaCacheUsageBytes,
                mediaCacheQuotaMb,
                onMediaCacheQuotaChange,
                autoDownloadEnabled,
                onAutoDownloadChange,
                onClearMediaCache
            )
            PulseDeviceSessionsSettings(
                authSessions,
                authSessionsError,
                authSessionsBusy,
                onRefreshAuthSessions,
                onRevokeOtherAuthSessions,
                onRevokeAuthSession,
                accountControlsEnabled
            )
            PulsePrivacySettings(showOnlineStatus, showLastSeen, onPrivacyChanged, onOpenProfileSecurity, accountControlsEnabled)
            PulseChatFoldersSettings(chats, onUpdateChatFolder)

            Text(
                "Pulse Messenger · настройки хранятся локально или синхронизируются с аккаунтом, если для функции используется сервер.",
                color = PulseSettingsMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 16.dp)
            )
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun PulseSettingsSection(title: String, content: @Composable () -> Unit) {
    Text(title, color = PulseSettingsAccent, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp, top = 17.dp, bottom = 9.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PulseSettingsCard)) { content() }
}

@Composable
private fun PulseSettingsToggle(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }
            .padding(start = 17.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = if (enabled) PulseSettingsText else PulseSettingsMuted, fontSize = 14.sp)
            if (description != null) Text(description, color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 14.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PulsePrimary,
                checkedBorderColor = PulsePrimary,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFD8DEE4),
                uncheckedBorderColor = Color(0xFFB8C2CC),
                disabledCheckedThumbColor = Color.White,
                disabledCheckedTrackColor = PulsePrimary.copy(alpha = 0.35f),
                disabledUncheckedThumbColor = Color.White,
                disabledUncheckedTrackColor = Color(0xFFE7EBEF)
            )
        )
    }
    Divider(color = PulseSettingsLine, thickness = 0.6.dp)
}

@Composable
private fun PulseSettingsChoice(label: String, value: String, options: List<String>, onChange: (String) -> Unit, description: String? = null) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 17.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = PulseSettingsText, fontSize = 14.sp)
            if (description != null) Text(description, color = PulseSettingsMuted, fontSize = 11.sp)
        }
        Text(value, color = PulseSettingsAccent, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Divider(color = PulseSettingsLine, thickness = 0.6.dp)
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            containerColor = PulseSettingsCard,
            title = { Text(label, color = PulseSettingsText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { option ->
                        Row(Modifier.fillMaxWidth().clickable { onChange(option); expanded = false }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = value == option, onClick = { onChange(option); expanded = false }, colors = RadioButtonDefaults.colors(selectedColor = PulsePrimary, unselectedColor = PulseSettingsMuted))
                            Text(option, color = PulseSettingsText, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("Закрыть", color = PulseSettingsAccent) } }
        )
    }
}

@Composable
private fun PulseSettingsSliderRow(label: String, value: Int, range: IntRange, valueLabel: String, onChange: (Int) -> Unit, leftLabel: String? = null, rightLabel: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), color = PulseSettingsAccent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(valueLabel, color = PulseSettingsAccent, fontSize = 12.sp)
        }
        if (leftLabel != null || rightLabel != null) {
            Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(leftLabel.orEmpty(), color = PulseSettingsMuted, fontSize = 10.sp)
                Text(rightLabel.orEmpty(), color = PulseSettingsMuted, fontSize = 10.sp)
            }
        }
        Slider(value = value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()), onValueChange = { onChange(it.toInt().coerceIn(range)) }, valueRange = range.first.toFloat()..range.last.toFloat(), colors = SliderDefaults.colors(thumbColor = PulsePrimary, activeTrackColor = PulsePrimary, inactiveTrackColor = Color(0xFFD8DEE4)))
    }
    Divider(color = PulseSettingsLine, thickness = 0.6.dp)
}

/** Local history of snapshots saved before the current user's own edit/delete actions. */
data class PulseLocalHistoryEntry(
    val action: String,
    val chatTitle: String,
    val messageText: String,
    val savedAt: Long
)

object PulseLocalHistoryStore {
    private const val PREFS = "pulse_local_history_v1"
    private const val LEGACY_PREFS = "pulse_ayu_spy_archive_v1"
    private const val KEY = "entries"

    fun record(context: Context, action: String, chatTitle: String, message: MessageUi) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            val source = JSONArray(prefs.getString(KEY, null) ?: legacy.getString(KEY, "[]") ?: "[]")
            val result = JSONArray()
            result.put(JSONObject()
                .put("action", action)
                .put("chat", chatTitle)
                .put("text", message.text.take(12000))
                .put("attachment", (message.attachments.ifEmpty { listOfNotNull(message.attachment) }).joinToString { it.fileName })
                .put("savedAt", System.currentTimeMillis()))
            for (index in 0 until source.length()) {
                val row = source.optJSONObject(index) ?: continue
                if (result.length() < 500) result.put(row)
            }
            prefs.edit().putString(KEY, result.toString()).apply()
        }
    }

    fun load(context: Context): List<PulseLocalHistoryEntry> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val json = JSONArray(prefs.getString(KEY, null) ?: legacy.getString(KEY, "[]") ?: "[]")
        (0 until json.length()).mapNotNull { index ->
            json.optJSONObject(index)?.let { row ->
                PulseLocalHistoryEntry(row.optString("action"), row.optString("chat"),
                    listOf(row.optString("text"), row.optString("attachment").takeIf { it.isNotBlank() }?.let { "Вложения: $it" }.orEmpty())
                        .filter { it.isNotBlank() }.joinToString("\n"), row.optLong("savedAt"))
            }
        }.reversed()
    }.getOrDefault(emptyList())

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}

@Composable
private fun PulseGhostSettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    PulseSettingsSection("Режим призрака") {
        PulseSettingsToggle("Включить режим призрака", s.ghostModeEnabled, { update(s.copy(ghostModeEnabled = it)) })
        PulseSettingsToggle(
            "Не отмечать сообщения прочитанными",
            s.ghostDontReadMessages,
            { update(s.copy(ghostDontReadMessages = it)) },
            "Не отправлять отметку о прочтении при открытии переписки.",
            enabled = s.ghostModeEnabled
        )
        PulseSettingsToggle(
            "Не передавать статус «в сети»",
            s.ghostDontSendOnline,
            { update(s.copy(ghostDontSendOnline = it)) },
            enabled = s.ghostModeEnabled
        )
        PulseSettingsToggle(
            "Не передавать статус набора текста",
            s.ghostDontSendTyping,
            { update(s.copy(ghostDontSendTyping = it)) },
            enabled = s.ghostModeEnabled
        )
    }
    Text(
        "Режим действует для сетевых событий Pulse на активном облачном аккаунте. Он не скрывает факт отправки сообщения и не изменяет историю на сервере.",
        color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 15.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

@Composable
private fun PulseLocalHistorySettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    val context = LocalContext.current
    var showArchive by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val archiveEntries = remember(showArchive) { PulseLocalHistoryStore.load(context) }

    PulseSettingsSection("Сохранять снимки") {
        PulseSettingsToggle(
            "Перед удалением сообщения",
            s.spySaveDeletedMessages,
            { update(s.copy(spySaveDeletedMessages = it)) }
        )
        PulseSettingsToggle(
            "Перед редактированием сообщения",
            s.spySaveEditHistory,
            { update(s.copy(spySaveEditHistory = it)) }
        )
    }
    PulseSettingsSection("Локальный архив") {
        PulseSettingsActionRow("Открыть архив", "Сохранено записей: ${archiveEntries.size}") { showArchive = true }
        PulseSettingsActionRow("Очистить архив", "Удалить сохранённые снимки с этого устройства", danger = true, onClick = { showClearConfirm = true })
    }
    Text(
        "Архивируются только сообщения, которые вы сами редактируете или удаляете в Pulse. Изменения и удаления, выполненные другими участниками, приложение не перехватывает.",
        color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 15.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )

    if (showArchive) {
        AlertDialog(
            onDismissRequest = { showArchive = false },
            containerColor = PulseSettingsCard,
            title = { Text("История изменений · ${archiveEntries.size}", color = PulseSettingsText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (archiveEntries.isEmpty()) Text("Сохранённых снимков пока нет.", color = PulseSettingsMuted)
                    archiveEntries.take(80).forEach { entry ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                            Text("${entry.action} · ${entry.chatTitle}", color = PulseSettingsAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(entry.messageText.ifBlank { "Без текста" }, color = PulseSettingsText, fontSize = 11.sp, maxLines = 5)
                            Text(
                                java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(entry.savedAt)),
                                color = PulseSettingsMuted, fontSize = 10.sp
                            )
                        }
                        Divider(color = PulseSettingsLine)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showArchive = false }) { Text("Закрыть", color = PulseSettingsAccent) } }
        )
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = PulseSettingsCard,
            title = { Text("Очистить историю изменений?", color = PulseSettingsText) },
            text = { Text("Локальные снимки будут удалены без возможности восстановления.", color = PulseSettingsMuted) },
            confirmButton = {
                TextButton(onClick = {
                    PulseLocalHistoryStore.clear(context)
                    showClearConfirm = false
                    showArchive = false
                }) { Text("Очистить", color = Color(0xFFB3261E)) }
            },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("Отмена", color = PulseSettingsMuted) } }
        )
    }
}

@Composable
private fun PulseMessageFiltersSettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    PulseSettingsSection("Фильтрация сообщений") {
        PulseSettingsToggle("Включить фильтры", s.filtersEnabled, { update(s.copy(filtersEnabled = it)) })
    }
    if (s.filtersEnabled) {
        PulseSettingsSection("Правила") {
            OutlinedTextField(
                value = s.filterKeywords,
                onValueChange = { update(s.copy(filterKeywords = it)) },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                minLines = 3,
                label = { Text("Слова и фразы") },
                placeholder = { Text("спам, реклама, нежелательное слово") },
                supportingText = { Text("Разделяйте правила запятой или новой строкой.") },
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PulsePrimary,
                    focusedLabelColor = PulsePrimary,
                    cursorColor = PulsePrimary
                )
            )
            PulseSettingsToggle("Использовать регулярные выражения", s.filterUseRegex, { update(s.copy(filterUseRegex = it)) })
        }
    }
    Text(
        "Совпадающие текстовые сообщения скрываются только в списке сообщений на устройстве. Исходные данные на сервере не удаляются.",
        color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 15.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

@Composable
private fun PulseCustomizationSettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    val markerColors = listOf("#858585", "#F44336", "#E53935", "#E91E63", "#C218D4", "#8E24AA", "#5C4AE4", "#2463EB")
    PulseSettingsSection("Отображение удалённых сообщений") {
        PulseSettingsToggle(
            "Полупрозрачные удалённые сообщения",
            s.semiTransparentDeleted,
            { update(s.copy(semiTransparentDeleted = it)) }
        )
        Text("Цвет метки", color = PulseSettingsText, fontSize = 14.sp, modifier = Modifier.padding(start = 17.dp, top = 10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 13.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            markerColors.forEach { hex ->
                val chosen = s.deletedMarkerColor.equals(hex, true)
                Box(
                    Modifier.size(37.dp).clip(CircleShape)
                        .background(Color(android.graphics.Color.parseColor(hex)))
                        .clickable { update(s.copy(deletedMarkerColor = hex)) },
                    contentAlignment = Alignment.Center
                ) {
                    if (chosen) Text("✓", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PulseSettingsActionRow(label: String, subtitle: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 17.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (danger) Color(0xFFE57373) else if (enabled) PulseSettingsText else PulseSettingsMuted, fontSize = 14.sp)
            Text(subtitle, color = PulseSettingsMuted, fontSize = 10.sp, lineHeight = 13.sp)
        }
        Text("›", color = if (danger) Color(0xFFE57373) else PulseSettingsAccent, fontSize = 24.sp)
    }
    Divider(color = PulseSettingsLine, thickness = 0.6.dp)
}

@Composable
private fun PulseDeviceSessionsSettings(
    sessions: List<AuthSessionUi>,
    error: String?,
    busy: Boolean,
    onRefresh: () -> Unit,
    onRevokeOthers: () -> Unit,
    onRevoke: (String) -> Unit,
    accountControlsEnabled: Boolean
) {
    var revokeTarget by remember { mutableStateOf<AuthSessionUi?>(null) }
    var showRevokeOthers by remember { mutableStateOf(false) }
    PulseSettingsSection("Это устройство") {
        if (!accountControlsEnabled) {
            Text("Список устройств доступен после входа в облачный аккаунт Pulse.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
        } else {
            val current = sessions.firstOrNull { it.isCurrent }
            if (current == null) {
                Text("Текущий сеанс ещё не зарегистрирован сервером или список не загружен.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
            } else {
                Text(current.deviceName, color = PulseSettingsText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                Text("${current.platform.uppercase()} · ${current.appVersion ?: "версия неизвестна"}", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp))
            }
            PulseSettingsActionRow("Обновить список устройств", if (busy) "Запрос выполняется…" else "Получить актуальные данные с сервера", enabled = !busy, onClick = onRefresh)
        }
    }
    PulseSettingsSection("Активные сеансы") {
        if (!accountControlsEnabled) {
            Text("Для просмотра и завершения сеансов нужен облачный аккаунт.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(14.dp))
        } else {
            if (error != null) Text("Ошибка загрузки: $error", color = Color(0xFFE57373), fontSize = 11.sp, modifier = Modifier.padding(14.dp))
            if (sessions.isEmpty() && !busy && error == null) Text("Сервер пока не вернул активные сеансы. Повторите обновление после входа в аккаунт.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(14.dp))
            sessions.filterNot { it.isCurrent }.forEach { session ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(session.deviceName, color = PulseSettingsText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("${session.platform.uppercase()} · ${session.appVersion ?: "версия неизвестна"}", color = PulseSettingsMuted, fontSize = 10.sp)
                        Text("Последняя активность: ${session.lastSeenAt.take(19).replace('T', ' ')}", color = PulseSettingsMuted, fontSize = 10.sp)
                    }
                    TextButton(onClick = { revokeTarget = session }, enabled = !busy) { Text("Завершить", color = Color(0xFFE57373)) }
                }
                Divider(color = PulseSettingsLine, thickness = 0.6.dp)
            }
            PulseSettingsActionRow("Завершить все другие сеансы", "Текущий сеанс останется активным", danger = true, enabled = !busy && sessions.any { !it.isCurrent }) { showRevokeOthers = true }
        }
    }
    if (accountControlsEnabled) Text("Завершение сеанса отзывает его на сервере. Уже выданный access token может оставаться действительным до своей проверки/истечения срока.", color = PulseSettingsMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    revokeTarget?.let { target ->
        AlertDialog(onDismissRequest = { revokeTarget = null }, containerColor = PulseSettingsCard,
            title = { Text("Завершить сеанс?", color = PulseSettingsText) },
            text = { Text("${target.deviceName} потеряет доступ после проверки токена.", color = PulseSettingsMuted) },
            confirmButton = { TextButton(onClick = { onRevoke(target.sessionId); revokeTarget = null }) { Text("Завершить", color = Color(0xFFE57373)) } },
            dismissButton = { TextButton(onClick = { revokeTarget = null }) { Text("Отмена", color = PulseSettingsMuted) } })
    }
    if (showRevokeOthers) AlertDialog(onDismissRequest = { showRevokeOthers = false }, containerColor = PulseSettingsCard,
        title = { Text("Завершить все другие сеансы?", color = PulseSettingsText) },
        text = { Text("Будут отозваны все сеансы, кроме текущего устройства.", color = PulseSettingsMuted) },
        confirmButton = { TextButton(onClick = { onRevokeOthers(); showRevokeOthers = false }) { Text("Завершить все", color = Color(0xFFE57373)) } },
        dismissButton = { TextButton(onClick = { showRevokeOthers = false }) { Text("Отмена", color = PulseSettingsMuted) } })
}

@Composable
private fun PulsePrivacySettings(
    showOnlineStatus: Boolean,
    showLastSeen: Boolean,
    onPrivacyChanged: (Boolean, Boolean) -> Unit,
    openAccountSecurity: () -> Unit,
    accountControlsEnabled: Boolean
) {
    PulseSettingsSection("Конфиденциальность и безопасность") {
        PulseSettingsToggle(
            "Статус «в сети»",
            showOnlineStatus,
            { onPrivacyChanged(it, showLastSeen) },
            "Управляет видимостью вашего присутствия для других пользователей.",
            enabled = accountControlsEnabled
        )
        PulseSettingsToggle(
            "Время посещения",
            showLastSeen,
            { onPrivacyChanged(showOnlineStatus, it) },
            "Управляет показом времени последней активности.",
            enabled = accountControlsEnabled
        )
        PulseSettingsActionRow(
            "Защита аккаунта",
            "PIN-код, ключи доступа и управление сеансами",
            enabled = accountControlsEnabled,
            onClick = openAccountSecurity
        )
    }
    Text(
        "Сетевые отметки о прочтении и наборе текста управляются выше в разделе «Режим призрака».",
        color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 15.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

@Composable
private fun PulseEnergySettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    PulseSettingsSection("Экономия ресурсов") {
        PulseSettingsToggle(
            "Режим энергосбережения",
            s.energySaverEnabled,
            { update(s.copy(energySaverEnabled = it)) },
            "Отключает плавную прокрутку и анимацию стикеров в чате."
        )
        PulseSettingsToggle(
            "Плавная прокрутка сообщений",
            s.smoothTransitionsEnabled,
            { update(s.copy(smoothTransitionsEnabled = it)) },
            "Работает, когда режим энергосбережения выключен."
        )
        val animationsEnabled = s.stickerAnimationsEnabled && s.emojiAnimationsEnabled && s.chatAnimationsEnabled
        PulseSettingsToggle(
            "Анимация стикеров и эмодзи",
            animationsEnabled,
            { enabled ->
                update(s.copy(
                    stickerAnimationsEnabled = enabled,
                    emojiAnimationsEnabled = enabled,
                    chatAnimationsEnabled = enabled
                ))
            },
            "Применяется к анимированным стикерам в сообщениях."
        )
    }
}

@Composable
private fun PulseDataMemorySettings(
    s: PulseSettings,
    update: (PulseSettings) -> Unit,
    usageBytes: Long,
    quotaMb: Int,
    onQuotaChange: (Int) -> Unit,
    autoDownloadEnabled: Boolean,
    onAutoDownloadChange: (Boolean) -> Unit,
    onClearCache: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    PulseSettingsSection("Медиакэш") {
        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Занято", color = PulseSettingsText, fontSize = 14.sp)
                Text(formatPulseBytes(usageBytes), color = PulseSettingsMuted, fontSize = 11.sp)
            }
            Text("Лимит: ${quotaMb} МБ", color = PulseSettingsAccent, fontSize = 13.sp)
        }
        PulseSettingsSliderRow(
            "Лимит медиакэша", quotaMb.coerceIn(50, 2048), 50..2048,
            "$quotaMb МБ", onQuotaChange, "50 МБ", "2 ГБ"
        )
        PulseSettingsActionRow(
            "Очистить кэш",
            "Удалить сохранённые локальные копии медиа",
            danger = true,
            onClick = { confirmClear = true }
        )
    }
    PulseSettingsSection("Загрузка медиа") {
        PulseSettingsToggle("Использовать автозагрузку и кэш", autoDownloadEnabled, onAutoDownloadChange)
        PulseSettingsToggle("Через мобильную сеть", s.autoDownloadMobile, { update(s.copy(autoDownloadMobile = it)) }, enabled = autoDownloadEnabled)
        PulseSettingsToggle("Через Wi-Fi", s.autoDownloadWifi, { update(s.copy(autoDownloadWifi = it)) }, enabled = autoDownloadEnabled)
        PulseSettingsToggle("В роуминге", s.autoDownloadRoaming, { update(s.copy(autoDownloadRoaming = it)) }, enabled = autoDownloadEnabled)
    }
    Text(
        "Ограничения сети применяются при загрузке медиа и фоновой синхронизации. Доступность мобильной сети и роуминга определяется Android.",
        color = PulseSettingsMuted, fontSize = 11.sp, lineHeight = 15.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = PulseSettingsCard,
            title = { Text("Очистить медиакэш?", color = PulseSettingsText) },
            text = { Text("Будут удалены локальные копии медиа. Исходные сообщения и вложения на сервере не затрагиваются.", color = PulseSettingsMuted) },
            confirmButton = { TextButton(onClick = { onClearCache(); confirmClear = false }) { Text("Очистить", color = Color(0xFFB3261E)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена", color = PulseSettingsMuted) } }
        )
    }
}

@Composable
private fun PulseChatFoldersSettings(chats: List<ChatUi>, onUpdateFolder: (ChatUi, String?) -> Unit) {
    val folders = chats.mapNotNull { it.folderName?.trim()?.takeIf(String::isNotBlank) }.distinct().sorted()
    var folderName by remember { mutableStateOf("") }
    var selectedChatId by remember(chats) { mutableStateOf(chats.firstOrNull()?.id.orEmpty()) }
    var showChatPicker by remember { mutableStateOf(false) }
    val selectedChat = chats.firstOrNull { it.id == selectedChatId }
    PulseSettingsSection("Рекомендуемые папки") {
        val unreadChats = chats.filter { it.unread > 0 }
        val personalChats = chats.filter { it.kind == ChatKind.PERSONAL }
        PulseSettingsActionRow("Новые", "Назначить папку всем чатам с непрочитанными · ${unreadChats.size}", enabled = unreadChats.isNotEmpty(), onClick = {
            unreadChats.forEach { onUpdateFolder(it, "Новые") }
        })
        PulseSettingsActionRow("Личные", "Назначить папку личным чатам · ${personalChats.size}", enabled = personalChats.isNotEmpty(), onClick = {
            personalChats.forEach { onUpdateFolder(it, "Личные") }
        })
    }
    PulseSettingsSection("Создать папку") {
        OutlinedTextField(value = folderName, onValueChange = { folderName = it.take(32) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), label = { Text("Название папки") })
        PulseSettingsActionRow("Выбрать чат", selectedChat?.title ?: "Чат не выбран") { showChatPicker = true }
        PulseSettingsActionRow("Создать и назначить", "Папка появится после назначения чату", enabled = selectedChat != null && folderName.trim().isNotBlank() && folderName.trim() !in setOf("Все", "Личные", "Группы", "Каналы", "Избранное", "Архив", "Скрытые")) {
            selectedChat?.let { onUpdateFolder(it, folderName.trim()) }
            folderName = ""
        }
    }
    PulseSettingsSection("Ваши папки") {
        if (folders.isEmpty()) Text("Папок пока нет. Создайте папку выше или назначьте её в меню чата.", color = PulseSettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(15.dp))
        folders.forEach { folder ->
            val members = chats.filter { it.folderName == folder }
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(folder, color = PulseSettingsText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("${members.size} чатов", color = PulseSettingsMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { members.forEach { onUpdateFolder(it, null) } }) { Text("Удалить", color = Color(0xFFE57373)) }
            }
            Divider(color = PulseSettingsLine, thickness = 0.6.dp)
        }
    }
    PulseSettingsSection("Назначения") {
        chats.forEach { chat ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(chat.title, color = PulseSettingsText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(chat.folderName ?: "Без папки", color = PulseSettingsMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { selectedChatId = chat.id; showChatPicker = true }) { Text("Изменить", color = PulseSettingsAccent) }
            }
        }
    }
    if (showChatPicker) AlertDialog(onDismissRequest = { showChatPicker = false }, containerColor = PulseSettingsCard,
        title = { Text("Выберите чат", color = PulseSettingsText) },
        text = { Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
            chats.forEach { chat ->
                TextButton(onClick = { selectedChatId = chat.id; showChatPicker = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(chat.title, color = if (chat.id == selectedChatId) PulseSettingsAccent else PulseSettingsText, maxLines = 1)
                }
            }
        } }, confirmButton = { TextButton(onClick = { showChatPicker = false }) { Text("Готово", color = PulseSettingsAccent) } })
}

private fun formatPulseBytes(value: Long): String {
    if (value < 1024L) return "$value Б"
    val kb = value / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f МБ", mb)
    return String.format(java.util.Locale.ROOT, "%.2f ГБ", mb / 1024.0)
}

@Composable
private fun PulseAppearanceSettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    PulseSettingsSection("Список чатов") {
        PulseSettingsChoice("Вид списка", s.chatListStyle, listOf("Двухстрочный", "Трёхстрочный"), { update(s.copy(chatListStyle = it)) })
        PulseSettingsToggle("Строка поиска", s.showChatSearch, { update(s.copy(showChatSearch = it)) })
        PulseSettingsToggle("Вкладки и папки", s.showChatFilters, { update(s.copy(showChatFilters = it)) })
        PulseSettingsToggle("Скрыть вкладку «Все чаты»", s.hideAllChatsTab, { update(s.copy(hideAllChatsTab = it)) }, enabled = s.showChatFilters)
        PulseSettingsChoice("Заголовки папок", s.folderHeaderStyle, listOf("Только названия", "Иконки и названия", "Только иконки"), { update(s.copy(folderHeaderStyle = it)) })
        PulseSettingsChoice("Счётчик непрочитанных", s.folderUnreadCounter, listOf("Все чаты", "Текущая папка", "Отключён"), { update(s.copy(folderUnreadCounter = it)) })
        PulseSettingsToggle("Аватары в списке", s.showChatAvatars, { update(s.copy(showChatAvatars = it)) })
        PulseSettingsSliderRow("Скругление аватаров", s.avatarRounding, 0..100, if (s.avatarRounding == 100) "Круг" else "${s.avatarRounding}%", { update(s.copy(avatarRounding = it)) }, "Квадрат", "Круг")
        PulseSettingsToggle("Мини-аватары отправителей", s.showMiniAvatars, { update(s.copy(showMiniAvatars = it)) })
        PulseSettingsToggle("Заголовок по центру", s.centerChatTitle, { update(s.copy(centerChatTitle = it)) })
        PulseSettingsToggle("Скрыть подпись под заголовком", s.hideProfileStatus, { update(s.copy(hideProfileStatus = it)) })
        PulseSettingsToggle("Скрыть истории", s.hideStories, { update(s.copy(hideStories = it)) })
        PulseSettingsToggle("Скрыть кнопку создания чата", s.hideNewChatButton, { update(s.copy(hideNewChatButton = it)) })
        PulseSettingsChoice("Текст заголовка", s.chatHeaderText, listOf("Pulse", "Сообщения", "Чаты"), { update(s.copy(chatHeaderText = it)) })
    }
    PulseSettingsSection("Сообщения") {
        PulseSettingsSliderRow("Размер текста сообщений", s.chatMessageTextSize, 12..22, s.chatMessageTextSize.toString(), { update(s.copy(chatMessageTextSize = it)) }, "Меньше", "Больше")
        PulseSettingsSliderRow("Скругление блоков сообщений", s.chatBubbleRadius, 0..24, "${s.chatBubbleRadius} dp", { update(s.copy(chatBubbleRadius = it)) }, "0", "24")
        PulseSettingsToggle("Убирать выступ у блока сообщения", s.removeMessageTail, { update(s.copy(removeMessageTail = it)) })
    }
}

@Composable
private fun PulseChatSettings(s: PulseSettings, update: (PulseSettings) -> Unit) {
    PulseSettingsSection("Отправка сообщений") {
        PulseSettingsToggle("Отправлять по Enter", s.sendByEnter, { update(s.copy(sendByEnter = it)) }, "Меняет действие клавиши Enter на экранной клавиатуре.")
    }
    PulseSettingsSection("Стикеры") {
        PulseSettingsSliderRow("Размер стикеров", s.stickerSize, 6..24, s.stickerSize.toString(), { update(s.copy(stickerSize = it)) }, "Меньше", "Больше")
        PulseSettingsToggle("Показывать время на стикерах", s.stickerTime, { update(s.copy(stickerTime = it)) })
    }
    PulseSettingsSection("Медиа и звук") {
        PulseSettingsToggle("Приостанавливать музыку во время записи", s.pauseMusicDuringVoiceRecording, { update(s.copy(pauseMusicDuringVoiceRecording = it)) })
        PulseSettingsToggle("Приостанавливать музыку при открытии медиа", s.pauseMusicOnMediaStart, { update(s.copy(pauseMusicOnMediaStart = it)) })
    }
}
