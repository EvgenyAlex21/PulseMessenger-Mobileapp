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

private val AyuBg = Color(0xFF000000)
private val AyuCard = Color(0xFF191919)
private val AyuText = Color(0xFFF4F4F4)
private val AyuMuted = Color(0xFF858585)
private val AyuBlue = Color(0xFF62B4F1)
private val AyuLine = Color(0xFF292929)

/**
 * Local preferences inspired by the configurable AyuGram settings screens.
 * These preferences belong to Pulse and are stored only on this device.
 */
data class AyuSettings(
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
    val cameraType: String = "Camera X",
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
    // AyuGram-inspired privacy and utility options. Unsupported protocol-level
    // behaviours remain preferences until Pulse has a corresponding server API.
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
    val spyAttachmentFolder: String = "Saved Attachments",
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

object AyuSettingsStore {
    private const val PREFS = "pulse_ayu_settings_v1"
    private const val KEY = "settings_json"

    fun load(context: Context): AyuSettings {
        val json = runCatching {
            JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val defaults = AyuSettings()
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

    fun save(context: Context, value: AyuSettings) {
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

private enum class AyuPage(val title: String, val subtitle: String) {
    GHOST("Режим призрака", "Контроль отправки статусов и отметок о прочтении"),
    SPY("Шпион", "Локальная история изменений и сохранение вложений"),
    FILTERS("Фильтры сообщений", "Скрытие сообщений по ключевым словам"),
    CUSTOM("Кастомизация", "Маркеры удалённых сообщений, стекло и навигация"),
    GENERAL("Основные", "Перевод, поведение приложения, профиль и хранилище"),
    APPEARANCE("Внешний вид", "Список чатов, оформление, аватары и навигация"),
    CHATS("Чатики", "Сообщения, стикеры, жесты, камера, фото и видео"),
    PLUGINS("Плагины", "Дополнительные инструменты Pulse"),
    OTHER("Другое", "Архив, приватность и сведения о приложении"),
    DEVICES("Устройства", "Активные сеансы аккаунта Pulse"),
    PRIVACY("Конфиденциальность", "Приватность профиля и безопасность аккаунта"),
    ENERGY("Энергосбережение", "Управление анимацией и воспроизведением медиа"),
    NOTIFICATIONS("Уведомления и звуки", "Глобальные уведомления и категории событий"),
    DATA("Данные и память", "Медиакэш, автозагрузка и потоковое воспроизведение"),
    FOLDERS("Папки с чатами", "Управление папками на основе назначений чатов"),
    LANGUAGE("Язык", "Язык интерфейса и распознавания"),
    STARS("Звёзды", "Платёжные функции и баланс")
}

@Composable
internal fun AyuSettingsScreen(
    settings: AyuSettings,
    onSettingsChange: (AyuSettings) -> Unit,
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
    onOpenProfileSecurity: () -> Unit = {}
) {
    var page by remember { mutableStateOf<AyuPage?>(null) }
    BackHandler(enabled = true) {
        if (page != null) page = null else onBack()
    }
    Column(Modifier.fillMaxSize().background(AyuBg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(AyuCard).clickable {
                    if (page == null) onBack() else page = null
                }, contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = AyuText) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(page?.title ?: "Настройки Pulse", color = AyuText, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                if (page == null) Text("Интерфейс и дополнительные возможности", color = AyuMuted, fontSize = 11.sp)
            }
        }
        if (page == null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AyuCard).padding(18.dp)) {
                    Text("Pulse", color = AyuBlue, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("Настройки внешнего вида и поведения", color = AyuMuted, fontSize = 13.sp)
                    Text("Изменения сохраняются на устройстве автоматически.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Text("Дополнительные возможности", color = AyuBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp, top = 5.dp, bottom = 1.dp))
                AyuHomeItem("Режим призрака", "Управление отметками о прочтении, онлайном и набором текста", "♧") { page = AyuPage.GHOST }
                AyuHomeItem("Шпион", "Снимки удалений и правок, архив вложений и исключения", "◎") { page = AyuPage.SPY }
                AyuHomeItem("Фильтры", "Скрытие сообщений по ключевым словам и регулярным выражениям", "◇") { page = AyuPage.FILTERS }
                AyuHomeItem("Кастомизация", "Маркеры удалённых сообщений, стеклянные меню и навигация", "◉") { page = AyuPage.CUSTOM }
                Text("Настройки приложения", color = AyuBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 1.dp))
                AyuHomeItem("Основные", "Перевод сообщений, формат времени, хранилище и профиль", "⚙") { page = AyuPage.GENERAL }
                AyuHomeItem("Внешний вид", "Оформление списка чатов, аватаров и навигации", "◈") { page = AyuPage.APPEARANCE }
                AyuHomeItem("Чатики", "Стикеры, жесты, меню сообщений, камера и видео", "☏") { page = AyuPage.CHATS }
                AyuHomeItem("Плагины", "AI-инструменты и расширения Pulse", "▧") { page = AyuPage.PLUGINS }
                AyuHomeItem("Другое", "Архив, приватность и информация о версии", "☆") { page = AyuPage.OTHER }
                Text("Разделы аккаунта", color = AyuBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 1.dp))
                AyuHomeItem("Устройства", "Активные сеансы и завершение других входов", "▣") { page = AyuPage.DEVICES }
                AyuHomeItem("Конфиденциальность", "Параметры видимости, блокировки и безопасности", "♙") { page = AyuPage.PRIVACY }
                AyuHomeItem("Уведомления и звуки", "Звук, вибрация, события и уведомления", "♫") { page = AyuPage.NOTIFICATIONS }
                AyuHomeItem("Энергосбережение", "Анимация, GIF, видео и эффекты", "◒") { page = AyuPage.ENERGY }
                AyuHomeItem("Данные и память", "Кэш, автозагрузка медиа и потоковое воспроизведение", "◫") { page = AyuPage.DATA }
                AyuHomeItem("Папки с чатами", "Создание, распределение и удаление папок", "▱") { page = AyuPage.FOLDERS }
                AyuHomeItem("Язык", "Язык интерфейса и распознавания", "文") { page = AyuPage.LANGUAGE }
                AyuHomeItem("Звёзды", "Информация о платёжных возможностях Pulse", "★") { page = AyuPage.STARS }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AyuCard).padding(16.dp)) {
                    Text("Pulse Messenger", color = AyuText, fontWeight = FontWeight.SemiBold)
                    Text("Набор локальных настроек в стиле AyuGram. Настройки Telegram/AyuGram не копируются и не синхронизируются.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp))
                }
                Spacer(Modifier.height(20.dp))
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
                when (page) {
                    AyuPage.GHOST -> AyuGhostSettings(settings, onSettingsChange)
                    AyuPage.SPY -> AyuSpySettings(settings, onSettingsChange)
                    AyuPage.FILTERS -> AyuFilterSettings(settings, onSettingsChange)
                    AyuPage.CUSTOM -> AyuCustomizationSettings(settings, onSettingsChange) { page = it }
                    AyuPage.GENERAL -> AyuGeneralSettings(settings, onSettingsChange)
                    AyuPage.APPEARANCE -> AyuAppearanceSettings(settings, onSettingsChange)
                    AyuPage.CHATS -> AyuChatSettings(settings, onSettingsChange)
                    AyuPage.PLUGINS -> AyuPluginSettings(settings, onSettingsChange)
                    AyuPage.OTHER -> AyuOtherSettings(settings, onSettingsChange)
                    AyuPage.DEVICES -> AyuDeviceSettings(authSessions, authSessionsError, authSessionsBusy, onRefreshAuthSessions, onRevokeOtherAuthSessions, onRevokeAuthSession)
                    AyuPage.PRIVACY -> AyuPrivacySettings(settings, onSettingsChange, onOpenProfileSecurity)
                    AyuPage.ENERGY -> AyuEnergySettings(settings, onSettingsChange)
                    AyuPage.NOTIFICATIONS -> AyuNotificationSettings(settings, onSettingsChange, notificationsEnabled, onNotificationsChanged, onOpenNotificationCenter)
                    AyuPage.DATA -> AyuDataMemorySettings(settings, onSettingsChange, mediaCacheUsageBytes, mediaCacheQuotaMb, onMediaCacheQuotaChange, autoDownloadEnabled, onAutoDownloadChange, onClearMediaCache)
                    AyuPage.FOLDERS -> AyuFolderSettings(chats, onUpdateChatFolder)
                    AyuPage.LANGUAGE -> AyuLanguageSettings(settings, onSettingsChange)
                    AyuPage.STARS -> AyuStarsSettings()
                    null -> Unit
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun AyuHomeItem(title: String, subtitle: String, symbol: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AyuCard).clickable(onClick = onClick).padding(horizontal = 17.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF242B31)), contentAlignment = Alignment.Center) {
            Text(symbol, color = AyuBlue, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = AyuText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = AyuMuted, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("›", color = AyuMuted, fontSize = 27.sp)
    }
}

@Composable
private fun AyuSection(title: String, content: @Composable () -> Unit) {
    Text(title, color = AyuBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp, top = 17.dp, bottom = 9.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(AyuCard)) { content() }
}

@Composable
private fun AyuToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit, description: String? = null) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(start = 17.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = AyuText, fontSize = 14.sp)
            if (description != null) Text(description, color = AyuMuted, fontSize = 11.sp, lineHeight = 14.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
    Divider(color = AyuLine, thickness = 0.6.dp)
}

@Composable
private fun AyuChoice(label: String, value: String, options: List<String>, onChange: (String) -> Unit, description: String? = null) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 17.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = AyuText, fontSize = 14.sp)
            if (description != null) Text(description, color = AyuMuted, fontSize = 11.sp)
        }
        Text(value, color = AyuBlue, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Divider(color = AyuLine, thickness = 0.6.dp)
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            containerColor = AyuCard,
            title = { Text(label, color = AyuText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { option ->
                        Row(Modifier.fillMaxWidth().clickable { onChange(option); expanded = false }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = value == option, onClick = { onChange(option); expanded = false })
                            Text(option, color = AyuText, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("Закрыть", color = AyuBlue) } }
        )
    }
}

@Composable
private fun AyuSliderRow(label: String, value: Int, range: IntRange, valueLabel: String, onChange: (Int) -> Unit, leftLabel: String? = null, rightLabel: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), color = AyuBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(valueLabel, color = AyuBlue, fontSize = 12.sp)
        }
        if (leftLabel != null || rightLabel != null) {
            Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(leftLabel.orEmpty(), color = AyuMuted, fontSize = 10.sp)
                Text(rightLabel.orEmpty(), color = AyuMuted, fontSize = 10.sp)
            }
        }
        Slider(value = value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()), onValueChange = { onChange(it.toInt().coerceIn(range)) }, valueRange = range.first.toFloat()..range.last.toFloat())
    }
    Divider(color = AyuLine, thickness = 0.6.dp)
}

/** Small local log used by the Spy screen. It stores snapshots before a user's own edit/delete actions. */
data class AyuSpyArchiveEntry(
    val action: String,
    val chatTitle: String,
    val messageText: String,
    val savedAt: Long
)

object AyuSpyArchiveStore {
    private const val PREFS = "pulse_ayu_spy_archive_v1"
    private const val KEY = "entries"

    fun record(context: Context, action: String, chatTitle: String, message: MessageUi) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val source = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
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

    fun load(context: Context): List<AyuSpyArchiveEntry> = runCatching {
        val json = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]")
        (0 until json.length()).mapNotNull { index ->
            json.optJSONObject(index)?.let { row ->
                AyuSpyArchiveEntry(row.optString("action"), row.optString("chat"),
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
private fun AyuGhostSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Режим призрака") {
        AyuToggle("Режим призрака", s.ghostModeEnabled, { update(s.copy(ghostModeEnabled = it)) })
        AyuToggle("Не читать сообщения", s.ghostDontReadMessages, { update(s.copy(ghostDontReadMessages = it)) })
        AyuToggle("Не читать истории", s.ghostDontReadStories, { update(s.copy(ghostDontReadStories = it)) })
        AyuToggle("Не отправлять «онлайн»", s.ghostDontSendOnline, { update(s.copy(ghostDontSendOnline = it)) })
        AyuToggle("Не отправлять «печатает»", s.ghostDontSendTyping, { update(s.copy(ghostDontSendTyping = it)) })
        AyuToggle("Автоматический «офлайн»", s.ghostAutomaticOffline, { update(s.copy(ghostAutomaticOffline = it)) })
    }
    Text("В Pulse режим призрака может блокировать собственные отметки о прочтении, индикатор набора и публикацию статуса онлайн. Скрытие просмотров историй зависит от поддержки сервера.",
        color = AyuMuted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
    AyuSection("Дополнительные параметры") {
        AyuToggle("Читать при действиях", s.ghostReadOnActions, { update(s.copy(ghostReadOnActions = it)) })
        AyuToggle("Использовать отложенную отправку", s.ghostUseDelay, { update(s.copy(ghostUseDelay = it)) })
        AyuSliderRow("Задержка отправки", s.ghostDelaySeconds, 1..120, "${s.ghostDelaySeconds} сек.", { update(s.copy(ghostDelaySeconds = it)) }, "1 сек.", "120 сек.")
        AyuChoice("Отправлять без звука", s.ghostSendWithoutSound,
            listOf("Никогда", "Всегда", "Только в ночное время"), { update(s.copy(ghostSendWithoutSound = it)) })
        AyuToggle("Предлагать призрака для историй", s.ghostSuggestForStories, { update(s.copy(ghostSuggestForStories = it)) })
        AyuToggle("Показывать статус призрака в списке чатов", s.showGhostStatusInChatList, { update(s.copy(showGhostStatusInChatList = it)) })
    }
    Text("Некоторые параметры сохраняются как предпочтения, но требуют поддержки соответствующей функции Pulse и серверного API. Отложенная отправка и отправка без звука пока не изменяют доставку сообщений.",
        color = AyuMuted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
}

@Composable
private fun AyuSpySettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    val context = LocalContext.current
    var showArchive by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showExclusionEditor by remember { mutableStateOf(false) }
    var exclusionsDraft by remember(s.spyExcludedChats) { mutableStateOf(s.spyExcludedChats) }
    val archiveEntries = remember(showArchive) { AyuSpyArchiveStore.load(context) }
    AyuSection("Режим шпиона") {
        AyuToggle("Сохранять удалённые сообщения", s.spySaveDeletedMessages, { update(s.copy(spySaveDeletedMessages = it)) })
        AyuToggle("Сохранять историю правок", s.spySaveEditHistory, { update(s.copy(spySaveEditHistory = it)) })
        AyuActionRow("Управление исключениями", "Чаты, для которых архивирование отключено") { showExclusionEditor = true }
    }
    AyuSection("Сохранение вложений") {
        AyuToggle("Сохранять сведения о вложениях", s.spySaveAttachments, { update(s.copy(spySaveAttachments = it)) }, "В локальный снимок записываются имена вложений; сами файлы пока не копируются в отдельную папку.")
        AyuChoice("Папка вложений", s.spyAttachmentFolder, listOf("Saved Attachments", "Pulse/Attachments", "Downloads/Pulse"), { update(s.copy(spyAttachmentFolder = it)) })
        val quotas = listOf("300 МБ", "1 ГБ", "2 ГБ", "5 ГБ", "16 ГБ", "Без лимита")
        AyuSliderRow("Лимит хранения", s.spyAttachmentQuota, 0..5, quotas[s.spyAttachmentQuota], { update(s.copy(spyAttachmentQuota = it)) }, quotas.first(), quotas.last())
        Text("Фактическое сохранение облачных файлов зависит от доступа к вложениям и свободного места на устройстве.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 17.dp, vertical = 9.dp))
    }
    AyuSection("Локальная история") {
        AyuToggle("Сохранять дату чтения", s.spySaveReadDate, { update(s.copy(spySaveReadDate = it)) })
        AyuToggle("Сохранять последний онлайн", s.spySaveLastOnline, { update(s.copy(spySaveLastOnline = it)) })
        AyuActionRow("Открыть архив действий", "Сохранено записей: ${archiveEntries.size}") { showArchive = true }
    }
    AyuSection("Управление архивом") {
        AyuActionRow("Экспорт базы данных", "Экспорт снимков пока доступен только как локальный архив") { showArchive = true }
        AyuActionRow("Импорт базы данных", "Импорт внешней базы не подключён", enabled = false) { }
        AyuActionRow("Очистить", "Удалить локальную историю шпиона", danger = true) { showClearConfirm = true }
    }
    Text("Архив Pulse сохраняет снимки перед вашими собственными изменениями и удалениями. Перехват удалённых или отредактированных сообщений других участников, автоматическое копирование файлов и отслеживание дат чтения/последнего онлайна требуют отдельной серверной поддержки и пока не реализованы.",
        color = AyuMuted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))

    if (showExclusionEditor) {
        AlertDialog(
            onDismissRequest = { showExclusionEditor = false }, containerColor = AyuCard,
            title = { Text("Исключения", color = AyuText) },
            text = {
                Column {
                    Text("Введите названия или идентификаторы чатов через запятую. Сейчас список хранится как настройка и не влияет на серверные события.", color = AyuMuted, fontSize = 11.sp)
                    OutlinedTextField(value = exclusionsDraft, onValueChange = { exclusionsDraft = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Чаты через запятую") })
                }
            },
            confirmButton = { TextButton(onClick = { update(s.copy(spyExcludedChats = exclusionsDraft)); showExclusionEditor = false }) { Text("Сохранить", color = AyuBlue) } },
            dismissButton = { TextButton(onClick = { showExclusionEditor = false }) { Text("Отмена", color = AyuMuted) } }
        )
    }
    if (showArchive) {
        AlertDialog(
            onDismissRequest = { showArchive = false }, containerColor = AyuCard,
            title = { Text("Локальный архив · ${archiveEntries.size}", color = AyuText) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (archiveEntries.isEmpty()) Text("Сохранённых событий пока нет.", color = AyuMuted)
                    archiveEntries.take(80).forEach { entry ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text("${entry.action} · ${entry.chatTitle}", color = AyuBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(entry.messageText.ifBlank { "Без текста" }, color = AyuText, fontSize = 11.sp, maxLines = 5)
                            Text(java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(entry.savedAt)), color = AyuMuted, fontSize = 10.sp)
                        }
                        Divider(color = AyuLine)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showArchive = false }) { Text("Закрыть", color = AyuBlue) } }
        )
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false }, containerColor = AyuCard,
            title = { Text("Очистить локальный архив?", color = AyuText) },
            text = { Text("Сохранённые снимки будут удалены без возможности восстановления.", color = AyuMuted) },
            confirmButton = { TextButton(onClick = { AyuSpyArchiveStore.clear(context); showClearConfirm = false; showArchive = false }) { Text("Очистить", color = Color(0xFFE57373)) } },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("Отмена", color = AyuMuted) } }
        )
    }
}

@Composable
private fun AyuFilterSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Фильтры сообщений") {
        AyuToggle("Включить фильтры", s.filtersEnabled, { update(s.copy(filtersEnabled = it)) })
    }
    if (s.filtersEnabled) {
        AyuSection("Правила фильтрации") {
            OutlinedTextField(
                value = s.filterKeywords,
                onValueChange = { update(s.copy(filterKeywords = it)) },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                minLines = 3,
                label = { Text("Ключевые слова") },
                placeholder = { Text("спам, реклама, слово") },
                supportingText = { Text("Введите слова или фразы через запятую или с новой строки.") }
            )
            AyuToggle("Использовать регулярные выражения", s.filterUseRegex, { update(s.copy(filterUseRegex = it)) })
            AyuToggle("Скрывать заблокированных отправителей", s.filterHideBlockedSenders, { update(s.copy(filterHideBlockedSenders = it)) })
        }
    }
    Text("Включённые правила скрывают совпадающие текстовые сообщения только в интерфейсе Pulse. Они не удаляют сообщения с сервера. Фильтрация по заблокированным отправителям появится после подключения списка авторов к экрану сообщений.",
        color = AyuMuted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
}

@Composable
private fun AyuCustomizationSettings(s: AyuSettings, update: (AyuSettings) -> Unit, openPage: (AyuPage) -> Unit) {
    val markerColors = listOf("#858585", "#F44336", "#E53935", "#E91E63", "#C218D4", "#8E24AA", "#5C4AE4", "#2463EB")
    AyuSection("Кастомизация удалённых сообщений") {
        AyuToggle("Полупрозрачные удалёнки", s.semiTransparentDeleted, { update(s.copy(semiTransparentDeleted = it)) })
        Text("Цвет метки удалёнки", color = AyuText, fontSize = 14.sp, modifier = Modifier.padding(start = 17.dp, top = 10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 13.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            markerColors.forEach { hex ->
                val chosen = s.deletedMarkerColor.equals(hex, true)
                Box(Modifier.size(37.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex))).clickable { update(s.copy(deletedMarkerColor = hex)) }, contentAlignment = Alignment.Center) {
                    if (chosen) Text("✓", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    AyuSection("Навигация и интерфейс") {
        AyuSliderRow("Расстояние между секциями", s.sectionHeaderSpacing, 0..40, "${s.sectionHeaderSpacing} dp", { update(s.copy(sectionHeaderSpacing = it)) }, "Откл.", "Макс.")
        AyuToggle("Отделить заголовки", s.separateSectionHeaders, { update(s.copy(separateSectionHeaders = it)) })
        AyuChoice("Тип разделителей", s.sectionDividerStyle, listOf("Линия", "Отступ", "Без разделителя"), { update(s.copy(sectionDividerStyle = it)) })
        AyuActionRow("Навигация в приложении", "Параметры внешнего вида и вкладок") { openPage(AyuPage.APPEARANCE) }
        AyuActionRow("Pill Stack", "Поиск и быстрые действия") { openPage(AyuPage.CHATS) }
        AyuActionRow("Жесты", "Действия в сообщениях и чатах") { openPage(AyuPage.CHATS) }
    }
    AyuSection("Настройки размытия") {
        AyuChoice("Обводка стекла", s.glassEdgeStyle, listOf("Блики", "Тонкая линия", "Отключена"), { update(s.copy(glassEdgeStyle = it)) })
        AyuToggle("Стеклянное меню сообщения", s.glassMessageMenu, { update(s.copy(glassMessageMenu = it)) })
        AyuToggle("Принудительное размытие", s.forceBlur, { update(s.copy(forceBlur = it)) }, "Эффект может зависеть от версии Android и производительности устройства.")
    }
    AyuSection("Полезные функции") {
        AyuToggle("Работать в фоне", s.runInBackground, { update(s.copy(runInBackground = it)) }, "Настройка сохраняется, но не отключает системные ограничения Android.")
        AyuToggle("Локальный значок Premium", s.localPremiumBadge, { update(s.copy(localPremiumBadge = it)) }, "Только оформление Pulse; не предоставляет платные функции Telegram или других сервисов.")
        AyuToggle("Скрывать рекламные карточки Pulse", s.hideSponsoredCards, { update(s.copy(hideSponsoredCards = it)) }, "Параметр сохраняется; фильтрация рекламных блоков будет подключена вместе с экраном показа рекламы.")
    }
}

@Composable
private fun AyuActionRow(label: String, subtitle: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 17.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (danger) Color(0xFFE57373) else if (enabled) AyuText else AyuMuted, fontSize = 14.sp)
            Text(subtitle, color = AyuMuted, fontSize = 10.sp, lineHeight = 13.sp)
        }
        Text("›", color = if (danger) Color(0xFFE57373) else AyuBlue, fontSize = 24.sp)
    }
    Divider(color = AyuLine, thickness = 0.6.dp)
}

@Composable
private fun AyuDeviceSettings(
    sessions: List<AuthSessionUi>,
    error: String?,
    busy: Boolean,
    onRefresh: () -> Unit,
    onRevokeOthers: () -> Unit,
    onRevoke: (String) -> Unit
) {
    var revokeTarget by remember { mutableStateOf<AuthSessionUi?>(null) }
    var showRevokeOthers by remember { mutableStateOf(false) }
    AyuSection("Это устройство") {
        val current = sessions.firstOrNull { it.isCurrent }
        if (current == null) {
            Text("Текущий сеанс ещё не зарегистрирован сервером или список не загружен.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
        } else {
            Text(current.deviceName, color = AyuText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Text("${current.platform.uppercase()} · ${current.appVersion ?: "версия неизвестна"}", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp))
        }
        AyuActionRow("Обновить список устройств", if (busy) "Запрос выполняется…" else "Получить актуальные данные с сервера", enabled = !busy, onClick = onRefresh)
    }
    AyuSection("Активные сеансы") {
        if (error != null) Text("Ошибка загрузки: $error", color = Color(0xFFE57373), fontSize = 11.sp, modifier = Modifier.padding(14.dp))
        if (sessions.isEmpty() && !busy && error == null) Text("Сервер пока не вернул активные сеансы. Повторите обновление после входа в аккаунт.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(14.dp))
        sessions.filterNot { it.isCurrent }.forEach { session ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(session.deviceName, color = AyuText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("${session.platform.uppercase()} · ${session.appVersion ?: "версия неизвестна"}", color = AyuMuted, fontSize = 10.sp)
                    Text("Последняя активность: ${session.lastSeenAt.take(19).replace('T', ' ')}", color = AyuMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { revokeTarget = session }, enabled = !busy) { Text("Завершить", color = Color(0xFFE57373)) }
            }
            Divider(color = AyuLine, thickness = 0.6.dp)
        }
        AyuActionRow("Завершить все другие сеансы", "Текущий сеанс останется активным", danger = true, enabled = !busy && sessions.any { !it.isCurrent }) { showRevokeOthers = true }
    }
    Text("Завершение сеанса отзывает его на сервере. Уже выданный access token может оставаться действительным до своей проверки/истечения срока.", color = AyuMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    revokeTarget?.let { target ->
        AlertDialog(onDismissRequest = { revokeTarget = null }, containerColor = AyuCard,
            title = { Text("Завершить сеанс?", color = AyuText) },
            text = { Text("${target.deviceName} потеряет доступ после проверки токена.", color = AyuMuted) },
            confirmButton = { TextButton(onClick = { onRevoke(target.sessionId); revokeTarget = null }) { Text("Завершить", color = Color(0xFFE57373)) } },
            dismissButton = { TextButton(onClick = { revokeTarget = null }) { Text("Отмена", color = AyuMuted) } })
    }
    if (showRevokeOthers) AlertDialog(onDismissRequest = { showRevokeOthers = false }, containerColor = AyuCard,
        title = { Text("Завершить все другие сеансы?", color = AyuText) },
        text = { Text("Будут отозваны все сеансы, кроме текущего устройства.", color = AyuMuted) },
        confirmButton = { TextButton(onClick = { onRevokeOthers(); showRevokeOthers = false }) { Text("Завершить все", color = Color(0xFFE57373)) } },
        dismissButton = { TextButton(onClick = { showRevokeOthers = false }) { Text("Отмена", color = AyuMuted) } })
}

@Composable
private fun AyuPrivacySettings(s: AyuSettings, update: (AyuSettings) -> Unit, openAccountSecurity: () -> Unit) {
    AyuSection("Приватность в Pulse") {
        AyuToggle("Скрывать номер телефона в интерфейсе", s.hidePhoneNumber, { update(s.copy(hidePhoneNumber = it)) }, "Скрывает номер только в тех компонентах Pulse, которые используют этот параметр. Серверные правила видимости настраиваются отдельно.")
        AyuToggle("Относительное время онлайна", s.relativeOnlineTime, { update(s.copy(relativeOnlineTime = it)) })
        AyuToggle("Не отправлять статус набора текста", s.ghostDontSendTyping && s.ghostModeEnabled, { checked -> update(s.copy(ghostModeEnabled = checked || s.ghostModeEnabled, ghostDontSendTyping = checked)) })
        AyuToggle("Не отмечать сообщения прочитанными", s.ghostDontReadMessages && s.ghostModeEnabled, { checked -> update(s.copy(ghostModeEnabled = checked || s.ghostModeEnabled, ghostDontReadMessages = checked)) })
        AyuToggle("Не отправлять онлайн", s.ghostDontSendOnline && s.ghostModeEnabled, { checked -> update(s.copy(ghostModeEnabled = checked || s.ghostModeEnabled, ghostDontSendOnline = checked)) })
    }
    AyuSection("Безопасность аккаунта") {
        AyuActionRow("Пароль, PIN, Passkeys и MFA", "Открыть профиль Pulse с действующими средствами защиты аккаунта", onClick = openAccountSecurity)
    }
    Text("Pulse не может менять облачный пароль Telegram, настройки видимости Telegram или список его заблокированных пользователей. Здесь доступны только параметры самого Pulse и переход к его существующим средствам безопасности.", color = AyuMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun AyuEnergySettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Режим энергосбережения") {
        AyuToggle("Энергосбережение", s.energySaverEnabled, { update(s.copy(energySaverEnabled = it)) }, "При включении Pulse использует выбранные ниже ограничения анимации.")
        AyuSliderRow("Порог заряда", s.energySaverThreshold, 5..50, "${s.energySaverThreshold}%", { update(s.copy(energySaverThreshold = it)) }, "5%", "50%")
    }
    AyuSection("Параметры анимации") {
        AyuToggle("Анимация стикеров", s.stickerAnimationsEnabled, { update(s.copy(stickerAnimationsEnabled = it)) })
        AyuToggle("Анимация эмодзи", s.emojiAnimationsEnabled, { update(s.copy(emojiAnimationsEnabled = it)) })
        AyuToggle("Анимации в чатах", s.chatAnimationsEnabled, { update(s.copy(chatAnimationsEnabled = it)) })
        AyuToggle("Анимации звонков", s.callAnimationsEnabled, { update(s.copy(callAnimationsEnabled = it)) })
        AyuToggle("Автозапуск видео", s.autoPlayVideos, { update(s.copy(autoPlayVideos = it)) })
        AyuToggle("Автозапуск GIF", s.autoPlayGifs, { update(s.copy(autoPlayGifs = it)) })
        AyuToggle("Движение частиц", s.particleEffectsEnabled, { update(s.copy(particleEffectsEnabled = it)) })
        AyuToggle("Плавные переходы и прокрутка", s.smoothTransitionsEnabled, { update(s.copy(smoothTransitionsEnabled = it)) })
    }
    Text("Сейчас параметры анимации применяются к воспроизведению видео-стикеров, прокрутке чата и отдельным визуальным эффектам. Ограничение по проценту заряда сохранено, но автоматическое чтение системного уровня батареи ещё не включено.", color = AyuMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun AyuNotificationSettings(
    s: AyuSettings,
    update: (AyuSettings) -> Unit,
    masterEnabled: Boolean,
    onMasterChanged: (Boolean) -> Unit,
    openNotificationCenter: () -> Unit
) {
    AyuSection("Показывать уведомления") {
        AyuToggle("Уведомления аккаунта", masterEnabled, onMasterChanged, "Это действующий главный переключатель push Pulse. Серверный флаг остаётся главным.")
        AyuToggle("Все аккаунты", s.notificationsAllAccounts, { update(s.copy(notificationsAllAccounts = it)) })
    }
    AyuSection("Уведомления из чатов") {
        AyuToggle("Личные чаты", s.notifyPersonalChats, { update(s.copy(notifyPersonalChats = it)) })
        AyuToggle("Группы", s.notifyGroups, { update(s.copy(notifyGroups = it)) })
        AyuToggle("Каналы", s.notifyChannels, { update(s.copy(notifyChannels = it)) })
        AyuToggle("Истории", s.notifyStories, { update(s.copy(notifyStories = it)) })
        AyuToggle("Реакции", s.notifyReactions, { update(s.copy(notifyReactions = it)) })
        AyuActionRow("Настроить типы серверных событий", "Открыть список уведомлений Pulse и параметры доставки", onClick = openNotificationCenter)
    }
    AyuSection("В приложении") {
        AyuToggle("Звук", s.notificationSound, { update(s.copy(notificationSound = it)) })
        AyuToggle("Вибросигнал", s.notificationVibration, { update(s.copy(notificationVibration = it)) })
        AyuToggle("Показывать текст", s.notificationTextPreview, { update(s.copy(notificationTextPreview = it)) })
        AyuToggle("Звук в чате", s.notificationChatSounds, { update(s.copy(notificationChatSounds = it)) })
        AyuToggle("Всплывающие окна", s.notificationPopups, { update(s.copy(notificationPopups = it)) })
    }
    AyuSection("События и фон") {
        AyuToggle("Контакт присоединился", s.eventContactJoined, { update(s.copy(eventContactJoined = it)) })
        AyuToggle("Закреплённые сообщения", s.eventPinnedMessage, { update(s.copy(eventPinnedMessage = it)) })
        AyuToggle("Переподключение при возврате в приложение", s.restartForNotifications, { update(s.copy(restartForNotifications = it)) })
        AyuToggle("Фоновое соединение", s.backgroundConnectionEnabled, { update(s.copy(backgroundConnectionEnabled = it)) }, "Работа фонового сервиса также зависит от разрешений Android и ограничений батареи.")
        AyuChoice("Повтор уведомлений", s.repeatNotificationDelay, listOf("Не повторять", "5 минут", "10 минут", "30 минут", "1 час", "2 часа", "1 день"), { update(s.copy(repeatNotificationDelay = it)) })
    }
    Text("Категорийные переключатели выше сохраняются локально. Полноценная доставка по типам событий на сервере управляется отдельным списком в центре уведомлений Pulse.", color = AyuMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun AyuDataMemorySettings(
    s: AyuSettings,
    update: (AyuSettings) -> Unit,
    usageBytes: Long,
    quotaMb: Int,
    onQuotaChange: (Int) -> Unit,
    autoDownloadEnabled: Boolean,
    onAutoDownloadChange: (Boolean) -> Unit,
    onClearCache: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    AyuSection("Использование сети и кэша") {
        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Использование памяти", color = AyuText, fontSize = 14.sp)
                Text(formatAyuBytes(usageBytes), color = AyuMuted, fontSize = 11.sp)
            }
            Text(formatAyuBytes(quotaMb.toLong() * 1024L * 1024L), color = AyuBlue, fontSize = 13.sp)
        }
        AyuSliderRow("Квота медиакэша", quotaMb.coerceIn(50, 2048), 50..2048, "$quotaMb МБ", onQuotaChange, "50 МБ", "2 ГБ")
        AyuActionRow("Очистить медиакэш", "Удалить локальные зашифрованные копии медиа", danger = true, onClick = { confirmClear = true })
    }
    AyuSection("Автозагрузка медиа") {
        AyuToggle("Использовать медиакэш", autoDownloadEnabled, onAutoDownloadChange, "Реальный переключатель кэша Pulse. Открытые медиа могут загружаться в зашифрованное локальное хранилище.")
        AyuToggle("Через мобильную сеть", s.autoDownloadMobile, { update(s.copy(autoDownloadMobile = it)) })
        AyuToggle("Через Wi-Fi", s.autoDownloadWifi, { update(s.copy(autoDownloadWifi = it)) })
        AyuToggle("В роуминге", s.autoDownloadRoaming, { update(s.copy(autoDownloadRoaming = it)) })
    }
    AyuSection("Сохранять в галерее") {
        AyuToggle("Личные чаты", s.saveGalleryPersonal, { update(s.copy(saveGalleryPersonal = it)) })
        AyuToggle("Группы", s.saveGalleryGroups, { update(s.copy(saveGalleryGroups = it)) })
        AyuToggle("Каналы", s.saveGalleryChannels, { update(s.copy(saveGalleryChannels = it)) })
    }
    AyuSection("Стриминг") {
        AyuToggle("Стриминг аудиофайлов и видео", s.streamAudioVideo, { update(s.copy(streamAudioVideo = it)) })
        AyuToggle("Stream MKV Videos β", s.streamMkvVideos, { update(s.copy(streamMkvVideos = it)) })
        AyuToggle("Stream ALL Videos β", s.streamAllVideos, { update(s.copy(streamAllVideos = it)) })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, containerColor = AyuCard,
        title = { Text("Очистить медиакэш?", color = AyuText) },
        text = { Text("Будут удалены сохранённые зашифрованные медиафайлы. Исходные сообщения и вложения в облаке не затрагиваются.", color = AyuMuted) },
        confirmButton = { TextButton(onClick = { onClearCache(); confirmClear = false }) { Text("Очистить", color = Color(0xFFE57373)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена", color = AyuMuted) } })
}

@Composable
private fun AyuFolderSettings(chats: List<ChatUi>, onUpdateFolder: (ChatUi, String?) -> Unit) {
    val folders = chats.mapNotNull { it.folderName?.trim()?.takeIf(String::isNotBlank) }.distinct().sorted()
    var folderName by remember { mutableStateOf("") }
    var selectedChatId by remember(chats) { mutableStateOf(chats.firstOrNull()?.id.orEmpty()) }
    var showChatPicker by remember { mutableStateOf(false) }
    val selectedChat = chats.firstOrNull { it.id == selectedChatId }
    AyuSection("Рекомендуемые папки") {
        val unreadChats = chats.filter { it.unread > 0 }
        val personalChats = chats.filter { it.kind == ChatKind.PERSONAL }
        AyuActionRow("Новые", "Назначить папку всем чатам с непрочитанными · ${unreadChats.size}", enabled = unreadChats.isNotEmpty(), onClick = {
            unreadChats.forEach { onUpdateFolder(it, "Новые") }
        })
        AyuActionRow("Личные", "Назначить папку личным чатам · ${personalChats.size}", enabled = personalChats.isNotEmpty(), onClick = {
            personalChats.forEach { onUpdateFolder(it, "Личные") }
        })
    }
    AyuSection("Создать папку") {
        OutlinedTextField(value = folderName, onValueChange = { folderName = it.take(32) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), label = { Text("Название папки") })
        AyuActionRow("Выбрать чат", selectedChat?.title ?: "Чат не выбран") { showChatPicker = true }
        AyuActionRow("Создать и назначить", "Папка появится после назначения чату", enabled = selectedChat != null && folderName.trim().isNotBlank() && folderName.trim() !in setOf("Все", "Личные", "Группы", "Каналы", "Избранное", "Архив", "Скрытые")) {
            selectedChat?.let { onUpdateFolder(it, folderName.trim()) }
            folderName = ""
        }
    }
    AyuSection("Ваши папки") {
        if (folders.isEmpty()) Text("Папок пока нет. Создайте папку выше или назначьте её в меню чата.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(15.dp))
        folders.forEach { folder ->
            val members = chats.filter { it.folderName == folder }
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(folder, color = AyuText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("${members.size} чатов", color = AyuMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { members.forEach { onUpdateFolder(it, null) } }) { Text("Удалить", color = Color(0xFFE57373)) }
            }
            Divider(color = AyuLine, thickness = 0.6.dp)
        }
    }
    AyuSection("Назначения") {
        chats.forEach { chat ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(chat.title, color = AyuText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(chat.folderName ?: "Без папки", color = AyuMuted, fontSize = 10.sp)
                }
                TextButton(onClick = { selectedChatId = chat.id; showChatPicker = true }) { Text("Изменить", color = AyuBlue) }
            }
        }
    }
    if (showChatPicker) AlertDialog(onDismissRequest = { showChatPicker = false }, containerColor = AyuCard,
        title = { Text("Выберите чат", color = AyuText) },
        text = { Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
            chats.forEach { chat ->
                TextButton(onClick = { selectedChatId = chat.id; showChatPicker = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(chat.title, color = if (chat.id == selectedChatId) AyuBlue else AyuText, maxLines = 1)
                }
            }
        } }, confirmButton = { TextButton(onClick = { showChatPicker = false }) { Text("Готово", color = AyuBlue) } })
}

@Composable
private fun AyuLanguageSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Язык") {
        listOf("Русский", "English", "Deutsch", "Français", "Español", "Italiano", "Português", "Türkçe", "Українська").forEach { language ->
            Row(Modifier.fillMaxWidth().clickable { update(s.copy(interfaceLanguage = language)) }.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.interfaceLanguage == language, onClick = { update(s.copy(interfaceLanguage = language)) })
                Column(Modifier.weight(1f)) {
                    Text(language, color = AyuText, fontSize = 14.sp)
                    if (language != "Русский") Text("Перевод интерфейса Pulse ещё не включён", color = AyuMuted, fontSize = 10.sp)
                }
            }
            Divider(color = AyuLine, thickness = 0.6.dp)
        }
    }
    Text("В текущей сборке текст интерфейса Pulse локализован на русский язык. Выбор другого языка сохраняется как предпочтение, но не переключает ещё не переведённые экраны.", color = AyuMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun AyuStarsSettings() {
    AyuSection("Платёжные возможности") {
        Text("Telegram Stars — это платёжный баланс Telegram. Pulse не подключён к Telegram Stars API, поэтому здесь нельзя показать реальный баланс, пополнить или перевести звёзды.", color = AyuMuted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(16.dp))
        AyuActionRow("Бизнес и платежи Pulse", "Платёжные инструменты Pulse находятся в бизнес-разделе аккаунта", enabled = false, onClick = {})
    }
}

private fun formatAyuBytes(value: Long): String {
    if (value < 1024L) return "$value Б"
    val kb = value / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f МБ", mb)
    return String.format(java.util.Locale.ROOT, "%.2f ГБ", mb / 1024.0)
}

@Composable
private fun AyuGeneralSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Перевод сообщений") {
        AyuToggle("Показывать кнопку «Перевести»", s.showTranslateButton, { update(s.copy(showTranslateButton = it)) })
        AyuToggle("Переводить чаты целиком", s.translateWholeChat, { update(s.copy(translateWholeChat = it)) })
        AyuChoice("Сервис перевода", s.translationService, listOf("Pulse", "Системный Android"), { update(s.copy(translationService = it)) })
        AyuChoice("Целевой язык", s.targetLanguage, listOf("Язык приложения", "Русский", "English", "Deutsch", "Français", "Español"), { update(s.copy(targetLanguage = it)) })
    }
    AyuSection("Основные") {
        AyuToggle("Отключить округление чисел", s.disableNumberRounding, { update(s.copy(disableNumberRounding = it)) }, "Показывать полные значения вместо сокращений вида 1.2K.")
        AyuToggle("Форматировать время с секундами", s.showTimeSeconds, { update(s.copy(showTimeSeconds = it)) })
        AyuToggle("Вибрация в приложении", s.inAppVibration, { update(s.copy(inAppVibration = it)) })
        AyuToggle("Отключить задержку уведомлений", s.disableNotificationDelay, { update(s.copy(disableNotificationDelay = it)) })
        AyuToggle("Фильтр Zalgo", s.zalgoFilter, { update(s.copy(zalgoFilter = it)) }, "Убирает комбинируемые символы, искажающие имена и сообщения.")
        AyuChoice("Ускорение загрузки", listOf("Откл.", "Быстро", "Ультра")[s.loadingAcceleration], listOf("Откл.", "Быстро", "Ультра"), { update(s.copy(loadingAcceleration = listOf("Откл.", "Быстро", "Ультра").indexOf(it))) })
        AyuToggle("Ускорение отправки", s.sendAcceleration, { update(s.copy(sendAcceleration = it)) })
        AyuChoice("Папка для сохранения", s.storageFolder, listOf("Pulse", "Pictures/Pulse", "Downloads/Pulse"), { update(s.copy(storageFolder = it)) })
    }
}

@Composable
private fun AyuAppearanceSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Внешний вид сообщений") {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            listOf("По умолчанию", "Закруглённая", "Сообщение").forEach { style ->
                val selected = s.stickerShape == style
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (selected) Color(0xFF202C35) else Color(0xFF242424)).clickable { update(s.copy(stickerShape = style)) }.padding(9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(47.dp).clip(if (style == "Закруглённая") RoundedCornerShape(14.dp) else if (style == "Сообщение") RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 3.dp) else RoundedCornerShape(4.dp)).background(Color(0xFF3B3B3B)))
                    Text(style, color = if (selected) AyuBlue else AyuText, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp))
                }
            }
        }
        AyuToggle("Системные шрифты", s.systemFonts, { update(s.copy(systemFonts = it)) })
        AyuToggle("Системные эмодзи", s.systemEmoji, { update(s.copy(systemEmoji = it)) })
        AyuToggle("Material Design 3", s.materialDesign3, { update(s.copy(materialDesign3 = it)) })
        AyuToggle("«Липкая» анимация аватарок", s.stickyAvatarAnimation, { update(s.copy(stickyAvatarAnimation = it)) })
        AyuToggle("Различные темы в чатах", s.perChatThemes, { update(s.copy(perChatThemes = it)) })
        AyuSliderRow("Размер текста сообщений", s.chatMessageTextSize, 12..22, s.chatMessageTextSize.toString(), { update(s.copy(chatMessageTextSize = it)) }, "Маленький", "Большой")
        AyuSliderRow("Углы блоков сообщений", s.chatBubbleRadius, 0..24, s.chatBubbleRadius.toString(), { update(s.copy(chatBubbleRadius = it)) }, "0", "24")
    }
    AyuSection("Список чатов") {
        AyuChoice("Вид списка чатов", s.chatListStyle, listOf("Двухстрочный", "Трёхстрочный"), { update(s.copy(chatListStyle = it)) })
        AyuToggle("Показывать строку поиска", s.showChatSearch, { update(s.copy(showChatSearch = it)) })
        AyuToggle("Показывать вкладки и папки", s.showChatFilters, { update(s.copy(showChatFilters = it)) })
        AyuChoice("Заголовки папок", s.folderHeaderStyle, listOf("Только названия", "Иконки и названия", "Только иконки"), { update(s.copy(folderHeaderStyle = it)) })
        AyuChoice("Счётчик уведомлений", s.folderUnreadCounter, listOf("Все чаты", "Текущая папка", "Отключён"), { update(s.copy(folderUnreadCounter = it)) })
        AyuToggle("Скрыть вкладку «Все чаты»", s.hideAllChatsTab, { update(s.copy(hideAllChatsTab = it)) })
        AyuToggle("Аватары в списке чатов", s.showChatAvatars, { update(s.copy(showChatAvatars = it)) })
        AyuToggle("Заголовок по центру", s.centerChatTitle, { update(s.copy(centerChatTitle = it)) })
        AyuToggle("Скрыть статус", s.hideProfileStatus, { update(s.copy(hideProfileStatus = it)) })
        AyuToggle("Скрыть истории", s.hideStories, { update(s.copy(hideStories = it)) })
        AyuToggle("Скрыть плавающую кнопку создания чата", s.hideNewChatButton, { update(s.copy(hideNewChatButton = it)) })
        AyuToggle("Мини-аватарки отправителей", s.showMiniAvatars, { update(s.copy(showMiniAvatars = it)) })
        AyuSliderRow("Закругление аватарок", s.avatarRounding, 0..100, if (s.avatarRounding == 100) "Круг" else "${s.avatarRounding}%", { update(s.copy(avatarRounding = it)) }, "Квадрат", "Круг")
        AyuToggle("Принудительный снег", s.forceSnow, { update(s.copy(forceSnow = it)) }, "Декоративный эффект; пока не добавляет анимацию поверх всех экранов.")
        AyuChoice("Текст в заголовке", s.chatHeaderText, listOf("Pulse", "Сообщения", "Чаты"), { update(s.copy(chatHeaderText = it)) })
    }
}

@Composable
private fun AyuChatSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Стикеры и эмодзи") {
        AyuSliderRow("Размер стикеров", s.stickerSize, 6..24, s.stickerSize.toString(), { update(s.copy(stickerSize = it)) }, "Маленький", "Большой")
        AyuToggle("Время на стикерах", s.stickerTime, { update(s.copy(stickerTime = it)) })
        AyuToggle("Ответы на стикеры", s.stickerReplies, { update(s.copy(stickerReplies = it)) })
        AyuChoice("Форма стикеров", s.stickerShape, listOf("По умолчанию", "Закруглённая", "Сообщение"), { update(s.copy(stickerShape = it)) })
    }
    AyuSection("Жесты и чаты") {
        AyuChoice("Нижняя кнопка", s.bottomChatButton, listOf("Обсудить", "Ответить", "Поиск", "Нет"), { update(s.copy(bottomChatButton = it)) })
        AyuToggle("Широкие посты", s.widePosts, { update(s.copy(widePosts = it)) })
        AyuToggle("ИИ-функции", s.aiFunctions, { update(s.copy(aiFunctions = it)) })
        AyuToggle("Быстрые админ-действия", s.quickAdminActions, { update(s.copy(quickAdminActions = it)) })
        AyuToggle("Быстрый переход свайпом", s.quickSwipeNavigation, { update(s.copy(quickSwipeNavigation = it)) })
        AyuToggle("Скрыть приветственный стикер", s.hideWelcomeSticker, { update(s.copy(hideWelcomeSticker = it)) })
        AyuToggle("Скрывать клавиатуру при прокрутке", s.hideKeyboardOnScroll, { update(s.copy(hideKeyboardOnScroll = it)) })
        AyuToggle("Запятая после упоминания", s.commaAfterMention, { update(s.copy(commaAfterMention = it)) })
        AyuToggle("Скрыть кнопку «Отправить как…»", s.hideSendAsButton, { update(s.copy(hideSendAsButton = it)) })
    }
    AyuSection("Сообщения") {
        AyuToggle("Убрать хвост у сообщений", s.removeMessageTail, { update(s.copy(removeMessageTail = it)) })
        AyuToggle("Заменять «кх…» иконкой", s.replaceKxIcon, { update(s.copy(replaceKxIcon = it)) })
        AyuToggle("Показывать индикатор онлайна", s.showOnlineIndicator, { update(s.copy(showOnlineIndicator = it)) })
        AyuToggle("Показывать число пересылок", s.showForwardCount, { update(s.copy(showForwardCount = it)) })
        AyuToggle("Скрыть боковую кнопку «Поделиться»", s.hideSideShareButton, { update(s.copy(hideSideShareButton = it)) })
        AyuToggle("Итоги до голосования", s.pollResultsBeforeVote, { update(s.copy(pollResultsBeforeVote = it)) })
        AyuToggle("Группировать меню сообщения", s.groupMessageMenu, { update(s.copy(groupMessageMenu = it)) })
    }
    AyuSection("Пункты меню сообщения") {
        AyuToggle("Копировать фото", s.menuCopyPhoto, { update(s.copy(menuCopyPhoto = it)) })
        AyuToggle("Сохранить", s.menuSave, { update(s.copy(menuSave = it)) })
        AyuToggle("Повторить", s.menuRepeat, { update(s.copy(menuRepeat = it)) })
        AyuToggle("Очистить", s.menuClear, { update(s.copy(menuClear = it)) })
        AyuToggle("История сообщений", s.menuHistory, { update(s.copy(menuHistory = it)) })
        AyuToggle("Закрепить", s.menuPin, { update(s.copy(menuPin = it)) })
        AyuToggle("Детали", s.menuDetails, { update(s.copy(menuDetails = it)) })
    }
    AyuSection("Медиафайлы и звук") {
        AyuToggle("Листать медиафайлы по нажатию", s.mediaSwipeNavigation, { update(s.copy(mediaSwipeNavigation = it)) }, "Переключение между элементами пока доступно внутри полноэкранного просмотрщика свайпом.")
        AyuToggle("Поднести и слушать", s.raiseToListen, { update(s.copy(raiseToListen = it)) }, "Автоматический датчик приближения ещё не подключён к аудиоплееру Pulse.")
        AyuToggle("Поднести и говорить", s.raiseToRecord, { update(s.copy(raiseToRecord = it)) }, "Запись по датчику приближения ещё не подключена; используйте кнопку микрофона.")
        AyuToggle("Пауза музыки при записи", s.pauseMusicDuringVoiceRecording, { update(s.copy(pauseMusicDuringVoiceRecording = it)) })
        AyuToggle("Пауза музыки при запуске медиа", s.pauseMusicOnMediaStart, { update(s.copy(pauseMusicOnMediaStart = it)) })
        AyuChoice("Микрофон", s.microphoneMode, listOf("Системный"), { update(s.copy(microphoneMode = it)) }, "Pulse использует системный аудиомаршрут Android.")
    }
    AyuSection("Другие настройки") {
        AyuToggle("Direct Share", s.directShareEnabled, { update(s.copy(directShareEnabled = it)) }, "Сохраняет предпочтение; публикация Android Direct Share shortcut ещё не реализована.")
        AyuToggle("Показывать материалы 18+", s.showAdultMedia, { update(s.copy(showAdultMedia = it)) }, "В Pulse пока нет классификатора возрастного контента.")
        AyuToggle("Отправка по Enter", s.sendByEnter, { update(s.copy(sendByEnter = it)) }, "Включает действие Send на экранной клавиатуре.")
        AyuChoice("Мера расстояния", s.distanceUnit, listOf("Автоматически", "Километры", "Мили"), { update(s.copy(distanceUnit = it)) })
    }
    AyuSection("Распознавание голоса") {
        AyuChoice("Язык распознавания", s.voiceRecognitionLanguage, listOf("Русский", "English", "Deutsch", "Автоматически"), { update(s.copy(voiceRecognitionLanguage = it)) })
        Text("Распознавание голосовых сообщений в Pulse зависит от доступного движка на устройстве. Язык сохраняется как предпочтение.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 17.dp, vertical = 10.dp))
    }
    AyuSection("Камера") {
        AyuChoice("Тип камеры", s.cameraType, listOf("Встроенная", "Camera X", "Системная камера"), { update(s.copy(cameraType = it)) })
        AyuChoice("Камера в видеосообщениях", s.videoCamera, listOf("Фронтальная", "Основная"), { update(s.copy(videoCamera = it)) })
        AyuToggle("Запоминать последнюю камеру", s.rememberLastCamera, { update(s.copy(rememberLastCamera = it)) })
        AyuToggle("Регулятор приближения", s.zoomControl, { update(s.copy(zoomControl = it)) })
        AyuToggle("Статичный зум", s.staticZoom, { update(s.copy(staticZoom = it)) })
    }
    AyuSection("Фото") {
        AyuToggle("Всегда отправлять в HD", s.sendHdPhotos, { update(s.copy(sendHdPhotos = it)) })
        AyuToggle("Скрыть плитку камеры", s.hideCameraTile, { update(s.copy(hideCameraTile = it)) })
    }
    AyuSection("Видео") {
        AyuChoice("Перемотка двойным нажатием", "${s.rewindSeconds} сек.", listOf("5 сек.", "10 сек.", "15 сек.", "20 сек.", "30 сек.", "60 сек."), { update(s.copy(rewindSeconds = it.removeSuffix(" сек.").toIntOrNull() ?: 10)) })
        AyuToggle("Предпочитать исходное качество", s.preferOriginalVideo, { update(s.copy(preferOriginalVideo = it)) })
        AyuToggle("Картинка-в-картинке по свайпу", s.pictureInPicture, { update(s.copy(pictureInPicture = it)) })
        AyuToggle("Включение звука кнопками громкости", s.volumeButtonsControlSound, { update(s.copy(volumeButtonsControlSound = it)) })
        AyuToggle("Автопауза", s.autoPause, { update(s.copy(autoPause = it)) }, "Приостанавливать воспроизведение, когда приложение свёрнуто или устройство заблокировано.")
    }
}

@Composable
private fun AyuPluginSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Инструменты Pulse") {
        AyuToggle("AI Chat", s.aiChatEnabled, { update(s.copy(aiChatEnabled = it)) }, "Показывать доступ к AI-инструментам там, где они поддерживаются.")
        AyuToggle("ИИ-функции в чатах", s.aiFunctions, { update(s.copy(aiFunctions = it)) })
        AyuToggle("Быстрые действия администратора", s.quickAdminActions, { update(s.copy(quickAdminActions = it)) })
    }
    AyuSection("Расширения") {
        Text("Отдельные плагины пока не подключены. Этот раздел оставлен для будущих интеграций; переключатели выше сохраняют ваши предпочтения.", color = AyuMuted, fontSize = 11.sp, modifier = Modifier.padding(17.dp))
    }
}

@Composable
private fun AyuOtherSettings(s: AyuSettings, update: (AyuSettings) -> Unit) {
    AyuSection("Профиль") {
        AyuToggle("Относительное время онлайна", s.relativeOnlineTime, { update(s.copy(relativeOnlineTime = it)) })
        AyuToggle("Скрыть номер телефона", s.hidePhoneNumber, { update(s.copy(hidePhoneNumber = it)) })
        AyuToggle("Показывать ID и DC", s.showIds, { update(s.copy(showIds = it)) })
    }
    AyuSection("Архив") {
        AyuToggle("Скрыть архив из списка чатов", s.hideArchiveFromList, { update(s.copy(hideArchiveFromList = it)) })
        AyuToggle("Открывать архив при вытягивании", s.openArchiveOnPull, { update(s.copy(openArchiveOnPull = it)) })
        AyuToggle("Отключить жест «Вернуть»", s.disableBackGesture, { update(s.copy(disableBackGesture = it)) })
    }
    AyuSection("О приложении") {
        Row(Modifier.fillMaxWidth().padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pulse Messenger", color = AyuText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Локальные настройки · версия приложения определяется сборкой", color = AyuMuted, fontSize = 11.sp)
            }
            Text("Pulse", color = AyuBlue, fontSize = 13.sp)
        }
    }
}
