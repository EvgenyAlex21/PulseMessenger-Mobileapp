package com.pulse.messenger.cloud

import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.PendingAlbumUploadState
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.EncryptedDraftSnapshot
import com.pulse.messenger.data.ScheduledMessagePolicy
import com.pulse.messenger.calls.WebRtcQualitySnapshot
import android.net.Uri
import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.ProfileRules
import com.pulse.messenger.data.SocialFeedPolicies
import com.pulse.messenger.data.StoryMediaPolicy
import com.pulse.messenger.data.StickerAssetPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.io.File
import java.text.SimpleDateFormat
import java.text.ParsePosition
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest


data class TurnCredentials(
    val urls: List<String>,
    val username: String,
    val credential: String,
    val ttlSeconds: Long = 3600L
)
data class ViewOnceClaimUi(val status: String, val leaseToken: String?)
data class CallNegotiationEvent(
    val id: Long,
    val senderId: String,
    val eventType: String,
    val negotiationId: String,
    val sdp: String?
)

sealed class AuthOutcome {
    data class SignedIn(val session: SupabaseSession) : AuthOutcome()
    data class NeedsEmailConfirmation(val message: String) : AuthOutcome()
    data class Failed(val message: String) : AuthOutcome()
}

data class CloudProfile(val id: String, val displayName: String, val username: String?)
data class FriendUi(val id: String, val displayName: String, val username: String?, val avatarUrl: String? = null)
data class FriendRequestUi(val requestId: String, val user: FriendUi, val incoming: Boolean)
data class SocialMediaUi(
    val url: String, val mimeType: String, val position: Int = 0,
    val durationMs: Long = 0L, val width: Int? = null, val height: Int? = null
)
data class SocialPostUi(
    val id: String, val authorId: String, val authorName: String, val username: String?,
    val body: String, val createdAt: String, val likes: Int, val likedByMe: Boolean,
    val mediaUrl: String? = null, val mediaType: String? = null,
    val mediaItems: List<SocialMediaUi> = emptyList(), val audience: String = "public",
    val postKind: String = "post", val repostOfId: String? = null,
    val originalAuthorName: String? = null, val originalBody: String? = null,
    val comments: Int = 0, val shares: Int = 0, val views: Int = 0,
    val hashtags: List<String> = emptyList(), val isFollowing: Boolean = false
)
data class SocialCommentUi(val id: String, val authorName: String, val username: String?, val body: String, val createdAt: String)
data class SocialHashtagUi(val tag: String, val postsCount: Int)
data class SocialMediaUpload(
    val fileName: String, val mimeType: String, val file: File,
    val durationMs: Long = 0L, val width: Int? = null, val height: Int? = null
)
data class SocialDailyAnalyticsUi(val day: String, val views: Int, val reach: Int)
data class SocialTopPostAnalyticsUi(val id: String, val body: String, val views: Int, val likes: Int)
data class SocialClipCreatorInsightUi(val clipId: String, val body: String, val views: Long, val uniqueViewers: Long, val watchTimeMs: Long, val averageCompletion: Double, val completions: Long, val skips: Long)
data class SocialAnalyticsUi(
    val postsCount: Int, val viewsCount: Int, val reachCount: Int, val likesCount: Int,
    val commentsCount: Int, val sharesCount: Int,
    val daily: List<SocialDailyAnalyticsUi>, val topPosts: List<SocialTopPostAnalyticsUi>,
    val followersTotal: Int = 0, val paidSubscribers: Int = 0, val tipRevenueMinor: Long = 0L,
    val tipCurrency: String = "EUR", val followerSources: List<Pair<String, Int>> = emptyList(),
    val engagementRate: Double = 0.0, val averageClipWatchRatio: Double = 0.0,
    val clipCompletionRate: Double = 0.0, val clipWatchTimeMs: Long = 0L,
    val netFollowerGrowth: Int = 0, val periodDays: Int = 30
)
data class SocialModerationReportUi(
    val id: String, val postId: String, val postBody: String, val authorName: String,
    val reason: String, val details: String, val reporterName: String, val createdAt: String, val status: String
)
data class StoryUi(
    val id: String, val authorId: String, val authorName: String, val username: String?,
    val mediaUrl: String, val mediaType: String, val createdAt: String, val expiresAt: String,
    val viewedByMe: Boolean, val viewsCount: Int, val caption: String = "",
    val audience: String = "friends", val isMine: Boolean = false, val overlayData: JSONObject = JSONObject(),
    val reactionsCount: Int = 0, val myReaction: String? = null
)
data class StoryReplyUi(val id: String, val authorId: String, val authorName: String, val username: String?, val body: String, val createdAt: String)
data class StoryViewerUi(val userId: String, val displayName: String, val username: String?, val viewedAt: String)
data class StoryArchiveUi(val id: String, val mediaUrl: String, val mediaType: String, val createdAt: String, val expiresAt: String, val caption: String, val audience: String, val viewsCount: Int)
data class StickerPackUi(val id: String, val title: String, val description: String, val creatorId: String?, val creatorName: String, val isPublic: Boolean, val isInstalled: Boolean, val stickerCount: Int)
data class StickerUi(val id: String, val packId: String, val mediaUrl: String, val mimeType: String, val width: Int, val height: Int, val emoji: String?, val isFavorite: Boolean, val sortOrder: Int, val isPublic: Boolean = true)
data class StickerMediaUi(val mediaUrl:String,val mimeType:String,val width:Int,val height:Int)
data class MusicTrackUi(val id:String,val ownerId:String,val title:String,val artist:String,val album:String?,val mimeType:String,val durationMs:Long,val mediaUrl:String,val isFavorite:Boolean=false,val isPublic:Boolean=false)
data class MusicPlaylistUi(val id:String,val title:String,val isPublic:Boolean,val trackCount:Int)
data class BusinessProfileUi(
    val id:String, val publicName:String, val description:String, val email:String, val phone:String,
    val website:String, val timezone:String, val currency:String, val isPublished:Boolean
)
data class BusinessProductUi(
    val id:String, val title:String, val description:String, val productType:String,
    val priceMinor:Long, val currency:String, val billingInterval:String?, val isActive:Boolean, val isPublic:Boolean,
    val businessId:String? = null
)
data class BusinessAssignmentUi(
    val id:String, val chatId:String, val operatorId:String?, val status:String, val priority:Int, val updatedAt:String?
)
data class BusinessQuickReplyUi(val id:String,val shortcut:String,val title:String,val body:String)
data class BusinessTemplateUi(val id:String,val name:String,val locale:String,val body:String,val category:String,val status:String)
data class BusinessAutoReplyUi(val id:String,val trigger:String,val keyword:String,val body:String,val enabled:Boolean,val activeFrom:String?,val activeUntil:String?,val weekdays:List<Int>)
data class BusinessLabelUi(val id:String,val name:String,val color:String)
data class BusinessHourUi(val weekday:Int,val opensAt:String?,val closesAt:String?,val isClosed:Boolean)
data class BusinessPaymentUi(
    val id:String,val paymentType:String,val amountMinor:Long,val currency:String,val status:String,
    val description:String,val createdAt:String
)
data class BusinessAnalyticsUi(
    val days:Int,val currency:String,val views:Long,val conversations:Long,val resolved:Long,val orders:Long,
    val revenueMinor:Long,val daily:List<BusinessAnalyticsDayUi>,
    val paidPayments:Long=0,val refundMinor:Long=0,val grossRevenueMinor:Long=0,val netRevenueMinor:Long=0,
    val viewToConversationRate:Double=0.0,val conversationToOrderRate:Double=0.0,val orderToPaidRate:Double=0.0,val disputes:Long=0,
    val refundCount:Long=0,val refundPending:Long=0,val refundFailed:Long=0,val openDisputes:Long=0,val disputesWon:Long=0,val disputesLost:Long=0,
    val payoutsPending:Long=0,val payoutsPaid:Long=0,val payoutsFailed:Long=0,val payoutRecent:List<BusinessPayoutUi> = emptyList(),
    val slaOpenAssignments:Long=0,val slaFirstResponseBreached:Long=0,val slaResolutionBreached:Long=0,
    val slaAverageFirstResponseMinutes:Double=0.0,val slaAverageResolutionMinutes:Double=0.0
)
data class BusinessSlaPolicyUi(val firstResponseMinutes:Int=15,val resolutionMinutes:Int=480)
data class BusinessPayoutUi(val eventType:String,val status:String,val amountMinor:Long,val currency:String,val occurredAt:String)
data class BusinessCrmHealthUi(
    val connectionId:String,val connectionName:String,val enabled:Boolean,val pendingJobs:Long,val failedJobs:Long,val sentJobs:Long,val lastSentAt:String?
)
data class BusinessAnalyticsDayUi(
    val day:String,val views:Long,val conversations:Long,val resolved:Long,val orders:Long,val revenueMinor:Long
)
data class BusinessApiKeyUi(val id:String,val keyPrefix:String,val scopes:List<String>,val lastUsedAt:String?,val createdAt:String)
data class CreatedBusinessApiKeyUi(val id:String,val token:String,val keyPrefix:String)
data class HistoryStagedMediaUi(
    val sourcePath:String,val stagingPath:String,val messageSourceId:String,val fileName:String,val mimeType:String,val sizeBytes:Long
)
data class HistoryImportResultUi(val jobId:String,val chats:Int,val messages:Int,val attachments:Int,val missingMedia:Int)
data class GifSearchItem(val id:String,val title:String,val mediaUrl:String,val mimeType:String)
data class ChannelUi(val id: String, val title: String, val description: String, val ownerName: String, val isMember: Boolean, val membersCount: Int, val canPost: Boolean, val isPrivate: Boolean = false, val subscriptionRequired: Boolean = false)
data class ChannelMediaUi(val url: String, val mimeType: String)
data class ChannelUpload(val fileName: String, val mimeType: String, val bytes: ByteArray)
data class ChannelPollOptionUi(val id: String, val text: String, val votes: Int, val votedByMe: Boolean)
data class ChannelPollUi(val id: String, val question: String, val isClosed: Boolean, val options: List<ChannelPollOptionUi>, val myOptionId: String?)
data class ChannelMessageUi(
    val id: String, val authorName: String, val body: String, val createdAt: String, val isPinned: Boolean = false,
    val mediaItems: List<ChannelMediaUi> = emptyList(), val reactionsCount: Int = 0, val likedByMe: Boolean = false,
    val commentsCount: Int = 0, val viewsCount: Int = 0, val forwardsCount: Int = 0, val poll: ChannelPollUi? = null
)
data class ChannelMemberUi(val userId: String, val displayName: String, val username: String?, val role: String)
data class ChannelCommentUi(val id: String, val authorName: String, val username: String?, val body: String, val createdAt: String, val parentCommentId: String?)
data class ChannelScheduledPostUi(val id: String, val body: String, val scheduledAt: String, val authorName: String)
data class CloudScheduledMessageUi(val id: String, val body: String, val scheduledAtEpochMs: Long, val status: String, val lastError: String?, val clientMessageId: String)
data class ChannelAdminActionUi(val actorName: String, val targetName: String, val action: String, val details: String?, val createdAt: String)
data class ChannelDailyStatUi(val day: String, val followers: Int, val views: Int, val forwards: Int, val joins: Int = followers, val leaves: Int = 0)
data class ChannelTopPostStatUi(val id: String, val body: String, val views: Int, val forwards: Int)
data class ChannelJoinSourceUi(val source: String, val count: Int)
data class ChannelStatisticsUi(
    val followersCount: Int, val postsCount: Int, val viewsTotal: Int, val forwardsTotal: Int,
    val daily: List<ChannelDailyStatUi>, val topPosts: List<ChannelTopPostStatUi>,
    val uniqueReach: Int = 0, val activeMembers7d: Int = 0, val retention7d: Double = 0.0,
    val joinSources: List<ChannelJoinSourceUi> = emptyList()
)
data class CommunityAnalyticsUi(val members: Int, val groups: Int, val channels: Int, val groupMessages30d: Int, val channelPosts30d: Int, val activeMembers30d: Int)
data class CreatorSubscriptionTierUi(val id:String,val creatorId:String,val title:String,val description:String,val amountMinor:Long,val currency:String,val interval:String,val isActive:Boolean)
data class ChannelSubscriptionTierUi(val id:String,val channelId:String,val title:String,val description:String,val amountMinor:Long,val currency:String,val interval:String,val isActive:Boolean)
data class ChannelInviteResolutionUi(val channelId:String,val title:String,val description:String,val subscriptionRequired:Boolean,val isMember:Boolean)
data class CreatorMonetizationSettingsUi(val enabled:Boolean,val minTipMinor:Long,val currency:String)
data class AppNotificationUi(val id: String, val type: String, val title: String, val body: String, val targetId: String?, val isRead: Boolean, val createdAt: String)
data class NotificationMasterSettingUi(
    val enabled: Boolean,
    val updatedAtEpochMs: Long
)

data class NotificationPreferenceUi(
    val eventType: String,
    val enabled: Boolean,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    /** 1 = low, 2 = normal, 3 = high. */
    val importance: Int = 3
)
data class NotificationQuietHoursUi(
    val enabled: Boolean = false,
    val startTime: String = "22:00",
    val endTime: String = "07:00",
    /** Monday is bit 0; Sunday is bit 6. */
    val daysMask: Int = 127,
    val allowCalls: Boolean = true,
    val allowHighPriority: Boolean = false,
    val timeZone: String = "UTC"
)
data class GroupMemberUi(
    val userId: String, val displayName: String, val username: String?, val role: String,
    val joinedAt: String, val mutedUntil: String? = null
)
data class GroupPollOptionUi(val id: String, val text: String, val votes: Int, val votedByMe: Boolean)
data class GroupPollUi(val id: String, val question: String, val createdBy: String, val createdAt: String, val isClosed: Boolean, val options: List<GroupPollOptionUi>, val isAnonymous: Boolean = false)
data class GroupEventUi(val id: String, val title: String, val description: String, val startsAt: String, val createdBy: String, val createdAt: String, val goingCount: Int = 0, val maybeCount: Int = 0, val declinedCount: Int = 0, val myStatus: String = "")
data class GroupAdminActionUi(
    val actorName: String, val targetName: String, val action: String, val createdAt: String, val details: String?
)
data class GroupPermissionsUi(
    val membersCanSend: Boolean = true,
    val adminsCanEditInfo: Boolean = true,
    val adminsCanPin: Boolean = true,
    val membersCanSendMedia: Boolean = true,
    val membersCanCreateTopics: Boolean = true,
    val membersCanInvite: Boolean = false,
    val requireJoinApproval: Boolean = false,
    val slowModeSeconds: Int = 0,
    val maxMessagesPer10Seconds: Int = 8,
    val antiSpamEnabled: Boolean = true
)
data class GroupTopicUi(
    val id: String, val title: String, val description: String, val createdBy: String,
    val createdAt: String, val isClosed: Boolean, val messageCount: Long, val lastMessageAt: String?,
    val notificationMode: String = "all", val isPinned: Boolean = false, val unreadCount: Long = 0L
)
data class GroupJoinRequestUi(val id: String, val userId: String, val displayName: String, val username: String?, val createdAt: String)
data class GroupInviteUi(val id: String, val createdAt: String, val expiresAt: String, val maxUses: Int, val usesCount: Int, val revokedAt: String?)
data class GroupMemberPermissionUi(val canSendMessages: Boolean, val canSendMedia: Boolean, val canCreateTopics: Boolean, val canInvite: Boolean)
data class GroupReportUi(
    val id: String, val messageId: String?, val reportedUserId: String?, val reporterName: String,
    val reportedUserName: String?, val reason: String, val details: String, val status: String,
    val createdAt: String, val reviewNote: String = ""
)
data class SavedGlobalSearchCloudUi(
    val query: String,
    val fromDate: String?,
    val toDate: String?,
    val author: String,
    val messageType: String,
    val minSizeMb: String,
    val maxSizeMb: String,
    val sortMode: String
)
data class GlobalSearchResultUi(
    val type: String, val id: String, val title: String, val subtitle: String,
    val preview: String, val createdAt: String, val parentId: String?
)
data class CloudUserProfile(
    val id: String,
    val displayName: String,
    val username: String?,
    val bio: String?,
    val avatarUrl: String?
)
data class BlockedUserUi(val id: String, val displayName: String, val username: String?, val avatarUrl: String?, val blockedAt: String)
data class MessagingPrivacyUi(val whoCanMessageFirst: String = "everyone", val allowPhoneDiscovery: Boolean = false)
data class PresencePrivacy(val showOnlineStatus: Boolean = true, val showLastSeen: Boolean = true)
data class PasskeyChallengeUi(val challengeId: String, val options: JSONObject)
data class PasskeyUi(val id: String, val friendlyName: String, val createdAt: String, val lastUsedAt: String?)

data class MfaFactorUi(
    val id: String,
    val factorType: String,
    val friendlyName: String,
    val status: String,
    val createdAt: String,
    val lastChallengedAt: String?
)

data class MfaAssuranceUi(
    val currentLevel: String,
    val nextLevel: String,
    val verifiedFactors: List<MfaFactorUi>,
    val factors: List<MfaFactorUi> = verifiedFactors
) {
    val requiresSecondFactor: Boolean get() = currentLevel != "aal2" && nextLevel == "aal2"
}

data class TotpEnrollmentUi(
    val factorId: String,
    val friendlyName: String,
    val qrCodeSvg: String,
    val secret: String,
    val uri: String
)
data class DeviceProofEnrollmentUi(
    val deviceId: String,
    val deviceProofId: String,
    val fingerprint: String,
    val status: String
)

data class DeviceProofUi(
    val id: String,
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val appVersion: String,
    val fingerprint: String,
    val status: String,
    val createdAt: String,
    val lastSeenAt: String,
    val isCurrent: Boolean
)

data class AuthSessionUi(
    val sessionId: String,
    val deviceName: String,
    val platform: String,
    val appVersion: String?,
    val createdAt: String,
    val lastSeenAt: String,
    val isCurrent: Boolean
)

data class LinkedDeviceUi(
    val id: String, val deviceProofId: String, val deviceName: String, val platform: String,
    val appVersion: String, val fingerprint: String, val linkedAt: String, val lastSeenAt: String,
    val isCurrent: Boolean, val status: String
)
data class DeviceSyncTargetUi(
    val linkedDeviceId: String, val deviceProofId: String, val deviceName: String,
    val platform: String, val appVersion: String, val syncPublicKey: String,
    val syncKeyFingerprint: String, val proofPublicKey: String, val syncKeySignature: String,
    val isCurrent: Boolean, val lastSeenAt: String
)
data class DeviceSyncEnvelopeUi(
    val id: String, val senderDeviceProofId: String, val senderDeviceName: String,
    val senderSyncPublicKey: String, val senderProofPublicKey: String, val senderSyncKeySignature: String,
    val syncKind: String, val revision: Long, val encryptedPayload: String, val payloadSha256: String
)
data class BotTeamMemberUi(val userId: String, val username: String, val displayName: String, val role: String, val createdAt: String)
data class BotAnalyticsUi(val days: Int, val updates: Int, val messages: Int, val callbacks: Int, val inlineQueries: Int, val memberships: Int, val activeUsers: Int)
data class BotInlineResultUi(val id: String, val title: String, val description: String, val messageText: String)
data class CommunityHierarchyUi(val id: String, val parentCommunityId: String?, val title: String, val role: String, val depth: Int, val order: Int, val isPrivate: Boolean)
data class CommunityMemberUi(val userId: String, val username: String, val displayName: String, val role: String)
data class CommunityAuditUi(val id: Long, val actorId: String?, val action: String, val targetUserId: String?, val details: JSONObject, val createdAt: String)
data class DevicePairingUi(val pairingId: String, val pairSecret: String, val approvalNonce: String, val expiresAt: String) {
    val qrPayload: String get() = "pulse://link?pairing_id=$pairingId&pair_secret=$pairSecret"
}
data class DevicePairingRequestUi(
    val requestId: String, val pairingId: String, val targetDeviceProofId: String, val deviceName: String,
    val platform: String, val appVersion: String, val fingerprint: String, val approvalNonce: String, val createdAt: String
)
data class BotUi(val id: String, val name: String, val username: String, val description: String, val startMessage: String, val enabled: Boolean, val createdAt: String, val tokenPrefix: String?, val lastUsedAt: String?, val accessRole: String = "owner")
data class CommunityChildUi(val kind: String, val id: String, val title: String, val displayOrder: Int)
data class PublicCommunityUi(val id: String, val title: String, val description: String, val membersCount: Int, val groupsCount: Int, val channelsCount: Int)
data class CreatedBotUi(val id: String, val name: String, val username: String, val token: String, val createdAt: String)
data class MiniAppUi(val id: String, val title: String, val description: String, val origin: String, val launchPath: String, val permissions: List<String>, val isPublic: Boolean, val ownerId: String, val developerContact: String = "", val privacyPolicyUrl: String = "", val termsUrl: String = "", val iconUrl: String = "")
data class MiniAppLaunchUi(val launchId: String, val token: String, val origin: String, val launchPath: String, val expiresInSeconds: Int, val permissions: List<String>)
data class CommunityUi(val id: String, val title: String, val description: String, val role: String, val membersCount: Int, val groupsCount: Int, val channelsCount: Int, val isPrivate: Boolean, val inviteCode: String?)
data class LiveLocationUi(
    val sessionId: String, val userId: String, val displayName: String, val latitude: Double, val longitude: Double,
    val accuracyMeters: Double?, val updatedAt: String, val expiresAt: String, val label: String
)
data class LiveLocationRoutePointUi(val sessionId: String, val latitude: Double, val longitude: Double, val accuracyMeters: Double?, val recordedAt: String)

data class PasswordUpdateState(
    /** A fresh token pair, when the current Supabase session survived password rotation. */
    val session: SupabaseSession?,
    /** True when password changed but the client must authenticate again. */
    val reauthenticationRequired: Boolean
)

data class ChatRetentionSettings(val ttlSeconds: Long = 0L, val startFrom: String = "after_read")
data class OfflineChatOperationResult(val status: String, val revision: Long)

/** Stable cursor for deterministic message history pagination. */
data class MessageHistoryCursor(val createdAt: String, val messageId: String) {
    init { require(createdAt.isNotBlank() && messageId.isNotBlank()) }
}

data class GatewayResult<T>(val value: T? = null, val error: String? = null, val statusCode: Int? = null) {
    val isSuccess: Boolean get() = error == null && value != null
}

/** Supabase REST/Auth client. The publishable/anon key is public; never put service_role here. */
class SupabaseGateway(
    private val projectUrl: String,
    private val publishableKey: String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    private val mediaUploadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.MINUTES)
        .writeTimeout(3, TimeUnit.MINUTES)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val messageSequence = AtomicLong(1)
    private val typingSequence = AtomicLong(1000)

    private companion object {
        const val TUS_THRESHOLD_BYTES = 6 * 1024 * 1024
        const val TUS_CHUNK_BYTES = 6 * 1024 * 1024L
        const val MAX_WEBAUTHN_FIELD_LENGTH = 131072
        const val MAX_WEBAUTHN_CREDENTIAL_JSON_LENGTH = 262144
    }

    val isConfigured: Boolean
        get() = SupabaseConfigPolicy.isValidProjectUrl(projectUrl) &&
            SupabaseConfigPolicy.isValidPublishableKey(publishableKey, legacyPublishableKeyRole())

    private fun legacyPublishableKeyRole(): String? = runCatching {
        val payload = publishableKey.trim().split('.').getOrNull(1) ?: return null
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        JSONObject(String(decoded, Charsets.UTF_8)).optString("role").takeIf { it.isNotBlank() }
    }.getOrNull()

    suspend fun signIn(email: String, password: String): AuthOutcome = withContext(Dispatchers.IO) {
        if (!AuthInputPolicy.isValidEmail(email) || password.isBlank()) {
            return@withContext AuthOutcome.Failed("Введите корректный адрес электронной почты и пароль.")
        }
        if (!isConfigured) return@withContext AuthOutcome.Failed("Конфигурация Supabase некорректна. Проверьте HTTPS URL и publishable/anon key.")
        val body = JSONObject().put("email", email.trim()).put("password", password)
        val response = request("POST", "auth/v1/token?grant_type=password", body = body)
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Сервер не вернул токен сессии.")
        AuthOutcome.SignedIn(session)
    }

    suspend fun signUp(email: String, password: String, displayName: String, redirectUri: String? = null): AuthOutcome = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext AuthOutcome.Failed("Конфигурация Supabase некорректна. Проверьте HTTPS URL и publishable/anon key.")
        if (!isValidEmail(email)) return@withContext AuthOutcome.Failed("Введите корректный адрес электронной почты.")
        if (!AuthInputPolicy.isValidPassword(password)) return@withContext AuthOutcome.Failed("Пароль должен содержать не менее 8 символов.")
        if (!AuthInputPolicy.isValidDisplayName(displayName)) return@withContext AuthOutcome.Failed("Имя должно содержать от 2 до 80 символов.")
        if (redirectUri != null && !AuthRedirectPolicy.isAllowed(redirectUri)) {
            return@withContext AuthOutcome.Failed("Недопустимый адрес возврата после регистрации.")
        }
        val body = JSONObject()
            .put("email", email.trim())
            .put("password", password)
            .put("data", JSONObject().put("display_name", displayName.trim()))
        val signupPath = "auth/v1/signup" + redirectUri?.takeIf { it.isNotBlank() }?.let { "?redirect_to=${enc(it)}" }.orEmpty()
        val response = request("POST", signupPath, body = body)
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
        if (session != null) {
            val profile = upsertProfile(session, displayName.trim())
            if (profile.first !in 200..299) {
                AuthOutcome.Failed("Аккаунт создан и подтверждён, но профиль не сохранился. Войдите повторно и завершите настройку профиля.")
            } else AuthOutcome.SignedIn(session)
        } else {
            AuthOutcome.NeedsEmailConfirmation("Аккаунт создан. Подтвердите адрес электронной почты по ссылке из письма, затем войдите.")
        }
    }

    suspend fun requestPasswordRecovery(email: String, redirectUri: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext GatewayResult(error = "Сначала настройте Supabase.")
        if (!isValidEmail(email)) return@withContext GatewayResult(error = "Введите корректный адрес электронной почты.")
        if (!AuthRedirectPolicy.isAllowed(redirectUri)) return@withContext GatewayResult(error = "Недопустимый адрес возврата после восстановления пароля.")
        val response = request("POST", "auth/v1/recover?redirect_to=${enc(redirectUri)}", body = JSONObject().put("email", email.trim()))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = Unit)
    }

    suspend fun resendSignupConfirmation(email: String, redirectUri: String? = null): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext GatewayResult(error = "Сначала настройте Supabase.")
        if (!isValidEmail(email)) return@withContext GatewayResult(error = "Введите корректный адрес электронной почты.")
        if (redirectUri != null && !AuthRedirectPolicy.isAllowed(redirectUri)) {
            return@withContext GatewayResult(error = "Недопустимый адрес возврата после подтверждения почты.")
        }
        val body = JSONObject().put("type", "signup").put("email", email.trim())
        redirectUri?.takeIf { it.isNotBlank() }?.let { body.put("options", JSONObject().put("email_redirect_to", it)) }
        val response = request("POST", "auth/v1/resend", body = body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = Unit)
    }

    suspend fun verifyEmailToken(tokenHash: String, type: String): AuthOutcome = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
        if (tokenHash.isBlank() || type !in setOf("signup", "recovery", "email", "invite", "magiclink")) {
            return@withContext AuthOutcome.Failed("Ссылка подтверждения недействительна или устарела.")
        }
        val response = request("POST", "auth/v1/verify", body = JSONObject().put("token_hash", tokenHash).put("type", type))
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Подтверждение выполнено, но сервер не вернул сессию. Попробуйте войти.")
        AuthOutcome.SignedIn(session)
    }

    suspend fun sessionFromCallbackTokens(accessToken: String, refreshToken: String): AuthOutcome = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
        if (accessToken.isBlank() || refreshToken.isBlank()) return@withContext AuthOutcome.Failed("Callback не содержит полный набор токенов.")
        val response = request("GET", "auth/v1/user", accessTokenOverride = accessToken)
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseUserAndTokens(response.second, accessToken, refreshToken)
            ?: return@withContext AuthOutcome.Failed("Сервер вернул некорректный профиль для callback.")
        AuthOutcome.SignedIn(session)
    }

    suspend fun updatePassword(session: SupabaseSession, newPassword: String): GatewayResult<PasswordUpdateState> = withContext(Dispatchers.IO) {
        if (!AuthInputPolicy.isValidPassword(newPassword)) return@withContext GatewayResult(error = "Новый пароль должен содержать не менее 8 символов.")
        val response = request("PUT", "auth/v1/user", session = session, body = JSONObject().put("password", newPassword))
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        }
        // Password changes can terminate Auth sessions. Do not race a direct token refresh
        // against the process-wide refresh coordinator; require a fresh sign-in after recovery.
        GatewayResult(value = PasswordUpdateState(
            session = null,
            reauthenticationRequired = true
        ))
    }

    suspend fun requestPhoneOtp(
        phone: String,
        createUser: Boolean = false,
        displayName: String? = null
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext GatewayResult(error = "Конфигурация Supabase некорректна.")
        if (createUser && !AuthInputPolicy.isValidDisplayName(displayName.orEmpty())) {
            return@withContext GatewayResult(error = "Для регистрации укажите имя длиной 2–80 символов.")
        }
        val normalized = AuthInputPolicy.normalizePhone(phone)
        if (!AuthInputPolicy.isValidPhone(normalized)) {
            return@withContext GatewayResult(error = "Введите номер в международном формате, например +31612345678.")
        }
        val body = JSONObject().put("phone", normalized).put("create_user", createUser)
        if (createUser) body.put("data", JSONObject().put("display_name", displayName.orEmpty().trim()))
        val response = request("POST", "auth/v1/otp", body = body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = Unit)
    }

    suspend fun verifyPhoneOtp(phone: String, token: String, displayName: String = ""): AuthOutcome = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
        val normalized = AuthInputPolicy.normalizePhone(phone)
        if (displayName.isNotBlank() && !AuthInputPolicy.isValidDisplayName(displayName)) {
            return@withContext AuthOutcome.Failed("Имя должно содержать от 2 до 80 символов.")
        }
        if (!AuthInputPolicy.isValidPhone(normalized) || !AuthInputPolicy.isValidOtp(token)) {
            return@withContext AuthOutcome.Failed("Проверьте номер телефона и SMS-код.")
        }
        val response = request("POST", "auth/v1/verify", body = JSONObject()
            .put("phone", normalized)
            .put("token", token.trim())
            .put("type", "sms"))
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Supabase не вернул токен сессии после проверки номера.")
        if (displayName.isNotBlank()) {
            val profile = upsertProfile(session, displayName.trim())
            if (profile.first !in 200..299) {
                return@withContext AuthOutcome.Failed("Телефон подтверждён, но профиль не сохранился. Войдите по SMS повторно и завершите настройку профиля.")
            }
        }
        AuthOutcome.SignedIn(session)
    }

    fun beginOAuth(provider: String, redirectUri: String, store: OAuthPkceStore): GatewayResult<String> {
        val normalizedProvider = provider.lowercase(Locale.ROOT)
        if (normalizedProvider !in setOf("google", "apple")) return GatewayResult(error = "Поддерживаются Google и Apple.")
        if (!isConfigured) return GatewayResult(error = "Сначала настройте Supabase.")
        if (!AuthRedirectPolicy.isAllowed(redirectUri)) return GatewayResult(error = "Недопустимый адрес возврата после OAuth-входа.")
        return runCatching {
            val random = ByteArray(48).also { SecureRandom().nextBytes(it) }
            val verifier = Base64.encodeToString(random, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val challenge = Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            check(store.write(OAuthPkceState(verifier = verifier, createdAtEpochMillis = System.currentTimeMillis(), provider = normalizedProvider))) {
                "Не удалось безопасно сохранить данные OAuth-входа."
            }
            // Supabase Auth owns OAuth state/CSRF for the external provider flow. Do not override its `state` parameter.
            val url = projectUrl.trimEnd('/') + "/auth/v1/authorize" +
                "?provider=${enc(normalizedProvider)}" +
                "&redirect_to=${enc(redirectUri)}" +
                "&code_challenge=${enc(challenge)}" +
                "&code_challenge_method=s256"
            GatewayResult(value = url)
        }.getOrElse { GatewayResult(error = it.message ?: "Не удалось подготовить OAuth-вход.") }
    }

    suspend fun completeOAuthCallback(code: String, store: OAuthPkceStore): AuthOutcome = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
        if (code.isBlank()) return@withContext AuthOutcome.Failed("OAuth callback не содержит authorization code.")
        val pending = store.consume() ?: return@withContext AuthOutcome.Failed("Сессия входа истекла. Повторите вход.")
        val response = request("POST", "auth/v1/token?grant_type=pkce", body = JSONObject()
            .put("auth_code", code)
            .put("code_verifier", pending.verifier))
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Провайдер не вернул токен сессии.")
        AuthOutcome.SignedIn(session)
    }

    /** Starts a native WebAuthn registration ceremony. Supabase validates the signed credential. */
    suspend fun passkeyRegistrationOptions(session: SupabaseSession): GatewayResult<PasskeyChallengeUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "auth/v1/passkeys/registration/options", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase вернул некорректные параметры passkey.")
        val challengeId = json.optString("challenge_id")
        val options = json.optJSONObject("options")
        if (!PasskeyInputPolicy.isValidOpaqueId(challengeId) || options == null || !hasValidRegistrationOptions(options)) {
            GatewayResult(error = "Supabase вернул неполные или некорректные параметры регистрации passkey.")
        } else GatewayResult(value = PasskeyChallengeUi(challengeId, options))
    }

    suspend fun verifyPasskeyRegistration(
        session: SupabaseSession,
        challengeId: String,
        credentialResponseJson: String
    ): GatewayResult<PasskeyUi> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
            return@withContext GatewayResult(error = "Сценарий регистрации passkey истёк или имеет некорректный идентификатор. Повторите попытку.")
        }
        val credential = parsePasskeyCredential(credentialResponseJson, registration = true)
            ?: return@withContext GatewayResult(error = "Android вернул неполный или некорректный ответ регистрации passkey.")
        val response = request("POST", "auth/v1/passkeys/registration/verify", session = session,
            body = JSONObject().put("challenge_id", challengeId).put("credential", credential))
        if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase не вернул данные созданного passkey.")
        val id = json.optString("id")
        if (!PasskeyInputPolicy.isValidOpaqueId(id)) {
            return@withContext GatewayResult(error = "Supabase подтвердил регистрацию без корректного идентификатора ключа.")
        }
        GatewayResult(value = PasskeyUi(id, json.optString("friendly_name", "Ключ доступа"),
            json.optString("created_at"), json.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" }))
    }

    /** Authentication challenge is intentionally anonymous; the passkey identifies the account. */
    suspend fun passkeyAuthenticationOptions(): GatewayResult<PasskeyChallengeUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "auth/v1/passkeys/authentication/options", body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase вернул некорректные параметры passkey.")
        val challengeId = json.optString("challenge_id")
        val options = json.optJSONObject("options")
        if (!PasskeyInputPolicy.isValidOpaqueId(challengeId) || options == null || !hasValidAuthenticationOptions(options)) {
            GatewayResult(error = "Supabase вернул неполные или некорректные параметры входа с passkey.")
        } else GatewayResult(value = PasskeyChallengeUi(challengeId, options))
    }

    suspend fun verifyPasskeyAuthentication(challengeId: String, credentialResponseJson: String): AuthOutcome = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
            return@withContext AuthOutcome.Failed("Сценарий входа с passkey истёк. Начните вход заново.")
        }
        val credential = parsePasskeyCredential(credentialResponseJson, registration = false)
            ?: return@withContext AuthOutcome.Failed("Android вернул неполный или некорректный ответ входа с passkey.")
        val response = request("POST", "auth/v1/passkeys/authentication/verify", body = JSONObject()
            .put("challenge_id", challengeId).put("credential", credential))
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(passkeyErrorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Supabase не вернул сессию после входа с passkey.")
        AuthOutcome.SignedIn(session)
    }

    suspend fun listPasskeys(session: SupabaseSession): GatewayResult<List<PasskeyUi>> = withContext(Dispatchers.IO) {
        val response = request("GET", "auth/v1/passkeys", session = session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase вернул некорректный список ключей.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id")
            PasskeyUi(id, row.optString("friendly_name", "Ключ доступа").ifBlank { "Ключ доступа" },
                row.optString("created_at"), row.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" })
                .takeIf { PasskeyInputPolicy.isValidOpaqueId(it.id) }
        })
    }

    /** Lists Auth MFA factors and reads the AAL claim issued by Supabase Auth. */
    suspend fun loadMfaAssurance(session: SupabaseSession): GatewayResult<MfaAssuranceUi> = withContext(Dispatchers.IO) {
        val response = request("GET", "auth/v1/factors", session = session)
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = "Не удалось проверить второй фактор входа: ${errorMessage(response.second)}", statusCode = response.first)
        }
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase вернул некорректный список факторов безопасности.")
        val rows = if (json.has("all")) {
            json.optJSONArray("all")
                ?: return@withContext GatewayResult(error = "Supabase вернул поле all в неожиданном формате. Вход закрыт до проверки MFA.")
        } else {
            // Compatibility fallback for older Auth responses. A valid JSON object
            // without any recognized factor collection must not be interpreted as
            // an account with no MFA, otherwise a malformed response could bypass
            // the client-side second-factor gate.
            if (!json.has("totp") && !json.has("phone")) {
                return@withContext GatewayResult(error = "Ответ Supabase не содержит списка MFA-факторов. Вход закрыт до проверки безопасности.")
            }
            JSONArray().apply {
                listOf("totp", "phone").forEach { key ->
                    if (!json.has(key)) return@forEach
                    val typed = json.optJSONArray(key)
                        ?: return@withContext GatewayResult(error = "Список MFA-факторов Supabase имеет некорректный формат. Вход закрыт.")
                    for (index in 0 until typed.length()) {
                        val item = typed.optJSONObject(index)
                            ?: return@withContext GatewayResult(error = "В ответе Supabase найден некорректный MFA-фактор. Вход закрыт.")
                        put(item)
                    }
                }
            }
        }
        val factors = mutableListOf<MfaFactorUi>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index)
                ?: return@withContext GatewayResult(error = "Supabase вернул пустой или некорректный MFA-фактор. Вход временно закрыт до проверки безопасности.")
            val id = row.optString("id")
            val type = row.optString("factor_type", row.optString("type")).lowercase(Locale.ROOT)
            val status = row.optString("status").lowercase(Locale.ROOT)
            if (status !in setOf("verified", "unverified")) {
                return@withContext GatewayResult(error = "Supabase вернул неизвестное состояние MFA-фактора. Вход временно закрыт до проверки конфигурации.")
            }
            if (status == "verified" && (!PasskeyInputPolicy.isValidOpaqueId(id) || type !in setOf("totp", "phone"))) {
                return@withContext GatewayResult(error = "Найден подтверждённый MFA-фактор неподдерживаемого типа или с некорректным ID. Вход закрыт, чтобы не обходить второй фактор.")
            }
            if (!PasskeyInputPolicy.isValidOpaqueId(id) || type !in setOf("totp", "phone")) continue
            factors += MfaFactorUi(
                id = id,
                factorType = type,
                friendlyName = row.optString("friendly_name").ifBlank { if (type == "totp") "Authenticator app" else "Phone" },
                status = status,
                createdAt = row.optString("created_at"),
                lastChallengedAt = row.optString("last_challenged_at").takeIf { it.isNotBlank() && it != "null" }
            )
        }
        val current = jwtClaims(session.accessToken)?.optString("aal")?.takeIf { it in setOf("aal1", "aal2") } ?: "aal1"
        val next = if (factors.any { it.status == "verified" }) "aal2" else "aal1"
        GatewayResult(value = MfaAssuranceUi(current, next, factors.filter { it.status == "verified" }, factors.toList()))
    }

    /** Starts TOTP enrolment. The returned secret is shown once and is never persisted by the app. */
    suspend fun enrollTotpFactor(session: SupabaseSession, friendlyName: String): GatewayResult<TotpEnrollmentUi> = withContext(Dispatchers.IO) {
        val safeName = friendlyName.trim().replace(Regex("\\s+"), " ")
        if (safeName.length !in 1..80 || safeName.any(Char::isISOControl)) {
            return@withContext GatewayResult(error = "Название второго фактора должно содержать от 1 до 80 символов.")
        }
        val response = request("POST", "auth/v1/factors", session = session, body = JSONObject()
            .put("factor_type", "totp")
            .put("friendly_name", safeName)
            .put("issuer", "Pulse Messenger"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Supabase вернул некорректные данные для настройки TOTP.")
        val totp = json.optJSONObject("totp")
        val id = json.optString("id")
        val secret = totp?.optString("secret").orEmpty()
        val uri = totp?.optString("uri").orEmpty()
        val qr = totp?.optString("qr_code").orEmpty()
        if (!PasskeyInputPolicy.isValidOpaqueId(id) || secret.length !in 16..256 || !uri.startsWith("otpauth://totp/") || qr.length > 131072) {
            return@withContext GatewayResult(error = "Supabase вернул неполные данные настройки TOTP. Не закрывайте экран и повторите настройку.")
        }
        GatewayResult(value = TotpEnrollmentUi(id, safeName, qr, secret, uri))
    }

    suspend fun createMfaChallenge(session: SupabaseSession, factorId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(factorId)) return@withContext GatewayResult(error = "Некорректный идентификатор второго фактора.")
        val response = request("POST", "auth/v1/factors/${enc(factorId)}/challenge", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val id = runCatching { JSONObject(response.second).optString("id") }.getOrNull().orEmpty()
        if (!PasskeyInputPolicy.isValidOpaqueId(id)) GatewayResult(error = "Supabase не вернул корректный идентификатор MFA challenge.")
        else GatewayResult(value = id)
    }

    /** Verifies a fresh TOTP challenge and returns the upgraded AAL2 Supabase session. */
    suspend fun verifyMfaChallenge(
        session: SupabaseSession,
        factorId: String,
        challengeId: String,
        code: String,
        factorType: String = "totp"
    ): GatewayResult<SupabaseSession> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(factorId) || !PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
            return@withContext GatewayResult(error = "Некорректный идентификатор MFA challenge. Создайте новый запрос.")
        }
        if (factorType !in setOf("totp", "phone")) return@withContext GatewayResult(error = "Неподдерживаемый тип MFA-фактора.")
        if (code.any { it !in '0'..'9' }) return@withContext GatewayResult(error = "Код должен содержать только цифры.")
        val normalizedCode = code
        val validLength = if (factorType == "totp") normalizedCode.length == 6 else normalizedCode.length in 6..8
        if (!validLength) return@withContext GatewayResult(error = if (factorType == "totp") "Код приложения-аутентификатора должен содержать 6 цифр." else "Код из SMS должен содержать от 6 до 8 цифр.")
        val response = request("POST", "auth/v1/factors/${enc(factorId)}/verify", session = session,
            body = JSONObject().put("challenge_id", challengeId).put("code", normalizedCode))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val upgraded = parseSession(response.second)
            ?: return@withContext GatewayResult(error = "Проверка второго фактора завершилась без обновлённой сессии.")
        val assurance = jwtClaims(upgraded.accessToken)?.optString("aal")
        if (!MfaAssurancePolicy.isAal2(assurance)) return@withContext GatewayResult(error = "Supabase принял ответ, но не выдал сессию уровня aal2. Доступ остаётся закрытым.")
        GatewayResult(value = upgraded)
    }

    suspend fun removeMfaFactor(
        session: SupabaseSession,
        factorId: String,
        factorIsVerified: Boolean = true
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(factorId)) return@withContext GatewayResult(error = "Некорректный идентификатор MFA-фактора.")
        if (factorIsVerified && !MfaAssurancePolicy.isAal2(jwtClaims(session.accessToken)?.optString("aal"))) {
            return@withContext GatewayResult(error = "Для удаления подтверждённого фактора сначала подтвердите вход кодом второго фактора (aal2).")
        }
        val response = request("DELETE", "auth/v1/factors/${enc(factorId)}", session = session)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = Unit)
    }

    suspend fun renamePasskey(session: SupabaseSession, passkeyId: String, friendlyName: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(passkeyId)) return@withContext GatewayResult(error = "Некорректный идентификатор ключа доступа.")
        val name = PasskeyInputPolicy.normalizeFriendlyName(friendlyName)
            ?: return@withContext GatewayResult(error = "Название должно содержать от 1 до 120 символов без управляющих символов.")
        val response = request("PATCH", "auth/v1/passkeys/${enc(passkeyId)}", session = session,
            body = JSONObject().put("friendly_name", name))
        if (response.first !in 200..299) GatewayResult(error = passkeyErrorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun deletePasskey(session: SupabaseSession, passkeyId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!PasskeyInputPolicy.isValidOpaqueId(passkeyId)) return@withContext GatewayResult(error = "Некорректный идентификатор ключа доступа.")
        val response = request("DELETE", "auth/v1/passkeys/${enc(passkeyId)}", session = session)
        if (response.first !in 200..299) GatewayResult(error = passkeyErrorMessage(response.second)) else GatewayResult(value = Unit)
    }

    private fun hasValidRegistrationOptions(options: JSONObject): Boolean {
        val challenge = options.optString("challenge")
        val rp = options.optJSONObject("rp") ?: return false
        val user = options.optJSONObject("user") ?: return false
        val params = options.optJSONArray("pubKeyCredParams") ?: return false
        return challenge.isNotBlank() && challenge.length <= MAX_WEBAUTHN_FIELD_LENGTH &&
            PasskeyInputPolicy.isValidRpId(rp.optString("id")) &&
            user.optString("id").isNotBlank() && user.optString("id").length <= 1024 &&
            params.length() > 0 && (0 until params.length()).any { index ->
                val item = params.optJSONObject(index)
                item?.optString("type") == "public-key" && item.optInt("alg", Int.MIN_VALUE) != Int.MIN_VALUE
            }
    }

    private fun hasValidAuthenticationOptions(options: JSONObject): Boolean {
        val challenge = options.optString("challenge")
        val rpId = options.optString("rpId")
        val allowCredentials = options.optJSONArray("allowCredentials")
        val allowCredentialsValid = allowCredentials == null ||
            (allowCredentials.length() <= 256 && (0 until allowCredentials.length()).all { index ->
                val descriptor = allowCredentials.optJSONObject(index)
                descriptor?.optString("type") == "public-key" && descriptor.optString("id").isNotBlank()
            })
        return challenge.isNotBlank() && challenge.length <= MAX_WEBAUTHN_FIELD_LENGTH &&
            PasskeyInputPolicy.isValidRpId(rpId) && allowCredentialsValid
    }

    /** Validates the minimum required WebAuthn response fields before sending the signed payload. */
    private fun parsePasskeyCredential(raw: String, registration: Boolean): JSONObject? {
        if (raw.isBlank() || raw.length > MAX_WEBAUTHN_CREDENTIAL_JSON_LENGTH) return null
        return runCatching {
            val credential = JSONObject(raw)
            val id = credential.optString("id")
            val rawId = credential.optString("rawId")
            val type = credential.optString("type")
            val response = credential.optJSONObject("response") ?: throw IllegalArgumentException("Missing response")
            val clientData = response.optString("clientDataJSON")
            val requiredResponseField = if (registration) "attestationObject" else "authenticatorData"
            val signedPayload = response.optString(requiredResponseField)
            require(id.isNotBlank() && id.length <= 8192 && rawId.isNotBlank() && rawId.length <= 16384)
            require(type == "public-key" && clientData.isNotBlank() && clientData.length <= MAX_WEBAUTHN_FIELD_LENGTH)
            require(signedPayload.isNotBlank() && signedPayload.length <= MAX_WEBAUTHN_FIELD_LENGTH)
            require(clientData.none(Char::isWhitespace) && signedPayload.none(Char::isWhitespace))
            if (!registration) {
                val signature = response.optString("signature")
                require(signature.isNotBlank() && signature.length <= MAX_WEBAUTHN_FIELD_LENGTH && signature.none(Char::isWhitespace))
            }
            credential
        }.getOrNull()
    }

    private fun passkeyErrorMessage(raw: String): String {
        val code = runCatching {
            val json = JSONObject(raw)
            json.optString("code").ifBlank {
                json.optString("error_code").ifBlank { json.optString("error") }
            }.lowercase(Locale.ROOT)
        }.getOrDefault("")
        return when (code) {
            "passkey_disabled", "passkeys_disabled", "passkey_not_enabled" -> "В Supabase не включена авторизация по Passkeys. Включите её в настройках Authentication → Passkeys."
            "webauthn_challenge_expired", "challenge_expired", "webauthn_challenge_not_found" -> "Срок действия запроса Passkey истёк. Повторите попытку."
            "webauthn_verification_failed", "passkey_verification_failed", "invalid_webauthn_credential" -> "Supabase не смог проверить Passkey. Проверьте домен, origin и настройки Credential Manager."
            "webauthn_credential_exists", "passkey_already_exists" -> "Этот ключ доступа уже зарегистрирован в аккаунте."
            "webauthn_credential_not_found", "passkey_not_found" -> "Ключ доступа больше не зарегистрирован в аккаунте. Обновите список."
            "too_many_passkeys", "passkey_limit_reached" -> "Достигнут лимит Passkeys для этого аккаунта."
            "email_not_confirmed" -> "Сначала подтвердите адрес электронной почты аккаунта."
            "phone_not_confirmed" -> "Сначала подтвердите номер телефона аккаунта."
            else -> errorMessage(raw)
        }
    }

    suspend fun refresh(session: SupabaseSession): GatewayResult<SupabaseSession> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("refresh_token", session.refreshToken)
        val response = request("POST", "auth/v1/token?grant_type=refresh_token", body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = parseSession(response.second), statusCode = response.first)
    }

    fun isTerminalRefreshFailure(result: GatewayResult<SupabaseSession>): Boolean {
        val status = result.statusCode ?: return false
        if (status !in setOf(400, 401)) return false
        val error = result.error.orEmpty().lowercase(Locale.ROOT)
        return listOf(
            "refresh", "invalid_grant", "invalid token", "invalid jwt", "session_not_found",
            "already used", "expired", "revoked", "session not found"
        ).any { marker -> marker in error }
    }

    suspend fun signOut(session: SupabaseSession) = withContext(Dispatchers.IO) {
        request("POST", "auth/v1/logout?scope=local", session = session)
    }

    /**
     * Enroll this app installation with a proof-of-possession key held by Android Keystore.
     * This authenticates the installation for device management only; it is not an MLS identity.
     */
    suspend fun enrollDeviceProof(
        context: Context,
        session: SupabaseSession,
        deviceName: String,
        appVersion: String
    ): GatewayResult<DeviceProofEnrollmentUi> = withContext(Dispatchers.IO) {
        val keyStore = try {
            com.pulse.messenger.security.DeviceProofKeyStore(context)
        } catch (error: Exception) {
            return@withContext GatewayResult(error = error.message ?: "Не удалось открыть хранилище ключа устройства.")
        }
        val deviceId: String
        val publicKey: String
        try {
            publicKey = keyStore.publicKeyBase64Url(session.userId)
            // publicKeyBase64Url may rotate the installation ID after a lost Keystore entry.
            deviceId = keyStore.installationId()
        } catch (error: Exception) {
            return@withContext GatewayResult(error = error.message ?: "Не удалось создать ключ доказательства устройства.")
        }
        val normalizedName = deviceName.trim().take(80).ifBlank { "Android device" }
        val common = JSONObject()
            .put("device_id", deviceId)
            .put("device_name", normalizedName)
            .put("platform", "android")
            .put("app_version", appVersion.take(40))
            .put("proof_public_key", publicKey)
        val challengeResponse = request(
            "POST", "functions/v1/device-enrollment", session = session,
            body = JSONObject(common.toString()).put("action", "issue")
        )
        if (challengeResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(challengeResponse.second), statusCode = challengeResponse.first)
        }
        val challenge = runCatching { JSONObject(challengeResponse.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный challenge устройства.")
        val challengeId = challenge.optString("challenge_id")
        val nonce = challenge.optString("nonce")
        if (challengeId.isBlank() || nonce.isBlank()) {
            return@withContext GatewayResult(error = "Сервер не вернул challenge_id/nonce для устройства.")
        }
        val signature = try {
            keyStore.signEnrollment(session.userId, deviceId, challengeId, nonce, publicKey)
        } catch (error: Exception) {
            return@withContext GatewayResult(error = error.message ?: "Не удалось подписать challenge ключом устройства.")
        }
        val completeBody = JSONObject(common.toString())
            .put("action", "complete")
            .put("challenge_id", challengeId)
            .put("signature", signature)
        val completeResponse = request("POST", "functions/v1/device-enrollment", session = session, body = completeBody)
        if (completeResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(completeResponse.second), statusCode = completeResponse.first)
        }
        val enrolled = runCatching { JSONObject(completeResponse.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ регистрации устройства.")
        val id = enrolled.optString("device_proof_id")
        val fingerprint = enrolled.optString("proof_key_fingerprint")
        val status = enrolled.optString("status")
        if (id.isBlank() || fingerprint.length != 64 || status != "active") {
            return@withContext GatewayResult(error = "Сервер не подтвердил регистрацию устройства.")
        }
        GatewayResult(value = DeviceProofEnrollmentUi(deviceId, id, fingerprint, status), statusCode = completeResponse.first)
    }

    suspend fun listDeviceProofs(session: SupabaseSession, currentDeviceId: String): GatewayResult<List<DeviceProofUi>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET",
            "rest/v1/pulse_device_proofs?select=id,device_id,device_name,platform,app_version,proof_key_fingerprint,status,created_at,last_seen_at&user_id=eq.${enc(session.userId)}&order=last_seen_at.desc",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список доверенных устройств.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val deviceId = row.optString("device_id")
            DeviceProofUi(
                id = id,
                deviceId = deviceId,
                deviceName = row.optString("device_name").ifBlank { "Android device" },
                platform = row.optString("platform").ifBlank { "android" },
                appVersion = row.optString("app_version").ifBlank { "unknown" },
                fingerprint = row.optString("proof_key_fingerprint"),
                status = row.optString("status"),
                createdAt = row.optString("created_at"),
                lastSeenAt = row.optString("last_seen_at"),
                isCurrent = deviceId == currentDeviceId
            )
        })
    }

    suspend fun touchLinkedDevice(session: SupabaseSession, deviceProofId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!deviceProofId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
        val response = request("POST", "rest/v1/rpc/pulse_touch_linked_device", session = session,
            body = JSONObject().put("p_device_proof_id", deviceProofId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = response.second.trim() == "true", statusCode = response.first)
    }

    suspend fun revokeDeviceProof(session: SupabaseSession, deviceProofId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!deviceProofId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
        val response = request("POST", "rest/v1/rpc/pulse_revoke_device_proof", session = session,
            body = JSONObject().put("p_device_proof_id", deviceProofId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (response.second.trim() != "true") GatewayResult(error = "Устройство уже отозвано или не найдено.", statusCode = response.first)
        else GatewayResult(value = Unit, statusCode = response.first)
    }

    suspend fun registerAuthSessionDevice(session: SupabaseSession, deviceName: String, appVersion: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (session.sessionId.isNullOrBlank()) return@withContext GatewayResult(error = "JWT не содержит session_id. Повторно войдите в аккаунт после обновления приложения.")
        val response = request("POST", "rest/v1/rpc/pulse_register_auth_session_device", session = session,
            body = JSONObject().put("p_device_name", deviceName.take(120)).put("p_platform", "android").put("p_app_version", appVersion.take(40)))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = Unit)
    }

    suspend fun listAuthSessions(session: SupabaseSession): GatewayResult<List<AuthSessionUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_auth_sessions", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список устройств.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("session_id").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            AuthSessionUi(
                sessionId = id,
                deviceName = row.optString("device_name").takeIf { it.isNotBlank() && it != "null" } ?: "Неизвестное устройство",
                platform = row.optString("platform").takeIf { it.isNotBlank() && it != "null" } ?: "unknown",
                appVersion = row.optString("app_version").takeIf { it.isNotBlank() && it != "null" },
                createdAt = row.optString("created_at"),
                lastSeenAt = row.optString("last_seen_at"),
                isCurrent = row.optBoolean("is_current", false)
            )
        })
    }

    suspend fun revokeOtherAuthSessions(session: SupabaseSession): GatewayResult<Int> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_revoke_other_auth_sessions", session = session, body = JSONObject())
        if (response.first !in 200..299) {
            GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        } else {
            val count = response.second.trim().toIntOrNull()
                ?: return@withContext GatewayResult(error = "Сервер вернул некорректный результат завершения сеансов.", statusCode = response.first)
            GatewayResult(value = count, statusCode = response.first)
        }
    }

    suspend fun revokeAuthSession(session: SupabaseSession, targetSessionId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (targetSessionId.isBlank() || targetSessionId == session.sessionId) {
            return@withContext GatewayResult(error = "Нельзя завершить текущую сессию этим действием.")
        }
        val response = request("POST", "rest/v1/rpc/pulse_revoke_auth_session", session = session,
            body = JSONObject().put("p_session_id", targetSessionId))
        if (response.first !in 200..299) {
            GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        } else if (response.second.trim() != "true") {
            GatewayResult(error = "Сеанс уже завершён или не найден.", statusCode = response.first)
        } else {
            GatewayResult(value = Unit, statusCode = response.first)
        }
    }

    // ---------------------------------------------------------------------
    // 4.3 Linked devices. A new device must be enrolled and approved by a
    // signature from the old installation's Android Keystore proof key.
    // ---------------------------------------------------------------------
    suspend fun createDevicePairing(session: SupabaseSession, sourceDeviceProofId: String): GatewayResult<DevicePairingUi> = withContext(Dispatchers.IO) {
        if (!sourceDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Сначала подтвердите это устройство.")
        val response = request("POST", "rest/v1/rpc/pulse_create_device_pairing", session = session,
            body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ создания QR-привязки.")
        val value = DevicePairingUi(json.optString("pairing_id"), json.optString("pair_secret"), json.optString("approval_nonce"), json.optString("expires_at"))
        if (!value.pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || value.pairSecret.length != 64 || value.approvalNonce.length < 32) GatewayResult(error = "Сервер не выдал безопасный код привязки.") else GatewayResult(value = value)
    }

    suspend fun requestDevicePairing(session: SupabaseSession, qrPayload: String, targetDeviceProofId: String, deviceLabel: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val uri = runCatching { android.net.Uri.parse(qrPayload.trim()) }.getOrNull()
        if (uri?.scheme != "pulse" || uri.host != "link") return@withContext GatewayResult(error = "Это не QR-код привязки Pulse.")
        val pairingId = uri.getQueryParameter("pairing_id").orEmpty()
        val secret = uri.getQueryParameter("pair_secret").orEmpty()
        if (!pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || !secret.matches(Regex("[0-9a-f]{64}")) || !targetDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "QR-код привязки повреждён или имеет неверный формат.")
        val response = request("POST", "rest/v1/rpc/pulse_request_device_pairing", session = session,
            body = JSONObject().put("p_pairing_id", pairingId).put("p_pair_secret", secret)
                .put("p_target_device_proof_id", targetDeviceProofId).put("p_device_label", deviceLabel.take(100)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val id = runCatching { JSONObject(response.second).optString("request_id") }.getOrNull().orEmpty()
        if (!id.matches(Regex("[0-9a-fA-F-]{36}"))) GatewayResult(error = "Сервер не подтвердил запрос привязки.") else GatewayResult(value = id)
    }

    suspend fun listDevicePairingRequests(session: SupabaseSession, sourceDeviceProofId: String): GatewayResult<List<DevicePairingRequestUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_device_pairing_requests", session = session,
            body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список запросов привязки.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
            DevicePairingRequestUi(row.optString("request_id"), row.optString("pairing_id"), row.optString("target_device_proof_id"),
                row.optString("device_name"), row.optString("platform"), row.optString("app_version"), row.optString("fingerprint"), row.optString("approval_nonce"), row.optString("created_at"))
        } })
    }

    suspend fun rejectDevicePairing(session: SupabaseSession, sourceDeviceProofId: String, requestId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!sourceDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || !requestId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный запрос привязки.")
        val response = request("POST", "rest/v1/rpc/pulse_reject_device_pairing_request", session = session,
            body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId).put("p_request_id", requestId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Запрос уже обработан или истёк.")
    }

    suspend fun approveDevicePairing(context: Context, session: SupabaseSession, sourceDeviceProofId: String, pairRequest: DevicePairingRequestUi): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!pairRequest.pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || !pairRequest.requestId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !pairRequest.targetDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || pairRequest.approvalNonce.length !in 32..128) return@withContext GatewayResult(error = "Неверные данные запроса привязки.")
        val payload = listOf("PULSE-LINK-DEVICE-APPROVAL-v1", session.userId, pairRequest.pairingId, pairRequest.requestId, pairRequest.targetDeviceProofId, pairRequest.approvalNonce).joinToString("\n")
        val signature = try { com.pulse.messenger.security.DeviceProofKeyStore(context).signPayload(session.userId, payload) }
            catch (e: Exception) { return@withContext GatewayResult(error = e.message ?: "Не удалось подписать подтверждение старым устройством.") }
        val response = request("POST", "functions/v1/linked-device", session = session,
            body = JSONObject().put("action", "approve").put("source_device_proof_id", sourceDeviceProofId)
                .put("pairing_id", pairRequest.pairingId).put("request_id", pairRequest.requestId).put("signature", signature))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (runCatching { JSONObject(response.second).optBoolean("approved") }.getOrDefault(false)) GatewayResult(value = Unit)
        else GatewayResult(error = "Сервер не подтвердил привязку нового устройства.")
    }

    suspend fun devicePairingStatus(session: SupabaseSession, pairingId: String, targetDeviceProofId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_device_pairing_status", session = session,
            body = JSONObject().put("p_pairing_id", pairingId).put("p_target_device_proof_id", targetDeviceProofId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val status = runCatching { JSONObject(response.second).optString("status") }.getOrNull()
        if (status !in setOf("pending", "approved", "rejected", "expired")) GatewayResult(error = "Неизвестное состояние привязки.") else GatewayResult(value = status!!)
    }

    suspend fun listLinkedDevices(session: SupabaseSession): GatewayResult<List<LinkedDeviceUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_linked_devices", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список связанных устройств.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> LinkedDeviceUi(
            row.optString("id"), row.optString("device_proof_id"), row.optString("device_name"), row.optString("platform"), row.optString("app_version"),
            row.optString("fingerprint"), row.optString("linked_at"), row.optString("last_seen_at"), row.optBoolean("is_current"), row.optString("status")
        ) } })
    }

    suspend fun revokeLinkedDevice(session: SupabaseSession, linkedDeviceId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!linkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
        val response = request("POST", "rest/v1/rpc/pulse_revoke_linked_device", session = session, body = JSONObject().put("p_linked_device_id", linkedDeviceId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Связанное устройство уже отключено или не найдено.")
    }

    suspend fun assertCurrentLinkedDeviceActive(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_assert_current_linked_device_active", session = session, body = JSONObject())
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = response.second.trim() == "true", statusCode = response.first)
    }

    suspend fun registerDeviceSyncKey(context: Context, session: SupabaseSession, deviceProofId: String, publicKey: String, fingerprint: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!deviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || publicKey.length !in 80..512 || !publicKey.matches(Regex("[A-Za-z0-9_-]+")) || !fingerprint.matches(Regex("[0-9a-f]{64}"))) return@withContext GatewayResult(error = "Некорректный ключ синхронизации устройства.")
        val payload = listOf("PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1", session.userId, deviceProofId, fingerprint, publicKey).joinToString("\n")
        val signature = try { com.pulse.messenger.security.DeviceProofKeyStore(context).signPayload(session.userId, payload) }
            catch (error: Exception) { return@withContext GatewayResult(error = error.message ?: "Не удалось подписать ключ синхронизации.") }
        val response = request("POST", "functions/v1/linked-device", session = session, body = JSONObject()
            .put("action", "register_sync_key").put("device_proof_id", deviceProofId).put("sync_public_key", publicKey)
            .put("sync_key_fingerprint", fingerprint).put("signature", signature))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (runCatching { JSONObject(response.second).optBoolean("registered") }.getOrDefault(false)) GatewayResult(value = Unit)
        else GatewayResult(error = "Сервер не подтвердил регистрацию подписанного ключа.")
    }

    suspend fun listDeviceSyncTargets(session: SupabaseSession): GatewayResult<List<DeviceSyncTargetUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_device_sync_targets", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список устройств синхронизации.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> DeviceSyncTargetUi(
            row.optString("linked_device_id"), row.optString("device_proof_id"), row.optString("device_name"), row.optString("platform"),
            row.optString("app_version"), row.optString("sync_public_key"), row.optString("sync_key_fingerprint"), row.optString("proof_public_key"), row.optString("sync_key_signature"), row.optBoolean("is_current"), row.optString("last_seen_at")
        ) } }.filter { it.linkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) && it.deviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) && it.syncPublicKey.isNotBlank() && it.proofPublicKey.isNotBlank() && it.syncKeySignature.isNotBlank() })
    }

    suspend fun putDeviceSyncEnvelope(session: SupabaseSession, targetLinkedDeviceId: String, kind: String, revision: Long, ciphertext: String, payloadHash: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!targetLinkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) || kind !in setOf("preferences", "drafts", "local_index", "other") || revision <= 0 || ciphertext.length !in 1..524288 || !payloadHash.matches(Regex("[0-9a-f]{64}"))) return@withContext GatewayResult(error = "Некорректный ECDH-конверт синхронизации.")
        val response = request("POST", "rest/v1/rpc/pulse_put_device_sync_envelope", session = session, body = JSONObject()
            .put("p_recipient_linked_device_id", targetLinkedDeviceId).put("p_sync_kind", kind).put("p_revision", revision)
            .put("p_encrypted_payload", ciphertext).put("p_payload_sha256", payloadHash))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не сохранил конверт синхронизации.")
    }

    suspend fun listPendingDeviceSyncEnvelopes(session: SupabaseSession): GatewayResult<List<DeviceSyncEnvelopeUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_pending_device_sync_envelopes", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный inbox синхронизации.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> DeviceSyncEnvelopeUi(
            row.optString("id"), row.optString("sender_device_proof_id"), row.optString("sender_device_name"), row.optString("sender_sync_public_key"),
            row.optString("sender_proof_public_key"), row.optString("sender_sync_key_signature"), row.optString("sync_kind"), row.optLong("revision"), row.optString("encrypted_payload"), row.optString("payload_sha256")
        ) } }.filter { it.id.matches(Regex("[0-9a-fA-F-]{36}")) && it.senderDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) })
    }

    suspend fun ackDeviceSyncEnvelope(session: SupabaseSession, envelopeId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!envelopeId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный конверт синхронизации.")
        val response = request("POST", "rest/v1/rpc/pulse_ack_device_sync_envelope", session = session, body = JSONObject().put("p_envelope_id", envelopeId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сервер не подтвердил приём конверта.")
    }

    // ---------------------------------------------------------------------
    // 4.4 Bot platform. Secret returned only by create; later list calls
    // expose only a short prefix. Bot runtime uses a dedicated Edge Function.
    // ---------------------------------------------------------------------
    suspend fun createBot(session: SupabaseSession, name: String, username: String, description: String = ""): GatewayResult<CreatedBotUi> = withContext(Dispatchers.IO) {
        if (name.trim().length !in 2..64 || !username.lowercase().matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$")) || description.length > 300) return@withContext GatewayResult(error = "Проверьте название, username (формат name_bot) и описание бота.")
        val response = request("POST", "rest/v1/rpc/pulse_create_bot", session = session, body = JSONObject().put("p_name", name.trim()).put("p_username", username.trim()).put("p_description", description.trim()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Сервер вернул некорректный токен бота.")
        val bot = CreatedBotUi(json.optString("id"), json.optString("name"), json.optString("username"), json.optString("token"), json.optString("created_at"))
        if (!bot.id.matches(Regex("[0-9a-fA-F-]{36}")) || !bot.token.startsWith("pbot_") || bot.token.length < 60) GatewayResult(error = "Сервер не выдал одноразовый токен бота.") else GatewayResult(value = bot)
    }

    suspend fun loadMyBots(session: SupabaseSession): GatewayResult<List<BotUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_my_bots", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список ботов.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> BotUi(
            row.optString("id"), row.optString("name"), row.optString("username"), row.optString("description"), row.optString("start_message"), row.optBoolean("enabled"), row.optString("created_at"),
            row.optString("token_prefix").takeIf { it.isNotBlank() && it != "null" }, row.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" },
            row.optString("access_role", "owner").ifBlank { "owner" }
        ) } })
    }

    suspend fun revokeBot(session: SupabaseSession, botId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_revoke_bot", session = session, body = JSONObject().put("p_bot_id", botId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Бот уже отключён.")
    }

    suspend fun setBotStartMessage(session: SupabaseSession, botId: String, startMessage: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || startMessage.length > 2000) return@withContext GatewayResult(error = "Некорректное приветствие бота.")
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_start_message", session = session,
            body = JSONObject().put("p_bot_id", botId).put("p_start_message", startMessage))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Бот не найден или отключён.")
    }

    suspend fun setBotCommands(session: SupabaseSession, botId: String, commands: List<Pair<String, String>>): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || commands.size > 100 || commands.any { !it.first.matches(Regex("^[a-z0-9_]{1,32}$")) || it.second.isBlank() || it.second.length > 256 } || commands.map { it.first }.distinct().size != commands.size)
            return@withContext GatewayResult(error = "Команды должны иметь уникальные имена из a-z, 0-9, _; не более 100 команд.")
        val payload = JSONArray().apply { commands.forEachIndexed { index, item -> put(JSONObject().put("command", item.first).put("description", item.second).put("sort_order", index)) } }
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_commands", session = session,
            body = JSONObject().put("p_bot_id", botId).put("p_commands", payload))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сервер не сохранил команды бота.")
    }

    suspend fun setBotChatPermission(session: SupabaseSession, botId: String, chatId: String, canRead: Boolean, canSend: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_chat_permission", session = session, body = JSONObject()
            .put("p_bot_id", botId).put("p_chat_id", chatId).put("p_can_read", canRead).put("p_can_send", canSend))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun setBotChannelPermission(session: SupabaseSession, botId: String, channelId: String, canRead: Boolean, canPost: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_channel_permission", session = session, body = JSONObject()
            .put("p_bot_id", botId).put("p_channel_id", channelId).put("p_can_read", canRead).put("p_can_post", canPost))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun setBotDeveloper(session: SupabaseSession, botId: String, username: String, role: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || username.trim().length !in 3..64 || role !in setOf("manager", "developer", "analyst")) return@withContext GatewayResult(error = "Проверьте username и роль участника команды бота.")
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_developer", session = session, body = JSONObject().put("p_bot_id", botId).put("p_username", username.trim()).put("p_role", role))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник команды не добавлен.")
    }

    suspend fun setBotInlineEnabled(session: SupabaseSession, botId: String, enabled: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_set_bot_inline_enabled", session = session, body = JSONObject().put("p_bot_id", botId).put("p_enabled", enabled))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Режим inline не изменён.")
    }

    suspend fun removeBotDeveloper(session: SupabaseSession, botId: String, userId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_remove_bot_developer", session = session, body = JSONObject().put("p_bot_id", botId).put("p_user_id", userId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник команды не найден.")
    }

    suspend fun listBotTeam(session: SupabaseSession, botId: String): GatewayResult<List<BotTeamMemberUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_bot_team", session = session, body = JSONObject().put("p_bot_id", botId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная команда бота.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { BotTeamMemberUi(it.optString("user_id"),it.optString("username"),it.optString("display_name"),it.optString("role"),it.optString("created_at")) } })
    }

    suspend fun getBotInlineEnabled(session: SupabaseSession, botId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_get_bot_platform_settings", session = session, body = JSONObject().put("p_bot_id", botId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = runCatching { JSONObject(response.second).optBoolean("inline_enabled", true) }.getOrDefault(true))
    }

    suspend fun getBotAnalytics(session: SupabaseSession, botId: String, days: Int = 30): GatewayResult<BotAnalyticsUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_get_bot_analytics", session = session, body = JSONObject().put("p_bot_id", botId).put("p_days", days.coerceIn(1,90)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная аналитика бота.")
        GatewayResult(value = BotAnalyticsUi(row.optInt("days"),row.optInt("updates"),row.optInt("messages"),row.optInt("callbacks"),row.optInt("inline_queries"),row.optInt("memberships"),row.optInt("active_users")))
    }

    suspend fun submitBotInlineQuery(session: SupabaseSession, username: String, query: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!username.matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$")) || query.length > 256) return@withContext GatewayResult(error = "Некорректный inline-запрос.")
        val response = request("POST", "rest/v1/rpc/pulse_submit_bot_inline_query", session = session, body = JSONObject().put("p_username", username).put("p_query", query))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Inline-запрос не создан.")
    }

    suspend fun getBotInlineQueryResults(session: SupabaseSession, queryId: String): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_get_bot_inline_query_results", session = session, body = JSONObject().put("p_inline_query_id", queryId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull() ?: JSONObject())
    }

    suspend fun pressBotCallback(session: SupabaseSession, messageId: String, callbackData: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!messageId.matches(Regex("[0-9a-fA-F-]{36}")) || callbackData.length !in 1..64) return@withContext GatewayResult(error = "Некорректная callback-кнопка.")
        val response = request("POST", "rest/v1/rpc/pulse_press_bot_callback", session = session, body = JSONObject().put("p_message_id", messageId).put("p_callback_data", callbackData))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Callback не создан.")
    }

    suspend fun getBotCallbackResult(session: SupabaseSession, callbackId: String): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_get_bot_callback_result", session = session, body = JSONObject().put("p_callback_id", callbackId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull() ?: JSONObject())
    }

    // ---------------------------------------------------------------------
    // 4.5 Mini Apps. Grants are short-lived and scoped; app WebView never
    // receives the full Supabase JWT pair.
    // ---------------------------------------------------------------------
    suspend fun registerMiniApp(
        session: SupabaseSession, title: String, description: String, origin: String, launchPath: String,
        permissions: List<String>, isPublic: Boolean, developerContact: String = "",
        privacyPolicyUrl: String = "", termsUrl: String = "", iconUrl: String = ""
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanOrigin = origin.trim().lowercase()
        val parsed = runCatching { android.net.Uri.parse(cleanOrigin) }.getOrNull()
        fun validHttps(value: String) = value.isBlank() || runCatching { android.net.Uri.parse(value).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)
        if (title.trim().length !in 2..64 || parsed?.scheme != "https" || parsed.host.isNullOrBlank() || parsed.path.orEmpty() !in listOf("", "/") || parsed.userInfo != null ||
            launchPath.length > 512 || !launchPath.startsWith("/") || ".." in launchPath || launchPath.contains('\\') ||
            permissions.any { it !in setOf("basic_profile", "open_chat", "send_message") } || developerContact.length > 254 ||
            !validHttps(privacyPolicyUrl) || !validHttps(termsUrl) || !validHttps(iconUrl)) return@withContext GatewayResult(error = "Проверьте HTTPS origin, путь, контакт и HTTPS-ссылки политики Mini App.")
        val response = request("POST", "rest/v1/rpc/pulse_register_mini_app_v2", session = session, body = JSONObject()
            .put("p_title", title.trim()).put("p_description", description.take(280)).put("p_origin", cleanOrigin).put("p_launch_path", launchPath)
            .put("p_permissions", JSONArray(permissions.distinct())).put("p_is_public", isPublic).put("p_developer_contact", developerContact.trim())
            .put("p_privacy_policy_url", privacyPolicyUrl.trim()).put("p_terms_url", termsUrl.trim()).put("p_icon_url", iconUrl.trim()))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не вернул идентификатор Mini App.")
    }

    suspend fun loadMiniApps(session: SupabaseSession): GatewayResult<List<MiniAppUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_mini_apps_v2", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список Mini Apps.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> MiniAppUi(
            row.optString("id"), row.optString("title"), row.optString("description"), row.optString("origin"), row.optString("launch_path"),
            row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty(), row.optBoolean("is_public"), row.optString("owner_id"),
            row.optString("developer_contact"), row.optString("privacy_policy_url"), row.optString("terms_url"), row.optString("icon_url")
        ) } })
    }

    suspend fun discoverMiniApps(session: SupabaseSession, query: String = ""): GatewayResult<List<MiniAppUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_discover_mini_apps", session = session, body = JSONObject().put("p_query", query.take(80)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный каталог Mini Apps.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> MiniAppUi(
            row.optString("id"), row.optString("title"), row.optString("description"), row.optString("origin"), row.optString("launch_path"),
            row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty(), true, row.optString("owner_id"),
            row.optString("developer_contact"), row.optString("privacy_policy_url"), row.optString("terms_url"), row.optString("icon_url")
        ) } })
    }

    suspend fun createMiniAppLaunch(session: SupabaseSession, appId: String): GatewayResult<MiniAppLaunchUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_create_mini_app_launch", session = session, body = JSONObject().put("p_app_id", appId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный launch grant Mini App.")
        val grant = MiniAppLaunchUi(row.optString("launch_id"), row.optString("launch_token"), row.optString("origin"), row.optString("launch_path"), row.optInt("expires_in"),
            row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty())
        if (grant.token.length != 64 || !grant.origin.startsWith("https://") || grant.expiresInSeconds !in 1..1800) GatewayResult(error = "Сервер вернул небезопасный Mini App grant.") else GatewayResult(value = grant)
    }

    suspend fun revokeMiniAppLaunch(session: SupabaseSession, launchId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!launchId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный запуск Mini App.")
        val response = request("POST", "rest/v1/rpc/pulse_revoke_mini_app_launch", session = session, body = JSONObject().put("p_launch_id", launchId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun miniAppDeveloperApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/mini-app-developer-api", session, body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else runCatching { JSONObject(response.second) }
            .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ developer API Mini Apps.") })
    }

    suspend fun walletAccountApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/wallet-account-api", session, body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else runCatching { JSONObject(response.second) }
            .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ wallet API.") })
    }

    suspend fun opsAdminApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/ops-admin-api", session, body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else runCatching { JSONObject(response.second) }
            .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ operations API.") })
    }

    suspend fun removeMiniApp(session: SupabaseSession, appId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_remove_mini_app", session = session, body = JSONObject().put("p_app_id", appId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Mini App уже отключено.")
    }

    // ---------------------------------------------------------------------
    // 4.6 Communities: aggregate multiple existing groups/channels.
    // ---------------------------------------------------------------------
    suspend fun createCommunity(session: SupabaseSession, title: String, description: String, isPrivate: Boolean): GatewayResult<Pair<String, String>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_create_community", session = session, body = JSONObject()
            .put("p_title", title.trim()).put("p_description", description.take(500)).put("p_is_private", isPrivate))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ создания сообщества.")
        val id = row.optString("id"); val code = row.optString("invite_code")
        if (!id.matches(Regex("[0-9a-fA-F-]{36}")) || code.length != 32) GatewayResult(error = "Сообщество не подтверждено сервером.") else GatewayResult(value = id to code)
    }

    suspend fun loadCommunities(session: SupabaseSession): GatewayResult<List<CommunityUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_communities", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список сообществ.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityUi(
            row.optString("id"), row.optString("title"), row.optString("description"), row.optString("role"), row.optInt("members_count"),
            row.optInt("groups_count"), row.optInt("channels_count"), row.optBoolean("is_private"), row.optString("invite_code").takeIf { it.isNotBlank() && it != "null" }
        ) } })
    }

    suspend fun discoverPublicCommunities(session: SupabaseSession, query: String = ""): GatewayResult<List<PublicCommunityUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_discover_public_communities", session = session, body = JSONObject().put("p_query", query.take(80)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный публичный каталог.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> PublicCommunityUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optInt("members_count"), row.optInt("groups_count"), row.optInt("channels_count")) } })
    }

    suspend fun joinPublicCommunity(session: SupabaseSession, communityId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
        val response = request("POST", "rest/v1/rpc/pulse_join_public_community", session = session, body = JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не подтвердил вступление.")
    }

    suspend fun loadCommunityChildren(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityChildUi>> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
        val response = request("POST", "rest/v1/rpc/pulse_list_community_children", session = session, body = JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная структура сообщества.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityChildUi(row.optString("kind"), row.optString("id"), row.optString("title"), row.optInt("display_order")) } })
    }

    suspend fun setCommunityParent(session: SupabaseSession, communityId: String, parentCommunityId: String?, order: Int = 0): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || (parentCommunityId != null && !parentCommunityId.matches(Regex("[0-9a-fA-F-]{36}")))) return@withContext GatewayResult(error = "Некорректный узел иерархии.")
        val response = request("POST", "rest/v1/rpc/pulse_set_community_parent", session = session, body = JSONObject().put("p_community_id", communityId).put("p_parent_community_id", parentCommunityId ?: JSONObject.NULL).put("p_display_order", order.coerceIn(-10000,10000)))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Иерархия не изменена.")
    }

    suspend fun loadCommunityHierarchy(session: SupabaseSession, rootId: String? = null): GatewayResult<List<CommunityHierarchyUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_community_hierarchy", session = session, body = JSONObject().put("p_root_community_id", rootId ?: JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная иерархия сообществ.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityHierarchyUi(
            row.optString("id"),row.optString("parent_community_id").takeIf { it.isNotBlank() && it != "null" },row.optString("title"),row.optString("role"),row.optInt("depth"),row.optInt("hierarchy_order"),row.optBoolean("is_private")
        ) } })
    }

    suspend fun setCommunityMemberRole(session: SupabaseSession, communityId: String, userId: String, role: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (role !in setOf("admin","member")) return@withContext GatewayResult(error = "Недопустимая роль участника.")
        val response = request("POST", "rest/v1/rpc/pulse_set_community_member_role", session = session, body = JSONObject().put("p_community_id", communityId).put("p_user_id", userId).put("p_role", role))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Роль участника не изменена.")
    }

    suspend fun loadCommunityAudit(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityAuditUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_list_community_audit", session = session, body = JSONObject().put("p_community_id", communityId).put("p_limit", 100))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный журнал сообщества.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityAuditUi(
            row.optLong("id"),row.optString("actor_id").takeIf { it.isNotBlank() && it != "null" },row.optString("action"),row.optString("target_user_id").takeIf { it.isNotBlank() && it != "null" },row.optJSONObject("details") ?: JSONObject(),row.optString("created_at")
        ) } })
    }

    suspend fun removeCommunityMember(session: SupabaseSession, communityId: String, userId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || !userId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный участник сообщества.")
        val response = request("POST", "rest/v1/rpc/pulse_remove_community_member", session = session, body = JSONObject().put("p_community_id", communityId).put("p_user_id", userId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник не удалён.")
    }

    suspend fun loadCommunityMembers(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityMemberUi>> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
        val response = request("POST", "rest/v1/rpc/pulse_list_community_members", session = session, body = JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список участников.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityMemberUi(row.optString("user_id"), row.optString("username"), row.optString("display_name"), row.optString("role")) } })
    }

    suspend fun joinCommunity(session: SupabaseSession, inviteCode: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!inviteCode.matches(Regex("[0-9a-fA-F]{32}"))) return@withContext GatewayResult(error = "Код приглашения сообщества некорректен.")
        val response = request("POST", "rest/v1/rpc/pulse_join_community", session = session, body = JSONObject().put("p_invite_code", inviteCode.lowercase()))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не подтвердил вступление.")
    }

    suspend fun linkCommunityChat(session: SupabaseSession, communityId: String, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_link_community_chat", session = session, body = JSONObject()
            .put("p_community_id", communityId).put("p_chat_id", chatId).put("p_display_order", 0))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun linkCommunityChannel(session: SupabaseSession, communityId: String, channelId: String, isAnnouncement: Boolean = false): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_link_community_channel", session = session, body = JSONObject()
            .put("p_community_id", communityId).put("p_channel_id", channelId).put("p_display_order", 0).put("p_is_announcement", isAnnouncement))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun unlinkCommunityChild(session: SupabaseSession, communityId: String, child: CommunityChildUi): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || !child.id.matches(Regex("[0-9a-fA-F-]{36}")) || child.kind !in setOf("group", "channel", "announcement", "community")) return@withContext GatewayResult(error = "Некорректная связь сообщества.")
        if (child.kind == "community") return@withContext setCommunityParent(session, child.id, null)
        val function = if (child.kind == "group") "pulse_unlink_community_chat" else "pulse_unlink_community_channel"
        val key = if (child.kind == "group") "p_chat_id" else "p_channel_id"
        val response = request("POST", "rest/v1/rpc/$function", session = session, body = JSONObject().put("p_community_id", communityId).put(key, child.id))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Связь уже удалена.")
    }

    suspend fun leaveCommunity(session: SupabaseSession, communityId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_leave_community", session = session, body = JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Не удалось выйти из сообщества.")
    }

    suspend fun deleteCommunity(session: SupabaseSession, communityId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_delete_community", session = session, body = JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сообщество не удалено.")
    }

    // ---------------------------------------------------------------------
    // 4.7 Live location. API stores only the latest point and a fixed expiry.
    // ---------------------------------------------------------------------
    suspend fun startLiveLocation(session: SupabaseSession, chatId: String, durationMinutes: Int, label: String = "Геопозиция", recordRoute: Boolean = false): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (durationMinutes !in setOf(15,30,60,120,240,480,720,1440)) return@withContext GatewayResult(error = "Недопустимый срок трансляции.")
        val guard = guardPlaintextMessageMutation(session, chatId)
        if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
        val response = request("POST", "rest/v1/rpc/pulse_start_live_location", session = session, body = JSONObject()
            .put("p_chat_id", chatId).put("p_duration_minutes", durationMinutes).put("p_label", label.take(80)).put("p_record_route", recordRoute))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не создал сеанс геолокации.")
    }

    suspend fun updateLiveLocation(session: SupabaseSession, sessionId: String, latitude: Double, longitude: Double, accuracyMeters: Double?, recordRoute: Boolean = false): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!latitude.isFinite() || latitude !in -90.0..90.0 || !longitude.isFinite() || longitude !in -180.0..180.0 || (accuracyMeters != null && (!accuracyMeters.isFinite() || accuracyMeters !in 0.0..100000.0))) return@withContext GatewayResult(error = "Некорректные координаты.")
        val body = JSONObject().put("p_session_id", sessionId).put("p_latitude", latitude).put("p_longitude", longitude)
            .put("p_accuracy_m", accuracyMeters ?: JSONObject.NULL).put("p_record_route", recordRoute)
        val response = request("POST", "rest/v1/rpc/pulse_update_live_location", session = session, body = body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun stopLiveLocation(session: SupabaseSession, sessionId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/pulse_stop_live_location", session = session, body = JSONObject().put("p_session_id", sessionId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Трансляция уже завершена.")
    }

    suspend fun listLiveLocations(session: SupabaseSession, chatId: String): GatewayResult<List<LiveLocationUi>> = withContext(Dispatchers.IO) {
        val guard = guardPlaintextMessageMutation(session, chatId)
        if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
        val response = request("POST", "rest/v1/rpc/pulse_list_live_locations", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список геопозиций.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> LiveLocationUi(
            row.optString("session_id"), row.optString("user_id"), row.optString("display_name"), row.optDouble("latitude"), row.optDouble("longitude"),
            row.optDouble("accuracy_m").takeUnless { row.isNull("accuracy_m") }, row.optString("updated_at"), row.optString("expires_at"), row.optString("label")
        ) } })
    }

    suspend fun listLiveLocationRoute(session: SupabaseSession, sessionId: String): GatewayResult<List<LiveLocationRoutePointUi>> = withContext(Dispatchers.IO) {
        if (!sessionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный сеанс геопозиции.")
        val response = request("POST", "rest/v1/rpc/pulse_list_live_location_route", session = session,
            body = JSONObject().put("p_session_id", sessionId).put("p_limit", 6000))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Некорректная история маршрута.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
            val lat = row.optDouble("latitude", Double.NaN); val lon = row.optDouble("longitude", Double.NaN)
            if (!lat.isFinite() || lat !in -90.0..90.0 || !lon.isFinite() || lon !in -180.0..180.0) null
            else LiveLocationRoutePointUi(row.optString("session_id"), lat, lon,
                row.optDouble("accuracy_m").takeUnless { row.isNull("accuracy_m") }, row.optString("recorded_at"))
        } }.sortedBy { it.recordedAt })
    }

    suspend fun completeViewOnceMessage(session: SupabaseSession, messageId: String, leaseToken: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Токен просмотра недействителен.")
        val guard = guardMessageMutationById(session, messageId)
        if (guard.error != null) return@withContext guard
        val response = request("POST", "rest/v1/rpc/complete_view_once_message", session = session,
            body = JSONObject().put("p_message_id", messageId).put("p_lease_token", leaseToken))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit)
        else GatewayResult(error = "Сеанс одноразового просмотра уже завершён или заменён.")
    }

    suspend fun releaseViewOnceClaim(session: SupabaseSession, messageId: String, leaseToken: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$")) || !leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) {
            return@withContext GatewayResult(error = "Некорректный сеанс просмотра.")
        }
        val response = request("POST", "rest/v1/rpc/release_view_once_message", session = session,
            body = JSONObject().put("p_message_id", messageId).put("p_lease_token", leaseToken))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = Unit)
    }

    /** Streams one authenticated private Storage object into a caller-owned sink. */
    suspend fun copyStorageObjectTo(
        session: SupabaseSession,
        bucket: String,
        storagePath: String,
        output: java.io.OutputStream,
        maxBytes: Long
    ): GatewayResult<Long> = withContext(Dispatchers.IO) {
        val allowedBuckets = setOf("pulse-media", "pulse-social-media", "pulse-social-media-v2", "pulse-channel-media", "pulse-stories", "pulse-avatars", "pulse-stickers")
        if (bucket !in allowedBuckets || storagePath.isBlank() || storagePath.startsWith("/") ||
            storagePath.split('/').any { it.isBlank() || it == "." || it == ".." } || maxBytes <= 0L) {
            return@withContext GatewayResult(error = "Недопустимый путь медиафайла резервной копии.")
        }
        val encoded = storagePath.split('/').joinToString("/") { enc(it) }
        val url = projectUrl.trimEnd('/') + "/storage/v1/object/$bucket/$encoded"
        try {
            val request = Request.Builder().url(url)
                .header("apikey", publishableKey)
                .header("Authorization", "Bearer ${session.accessToken}")
                .get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext GatewayResult(error = "Не удалось получить медиафайл из $bucket (HTTP ${response.code}).")
                }
                val body = response.body ?: return@withContext GatewayResult(error = "Storage вернул пустой ответ для $storagePath.")
                if (body.contentLength() > maxBytes) {
                    return@withContext GatewayResult(error = "Медиафайл $storagePath превышает лимит ${maxBytes / 1024 / 1024} МБ.")
                }
                var copied = 0L
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        copied += count
                        if (copied > maxBytes) return@withContext GatewayResult(error = "Медиафайл $storagePath превысил допустимый размер.")
                        output.write(buffer, 0, count)
                    }
                }
                GatewayResult(value = copied)
            }
        } catch (error: Exception) {
            GatewayResult(error = "Ошибка скачивания медиафайла $storagePath: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Downloads a complete account-data snapshot from the authenticated Edge Function. */
    suspend fun exportAccountData(session: SupabaseSession): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request(
            "POST", "functions/v1/account-management", session = session,
            body = JSONObject().put("action", "export")
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val payload = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный файл экспорта.")
        if (payload.optString("kind") != "pulse-account-backup" || payload.optInt("schema_version") != 1) {
            return@withContext GatewayResult(error = "Формат экспорта не поддерживается этой версией приложения.")
        }
        GatewayResult(value = payload)
    }

    /** Restores only account-owned preferences into the same signed-in account. */
    suspend fun restoreAccountData(session: SupabaseSession, backup: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val sourceData = backup.optJSONObject("data")
            ?: return@withContext GatewayResult(error = "В архиве отсутствует раздел персональных настроек.")
        val safeData = JSONObject()
        listOf(
            "profile", "presence", "chat_user_settings", "saved_searches", "recent_searches",
            "notification_preferences", "notification_quiet_hours", "blocked_users"
        ).forEach { key -> if (sourceData.has(key)) safeData.put(key, sourceData.opt(key)) }
        val safeBackup = JSONObject()
            .put("kind", backup.optString("kind"))
            .put("schema_version", backup.optInt("schema_version"))
            .put("user_id", backup.optString("user_id"))
            .put("data", safeData)
        val response = request(
            "POST", "functions/v1/account-management", session = session,
            body = JSONObject().put("action", "restore").put("backup", safeBackup)
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val payload = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ восстановления.")
        GatewayResult(value = payload)
    }

    /** Uploads one bounded archive object into the caller's private, temporary staging folder. */
    suspend fun uploadBackupStagingObject(
        session: SupabaseSession, stagingPath: String, file: File, mimeType: String
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!stagingPath.startsWith("${session.userId}/") || stagingPath.startsWith("/") ||
            stagingPath.split('/').any { it.isBlank() || it == "." || it == ".." } ||
            !file.isFile || file.length() !in 1..(32L * 1024L * 1024L) || mimeType.length > 120) {
            return@withContext GatewayResult(error = "Недопустимый объект staging-архива.")
        }
        val encoded = stagingPath.split('/').joinToString("/") { enc(it) }
        val url = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-backup-staging/$encoded"
        val request = Request.Builder().url(url)
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
            .header("x-upsert", "false")
            .post(file.asRequestBody((mimeType.ifBlank { "application/octet-stream" }).toMediaType()))
            .build()
        try {
            mediaUploadClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) GatewayResult(value = Unit)
                else GatewayResult(error = "Не удалось загрузить временный объект резервной копии (HTTP ${response.code}): ${response.body?.string().orEmpty().take(500)}", statusCode = response.code)
            }
        } catch (error: Exception) {
            GatewayResult(error = "Ошибка загрузки временного объекта: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Restores a portable backup into isolated, read-only archive chats under the current account. */
    suspend fun restoreFullAccountArchive(
        session: SupabaseSession, restoreId: String, snapshotPath: String, stagedMedia: JSONArray
    ): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        if (!restoreId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !snapshotPath.startsWith("${session.userId}/$restoreId/") || stagedMedia.length() > 10_000 ||
            stagedMedia.toString().length > 8 * 1024 * 1024) {
            return@withContext GatewayResult(error = "Некорректный манифест полного восстановления.")
        }
        val response = request("POST", "functions/v1/account-management", session = session,
            body = JSONObject().put("action", "restore_full_archive").put("restore_id", restoreId)
                .put("snapshot_path", snapshotPath).put("staged_media", stagedMedia))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ полного восстановления."))
    }

    /** Removes only a pre-restore upload folder. Server refuses cleanup after restore processing starts. */
    suspend fun abortFullAccountRestoreStaging(session: SupabaseSession, restoreId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!restoreId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор восстановления.")
        val response = request("POST", "functions/v1/account-management", session = session,
            body = JSONObject().put("action", "abort_restore_staging").put("restore_id", restoreId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = Unit)
    }

    /** Deletes the authenticated Supabase user. The Edge Function enforces recent re-authentication. */
    suspend fun deleteAccount(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request(
            "POST", "functions/v1/account-management", session = session,
            body = JSONObject().put("action", "delete").put("confirmation", "DELETE")
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val payload = runCatching { JSONObject(response.second) }.getOrNull()
        if (payload?.optBoolean("deleted") == true) GatewayResult(value = Unit)
        else GatewayResult(error = "Сервер не подтвердил удаление аккаунта.")
    }

    suspend fun upsertProfile(session: SupabaseSession, displayName: String) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("id", session.userId)
            .put("display_name", displayName.ifBlank { session.email.substringBefore('@') })
        request(
            method = "POST",
            path = "rest/v1/profiles?on_conflict=id",
            session = session,
            body = body,
            prefer = "resolution=merge-duplicates,return=minimal"
        )
    }

    suspend fun loadProfilePreview(session: SupabaseSession, userId: String): GatewayResult<CloudProfile> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/profiles?select=id,display_name,username&id=eq.${enc(userId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Профиль пользователя не найден.")
        GatewayResult(value = CloudProfile(row.optString("id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }))
    }

    suspend fun loadOwnProfile(session: SupabaseSession): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
        val response = request(
            "GET",
            "rest/v1/profiles?select=id,display_name,username,bio,avatar_url&id=eq.${enc(session.userId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Профиль ещё не создан. Повторите вход или выполните SQL-миграцию.")
        GatewayResult(value = row.toCloudUserProfile())
    }

    suspend fun updateOwnProfile(
        session: SupabaseSession,
        displayName: String,
        username: String,
        bio: String
    ): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
        val cleanName = displayName.trim()
        val cleanUsername = ProfileRules.normalizeUsername(username)
        val cleanBio = bio.trim()
        ProfileRules.validateDisplayName(cleanName)?.let { return@withContext GatewayResult(error = it) }
        ProfileRules.validateUsername(cleanUsername)?.let { return@withContext GatewayResult(error = it) }
        ProfileRules.validateBio(cleanBio)?.let { return@withContext GatewayResult(error = it) }
        val body = JSONObject()
            .put("display_name", cleanName)
            .put("username", cleanUsername)
            .put("bio", cleanBio.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        val response = request(
            "PATCH", "rest/v1/profiles?id=eq.${enc(session.userId)}",
            session = session, body = body, prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул обновлённый профиль.")
        GatewayResult(value = row.toCloudUserProfile())
    }

    suspend fun uploadProfileAvatar(
        session: SupabaseSession,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext GatewayResult(error = "Файл изображения пустой.")
        if (bytes.size > 5 * 1024 * 1024) return@withContext GatewayResult(error = "Аватар должен быть не больше 5 МБ.")
        if (!mimeType.startsWith("image/")) return@withContext GatewayResult(error = "Для аватара выберите изображение.")
        val ext = when (mimeType.lowercase(Locale.ROOT)) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
        val objectName = "${session.userId}/${java.util.UUID.randomUUID()}.$ext"
        val encoded = objectName.split('/').joinToString("/") { enc(it) }
        val uploadRequest = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-avatars/$encoded")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("x-upsert", "true")
            .header("Content-Type", mimeType)
            .post(bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val uploadResult = try {
            mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) }
        } catch (error: Exception) {
            0 to (error.message ?: "Ошибка загрузки аватара")
        }
        if (uploadResult.first !in 200..299) return@withContext GatewayResult(error = errorMessage(uploadResult.second))
        val publicUrl = projectUrl.trimEnd('/') + "/storage/v1/object/public/pulse-avatars/$encoded"
        val update = request(
            "PATCH", "rest/v1/profiles?id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("avatar_url", publicUrl),
            prefer = "return=representation"
        )
        if (update.first !in 200..299) return@withContext GatewayResult(error = "Аватар загружен, но профиль не обновлён: ${errorMessage(update.second)}")
        val row = runCatching { JSONArray(update.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать обновлённый профиль.")
        GatewayResult(value = row.toCloudUserProfile())
    }

    suspend fun loadGroupPolls(session: SupabaseSession, chatId: String): GatewayResult<List<GroupPollUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_polls", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать опросы.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val raw = row.optJSONArray("options") ?: JSONArray()
            val opts = (0 until raw.length()).mapNotNull { j ->
                val o = raw.optJSONObject(j) ?: return@mapNotNull null
                GroupPollOptionUi(o.optString("id"), o.optString("text"), o.optInt("votes"), o.optBoolean("voted_by_me"))
            }
            GroupPollUi(row.optString("id"), row.optString("question"), row.optString("created_by"),
                row.optString("created_at"), row.optBoolean("is_closed"), opts, row.optBoolean("is_anonymous"))
        })
    }

    suspend fun createGroupPoll(session: SupabaseSession, chatId: String, question: String, options: List<String>, anonymous: Boolean = false): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/create_group_poll", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_question", question).put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun updateGroupPoll(session: SupabaseSession, pollId: String, question: String, options: List<String>, anonymous: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/update_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId).put("p_question", question)
                .put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun deleteGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/delete_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun voteGroupPoll(session: SupabaseSession, pollId: String, optionId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/vote_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId).put("p_option_id", optionId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun closeGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/close_group_poll", session = session, body = JSONObject().put("p_poll_id", pollId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun loadGroupEvents(session: SupabaseSession, chatId: String): GatewayResult<List<GroupEventUi>> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/list_group_events", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (r.first !in 200..299) return@withContext GatewayResult(error = errorMessage(r.second))
        val a = runCatching { JSONArray(r.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать события.") }
        GatewayResult(value = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            GroupEventUi(o.optString("id"), o.optString("title"), o.optString("description"),
                o.optString("starts_at"), o.optString("created_by"), o.optString("created_at"),
                o.optInt("going_count"), o.optInt("maybe_count"), o.optInt("declined_count"), o.optString("my_status"))
        })
    }

    suspend fun createGroupEvent(session: SupabaseSession, chatId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/create_group_event", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_title", title).put("p_description", description).put("p_starts_at", startsAt))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun updateGroupEvent(session: SupabaseSession, eventId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/update_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId).put("p_title", title)
                .put("p_description", description).put("p_starts_at", startsAt))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun respondToGroupEvent(session: SupabaseSession, eventId: String, status: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/respond_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId).put("p_status", status))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun deleteGroupEvent(session: SupabaseSession, eventId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/delete_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun loadGroupMembers(session: SupabaseSession, chatId: String): GatewayResult<List<GroupMemberUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_members", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать участников группы.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            GroupMemberUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
                row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                row.optString("role", "member"), row.optString("joined_at"),
                row.optString("muted_until").takeIf { it.isNotBlank() && it != "null" })
        })
    }

    suspend fun loadGroupPermissions(session: SupabaseSession, chatId: String): GatewayResult<GroupPermissionsUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_group_permissions_v2", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) ?: JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать права группы.")
        GatewayResult(value = GroupPermissionsUi(
            membersCanSend = row.optBoolean("members_can_send", true),
            adminsCanEditInfo = row.optBoolean("admins_can_edit_info", true),
            adminsCanPin = row.optBoolean("admins_can_pin", true),
            membersCanSendMedia = row.optBoolean("members_can_send_media", true),
            membersCanCreateTopics = row.optBoolean("members_can_create_topics", true),
            membersCanInvite = row.optBoolean("members_can_invite", false),
            requireJoinApproval = row.optBoolean("require_join_approval", false),
            slowModeSeconds = row.optInt("slow_mode_seconds", 0),
            maxMessagesPer10Seconds = row.optInt("max_messages_per_10s", 8),
            antiSpamEnabled = row.optBoolean("anti_spam_enabled", true)
        ))
    }

    suspend fun updateGroupPermissions(session: SupabaseSession, chatId: String, permissions: GroupPermissionsUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/update_group_permissions_v2", session = session,
            body = JSONObject().put("p_chat_id", chatId)
                .put("p_members_can_send", permissions.membersCanSend)
                .put("p_admins_can_edit_info", permissions.adminsCanEditInfo)
                .put("p_admins_can_pin", permissions.adminsCanPin)
                .put("p_members_can_send_media", permissions.membersCanSendMedia)
                .put("p_members_can_create_topics", permissions.membersCanCreateTopics)
                .put("p_members_can_invite", permissions.membersCanInvite)
                .put("p_require_join_approval", permissions.requireJoinApproval)
                .put("p_slow_mode_seconds", permissions.slowModeSeconds)
                .put("p_max_messages_per_10s", permissions.maxMessagesPer10Seconds)
                .put("p_anti_spam_enabled", permissions.antiSpamEnabled))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setGroupMemberPermissions(session: SupabaseSession, chatId: String, userId: String, permissions: GroupMemberPermissionUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_group_member_permissions", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId)
                .put("p_can_send_messages", permissions.canSendMessages)
                .put("p_can_send_media", permissions.canSendMedia)
                .put("p_can_create_topics", permissions.canCreateTopics)
                .put("p_can_invite", permissions.canInvite))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadGroupMemberPermissions(session: SupabaseSession, chatId: String, userId: String): GatewayResult<GroupMemberPermissionUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_group_member_permissions", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось загрузить индивидуальные права.")
        GatewayResult(value = GroupMemberPermissionUi(
            row.optBoolean("can_send_messages", true), row.optBoolean("can_send_media", true),
            row.optBoolean("can_create_topics", true), row.optBoolean("can_invite", false)
        ))
    }

    suspend fun bulkModerateGroupMembers(session: SupabaseSession, chatId: String, userIds: List<String>, action: String, durationMinutes: Int = 60): GatewayResult<Int> = withContext(Dispatchers.IO) {
        val ids = JSONArray().apply { userIds.distinct().forEach(::put) }
        val response = request("POST", "rest/v1/rpc/bulk_moderate_group_members", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_ids", ids)
                .put("p_action", action).put("p_duration_minutes", durationMinutes))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').toIntOrNull() ?: userIds.size)
    }

    suspend fun listGroupJoinRequests(session: SupabaseSession, chatId: String): GatewayResult<List<GroupJoinRequestUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_join_requests", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_limit", 50))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать заявки.") }
        GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
            GroupJoinRequestUi(row.optString("id"), row.optString("user_id"), row.optString("display_name", "Пользователь"),
                row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
        } })
    }

    suspend fun reviewGroupJoinRequest(session: SupabaseSession, chatId: String, requestId: String, approve: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/review_group_join_request", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_request_id", requestId).put("p_approve", approve))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun createGroupInviteLink(session: SupabaseSession, chatId: String, expiresInHours: Int = 168, maxUses: Int = 20): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/create_group_invite_link", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_expires_in_hours", expiresInHours).put("p_max_uses", maxUses))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val code = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
            ?: response.second.trim().trim('"').takeIf { it.isNotBlank() }
        GatewayResult(value = code)
    }


    suspend fun listGroupInviteLinks(session: SupabaseSession, chatId: String): GatewayResult<List<GroupInviteUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_invite_links", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_limit", 30))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать приглашения.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
            GroupInviteUi(row.optString("id"), row.optString("created_at"), row.optString("expires_at"),
                row.optInt("max_uses"), row.optInt("uses_count"),
                row.optString("revoked_at").takeIf { it.isNotBlank() && it != "null" })
        } })
    }

    suspend fun revokeGroupInviteLink(session: SupabaseSession, chatId: String, inviteId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/revoke_group_invite_link", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_invite_id", inviteId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun acceptGroupInvite(session: SupabaseSession, code: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = code.trim()
        if (!clean.matches(Regex("[A-Fa-f0-9]{48}"))) return@withContext GatewayResult(error = "Код приглашения недействителен.")
        val response = request("POST", "rest/v1/rpc/accept_group_invite", session = session,
            body = JSONObject().put("p_code", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val chatId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
        GatewayResult(value = chatId, error = if (chatId == null) "Сервер не вернул группу." else null)
    }

    suspend fun requestGroupJoin(session: SupabaseSession, chatId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/request_group_join", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val requestId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
        GatewayResult(value = requestId)
    }

    suspend fun reportGroupMessage(session: SupabaseSession, chatId: String, messageId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/report_group_message", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageId).put("p_reason", reason).put("p_details", details.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val reportId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
        GatewayResult(value = reportId)
    }

    suspend fun reportGroupMember(session: SupabaseSession, chatId: String, userId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/report_group_member", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).put("p_reason", reason).put("p_details", details.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val reportId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
        GatewayResult(value = reportId, error = if (reportId == null) "Сервер не вернул идентификатор жалобы." else null)
    }

    suspend fun listGroupReports(session: SupabaseSession, chatId: String): GatewayResult<List<GroupReportUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_reports", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_limit", 50))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать жалобы.") }
        GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
            GroupReportUi(row.optString("id"), row.optString("message_id").takeIf { it.isNotBlank() && it != "null" },
                row.optString("reported_user_id").takeIf { it.isNotBlank() && it != "null" }, row.optString("reporter_name"),
                row.optString("reported_user_name").takeIf { it.isNotBlank() && it != "null" },
                row.optString("reason"), row.optString("details"), row.optString("status"), row.optString("created_at"),
                row.optString("review_note"))
        } })
    }

    suspend fun reviewGroupReport(
        session: SupabaseSession, chatId: String, reportId: String, status: String, reviewNote: String = ""
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/review_group_report", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_report_id", reportId)
                .put("p_status", status).put("p_review_note", reviewNote.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Resolves effective topic-creation permission for the current member, including owner overrides. */
    suspend fun canCurrentUserCreateGroupTopics(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/group_member_can_create_topics", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
    }

    /** Resolves the current user's effective invite permission, including per-member overrides. */
    suspend fun canCurrentUserInviteToGroup(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/group_member_can_invite", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
    }

    suspend fun listGroupTopics(session: SupabaseSession, chatId: String): GatewayResult<List<GroupTopicUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_topics", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать темы группы.") }
        GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
            GroupTopicUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optString("created_by"),
                row.optString("created_at"), row.optBoolean("is_closed"), row.optLong("message_count"),
                row.optString("last_message_at").takeIf { it.isNotBlank() && it != "null" },
                row.optString("notification_mode", "all"), row.optBoolean("is_pinned"), row.optLong("unread_count"))
        } })
    }

    suspend fun createGroupTopic(session: SupabaseSession, chatId: String, title: String, description: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/create_group_topic", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_title", title.trim()).put("p_description", description.trim()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() })
    }

    suspend fun setGroupTopicPreferences(
        session: SupabaseSession, chatId: String, topicId: String,
        notificationMode: String? = null, pinned: Boolean? = null
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId)
        body.put("p_notification_mode", notificationMode ?: JSONObject.NULL)
        body.put("p_is_pinned", pinned ?: JSONObject.NULL)
        val response = request("POST", "rest/v1/rpc/set_group_topic_preferences", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun markGroupTopicRead(session: SupabaseSession, chatId: String, topicId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_group_topic_read", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun updateGroupTopic(
        session: SupabaseSession, chatId: String, topicId: String, title: String, description: String
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/update_group_topic", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId)
                .put("p_title", title.trim()).put("p_description", description.trim()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setGroupTopicClosed(session: SupabaseSession, chatId: String, topicId: String, closed: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_group_topic_closed", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId).put("p_closed", closed))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteGroupTopic(session: SupabaseSession, chatId: String, topicId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_group_topic", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadGroupTopicMessages(
        session: SupabaseSession, chatId: String, topicId: String, threadRootId: String? = null,
        beforeCreatedAt: String? = null
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(
            error = "Сообщения темы защищены E2E и недоступны этому клиенту для расшифровки.", statusCode = 409
        )
        val threadFilter = if (threadRootId.isNullOrBlank()) "thread_root_id=is.null" else "thread_root_id=eq.${enc(threadRootId)}"
        val beforeFilter = beforeCreatedAt?.takeIf { it.isNotBlank() }?.let { "&created_at=lt.${enc(it)}" }.orEmpty()
        // Fetch newest-first, then reverse for chronological Compose rendering. A timestamp cursor
        // avoids offset pagination shifting when new messages arrive while the user is scrolling.
        val response = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&topic_id=eq.${enc(topicId)}&$threadFilter$beforeFilter&order=created_at.desc&limit=100", session = session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать сообщения темы.") }
        GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement()) }.asReversed())
    }


    suspend fun setGroupMemberRestriction(
        session: SupabaseSession, chatId: String, userId: String, durationMinutes: Int?
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId)
        if (durationMinutes == null) body.put("p_duration_minutes", JSONObject.NULL)
        else body.put("p_duration_minutes", durationMinutes)
        val response = request("POST", "rest/v1/rpc/set_group_member_restriction", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadGroupAdminActions(session: SupabaseSession, chatId: String): GatewayResult<List<GroupAdminActionUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_admin_actions", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_limit", 100))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось прочитать журнал действий.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            GroupAdminActionUi(
                row.optString("actor_name", "Администратор"),
                row.optString("target_name", "Участник"),
                row.optString("action", ""),
                row.optString("created_at", ""),
                row.optString("details").takeIf { it.isNotBlank() && it != "null" }
            )
        })
    }

    suspend fun addGroupMember(session: SupabaseSession, chatId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/add_group_member", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_username", username.trim().removePrefix("@")))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setGroupMemberRole(session: SupabaseSession, chatId: String, userId: String, role: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_group_member_role", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).put("p_role", role))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun removeGroupMember(session: SupabaseSession, chatId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/remove_group_member", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun renameGroup(session: SupabaseSession, chatId: String, title: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/rename_group", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_title", title.trim()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun leaveGroup(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/leave_group", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun searchEverything(session: SupabaseSession, query: String): GatewayResult<List<GlobalSearchResultUi>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())
        val response = request("POST", "rest/v1/rpc/search_pulse", session = session,
            body = JSONObject().put("p_query", clean).put("p_limit", 80))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        }
        val candidateParentIds = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("parent_id")?.takeIf { it.isNotBlank() && it != "null" }
        }.toSet()
        val activeE2e = activeE2EChatIds(session, candidateParentIds)
        val protectedChats = activeE2e.value ?: return@withContext GatewayResult(error = activeE2e.error ?: "Не удалось проверить E2E-чаты.", statusCode = activeE2e.statusCode)
        // Hidden state is per-user metadata. Do not return hidden chat names/previews from
        // global search while the caller has not completed that chat's separate PIN gate.
        val hiddenChats = linkedSetOf<String>()
        var hiddenOffset = 0
        while (true) {
            val hiddenResponse = request("GET", "rest/v1/chat_user_settings?select=chat_id&user_id=eq.${enc(session.userId)}&is_hidden=eq.true&order=chat_id.asc&limit=500&offset=$hiddenOffset", session)
            if (hiddenResponse.first !in 200..299) return@withContext GatewayResult(
                error = "Не удалось проверить список скрытых чатов; глобальный поиск временно закрыт для защиты приватности.",
                statusCode = hiddenResponse.first
            )
            val hiddenRows = runCatching { JSONArray(hiddenResponse.second) }.getOrElse {
                return@withContext GatewayResult(error = "Не удалось проверить настройки скрытых чатов.")
            }
            for (rowIndex in 0 until hiddenRows.length()) {
                hiddenRows.optJSONObject(rowIndex)?.optString("chat_id")?.takeIf { id -> id.isNotBlank() && id != "null" }?.let(hiddenChats::add)
            }
            if (hiddenRows.length() < 500) break
            hiddenOffset += 500
            if (hiddenOffset > 50_000) return@withContext GatewayResult(error = "Слишком много скрытых чатов; глобальный поиск закрыт для защиты приватности.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val parentId = row.optString("parent_id").takeIf { it.isNotBlank() && it != "null" }
            val resultId = row.optString("result_id")
            val resultType = row.optString("result_type")
            if ((parentId != null && parentId in protectedChats) || (parentId != null && parentId in hiddenChats) ||
                (resultType == "chat" && resultId in hiddenChats)) return@mapNotNull null
            GlobalSearchResultUi(
                type = row.optString("result_type"), id = row.optString("result_id"),
                title = row.optString("title"), subtitle = row.optString("subtitle"),
                preview = row.optString("preview"), createdAt = row.optString("created_at"),
                parentId = parentId
            )
        })
    }

    /** Loads the signed-in user's recent global-search queries from Supabase. */
    suspend fun listRecentGlobalSearches(session: SupabaseSession): GatewayResult<List<String>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/user_recent_searches?select=query&order=updated_at.desc&limit=12", session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать историю поиска.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("query")?.trim()?.takeIf { it.length >= 2 }
        }.distinctBy { it.lowercase(Locale.ROOT) }.take(12))
    }

    private fun recentGlobalSearchKey(query: String): String = MessageDigest.getInstance("SHA-256")
        .digest(query.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    /** Upserts a recent query, keeping one cloud row per normalized query. */
    suspend fun upsertRecentGlobalSearch(session: SupabaseSession, query: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext GatewayResult(value = true)
        val body = JSONObject().put("search_key", recentGlobalSearchKey(clean)).put("query", clean)
        val response = request(
            "POST", "rest/v1/user_recent_searches?on_conflict=user_id,search_key", session = session,
            body = body, prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Clears only the authenticated user's cloud search history; RLS remains authoritative. */
    suspend fun clearRecentGlobalSearches(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request(
            "DELETE", "rest/v1/user_recent_searches?user_id=eq.${enc(session.userId)}", session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Loads the signed-in user's saved global-search presets from Supabase. */
    suspend fun listSavedGlobalSearches(session: SupabaseSession): GatewayResult<List<SavedGlobalSearchCloudUi>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET",
            "rest/v1/user_saved_searches?select=query,filters&order=updated_at.desc&limit=100",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать сохранённые поиски.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val filters = row.optJSONObject("filters") ?: JSONObject()
            val savedQuery = row.optString("query").trim()
            if (savedQuery.length < 2) return@mapNotNull null
            SavedGlobalSearchCloudUi(
                query = savedQuery,
                fromDate = filters.optString("fromDate").takeIf { it.isNotBlank() && it != "null" },
                toDate = filters.optString("toDate").takeIf { it.isNotBlank() && it != "null" },
                author = filters.optString("author"),
                messageType = filters.optString("messageType"),
                minSizeMb = filters.optString("minSizeMb"),
                maxSizeMb = filters.optString("maxSizeMb"),
                sortMode = if (filters.optString("sortMode") == "newest") "newest" else "relevance"
            )
        })
    }

    fun savedGlobalSearchKey(saved: SavedGlobalSearchCloudUi): String {
        val canonical = listOf(saved.query.trim(), saved.fromDate.orEmpty(), saved.toDate.orEmpty(), saved.author,
            saved.messageType, saved.minSizeMb, saved.maxSizeMb, saved.sortMode).joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** Upserts a preset. The deterministic key makes repeated saves idempotent. */
    suspend fun upsertSavedGlobalSearch(session: SupabaseSession, saved: SavedGlobalSearchCloudUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val key = savedGlobalSearchKey(saved)
        val filters = JSONObject()
            .put("fromDate", saved.fromDate ?: JSONObject.NULL)
            .put("toDate", saved.toDate ?: JSONObject.NULL)
            .put("author", saved.author)
            .put("messageType", saved.messageType)
            .put("minSizeMb", saved.minSizeMb)
            .put("maxSizeMb", saved.maxSizeMb)
            .put("sortMode", if (saved.sortMode == "newest") "newest" else "relevance")
        val body = JSONObject().put("search_key", key).put("query", saved.query.trim()).put("filters", filters)
        val response = request(
            "POST", "rest/v1/user_saved_searches?on_conflict=user_id,search_key", session = session,
            body = body, prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteSavedGlobalSearch(session: SupabaseSession, saved: SavedGlobalSearchCloudUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val key = savedGlobalSearchKey(saved)
        val response = request(
            "DELETE", "rest/v1/user_saved_searches?search_key=eq.$key", session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /**
     * Searches Pulse with optional message filters. Calendar dates are converted
     * from the device timezone to ISO-8601 boundaries before the Supabase RPC.
     */
    suspend fun searchEverythingAdvanced(
        session: SupabaseSession,
        query: String,
        fromDate: String? = null,
        toDate: String? = null,
        authorQuery: String? = null,
        messageType: String? = null,
        minSizeBytes: Long? = null,
        maxSizeBytes: Long? = null,
        sortMode: String = "relevance",
        pageSize: Int = 51,
        offset: Int = 0
    ): GatewayResult<List<GlobalSearchResultUi>> = withContext(Dispatchers.IO) {
        val parsed = parseSearchOperators(query)
        val clean = parsed.terms.trim()
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())

        val effectiveFrom = fromDate ?: parsed.afterDate
        val effectiveTo = toDate ?: parsed.beforeDate
        val effectiveAuthor = authorQuery ?: parsed.author
        val effectiveType = messageType ?: parsed.messageType
        val fromTimestamp = effectiveFrom?.let { localDateBoundary(it, endOfDay = false) }
        val toTimestamp = effectiveTo?.let { localDateBoundary(it, endOfDay = true) }
        if ((effectiveFrom != null && fromTimestamp == null) || (effectiveTo != null && toTimestamp == null)) {
            return@withContext GatewayResult(error = "Некорректная дата в операторе поиска. Используйте YYYY-MM-DD.")
        }

        val body = JSONObject()
            .put("p_query", clean)
            .put("p_from", fromTimestamp ?: JSONObject.NULL)
            .put("p_to", toTimestamp ?: JSONObject.NULL)
            .put("p_author_query", effectiveAuthor?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("p_message_type", effectiveType?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("p_chat_query", parsed.chat?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("p_min_size", minSizeBytes ?: JSONObject.NULL)
            .put("p_max_size", maxSizeBytes ?: JSONObject.NULL)
            .put("p_limit", pageSize.coerceIn(1, 100))
            .put("p_offset", offset.coerceAtLeast(0))
            .put("p_sort_mode", if (sortMode == "newest") "newest" else "relevance")

        val response = request("POST", "rest/v1/rpc/search_pulse_advanced", session = session, body = body)
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        }
        val candidateParentIds = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("parent_id")?.takeIf { it.isNotBlank() && it != "null" }
        }.toSet()
        val activeE2e = activeE2EChatIds(session, candidateParentIds)
        val protectedChats = activeE2e.value ?: return@withContext GatewayResult(error = activeE2e.error ?: "Не удалось проверить E2E-чаты.", statusCode = activeE2e.statusCode)
        // Hidden state is per-user metadata. Do not return hidden chat names/previews from
        // global search while the caller has not completed that chat's separate PIN gate.
        val hiddenChats = linkedSetOf<String>()
        var hiddenOffset = 0
        while (true) {
            val hiddenResponse = request("GET", "rest/v1/chat_user_settings?select=chat_id&user_id=eq.${enc(session.userId)}&is_hidden=eq.true&order=chat_id.asc&limit=500&offset=$hiddenOffset", session)
            if (hiddenResponse.first !in 200..299) return@withContext GatewayResult(
                error = "Не удалось проверить список скрытых чатов; глобальный поиск временно закрыт для защиты приватности.",
                statusCode = hiddenResponse.first
            )
            val hiddenRows = runCatching { JSONArray(hiddenResponse.second) }.getOrElse {
                return@withContext GatewayResult(error = "Не удалось проверить настройки скрытых чатов.")
            }
            for (rowIndex in 0 until hiddenRows.length()) {
                hiddenRows.optJSONObject(rowIndex)?.optString("chat_id")?.takeIf { id -> id.isNotBlank() && id != "null" }?.let(hiddenChats::add)
            }
            if (hiddenRows.length() < 500) break
            hiddenOffset += 500
            if (hiddenOffset > 50_000) return@withContext GatewayResult(error = "Слишком много скрытых чатов; глобальный поиск закрыт для защиты приватности.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val parentId = row.optString("parent_id").takeIf { it.isNotBlank() && it != "null" }
            val resultId = row.optString("result_id")
            val resultType = row.optString("result_type")
            if ((parentId != null && parentId in protectedChats) || (parentId != null && parentId in hiddenChats) ||
                (resultType == "chat" && resultId in hiddenChats)) return@mapNotNull null
            GlobalSearchResultUi(
                type = row.optString("result_type"), id = row.optString("result_id"),
                title = row.optString("title"), subtitle = row.optString("subtitle"),
                preview = row.optString("preview"), createdAt = row.optString("created_at"),
                parentId = parentId
            )
        })
    }

    private data class ParsedSearchOperators(
        val terms: String,
        val author: String? = null,
        val afterDate: String? = null,
        val beforeDate: String? = null,
        val messageType: String? = null,
        val chat: String? = null
    )

    /** Supports from:, after:, before:, type: and in: without changing ordinary query text. */
    private fun parseSearchOperators(raw: String): ParsedSearchOperators {
        val operator = Regex("""(?i)(?:^|\s)(from|after|before|type|in):(?:"([^"]+)"|'([^']+)'|([^\s]+))""")
        var author: String? = null
        var after: String? = null
        var before: String? = null
        var type: String? = null
        var chat: String? = null
        val cleaned = StringBuilder(raw)
        operator.findAll(raw).toList().asReversed().forEach { match ->
            val key = match.groupValues[1].lowercase(Locale.ROOT)
            val value = (match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value ?: "").trim()
            var consume = value.isNotEmpty()
            if (consume) when (key) {
                "from" -> author = value
                "after" -> after = value
                "before" -> before = value
                "in" -> chat = value
                "type" -> {
                    val normalized = when (value.lowercase(Locale.ROOT)) {
                        "photo" -> "image"
                        "voice-message" -> "voice"
                        else -> value.lowercase(Locale.ROOT)
                    }
                    if (normalized in setOf("text", "image", "video", "audio", "file", "voice", "album", "system")) type = normalized
                    else consume = false
                }
            }
            if (consume) cleaned.replace(match.range.first, match.range.last + 1, " ")
        }
        return ParsedSearchOperators(cleaned.toString().replace(Regex("\\s+"), " ").trim(), author, after, before, type, chat)
    }

    private fun localDateBoundary(date: String, endOfDay: Boolean): String? {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val parsePosition = ParsePosition(0)
        val parsed = parser.parse(date, parsePosition)
            ?.takeIf { parsePosition.index == date.length } ?: return null
        val calendar = Calendar.getInstance().apply {
            time = parsed
            if (endOfDay) add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
            .format(calendar.time)
    }

    /** Applies a durable, idempotent chat/group operation with optimistic revision checking. */
    suspend fun applyOfflineChatOperation(
        session: SupabaseSession, operationId: String, chatId: String, kind: String,
        payload: JSONObject, baseRevision: Long?
    ): GatewayResult<OfflineChatOperationResult> = withContext(Dispatchers.IO) {
        val allowed = setOf("group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy", "chat_settings", "edit", "delete", "reaction", "pin")
        if (kind !in allowed || !operationId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !chatId.matches(Regex("[0-9a-fA-F-]{36}")) || payload.toString().length > 16384) {
            return@withContext GatewayResult(error = "Некорректная офлайн-операция.")
        }
        if (kind in setOf("edit", "delete", "reaction", "pin")) {
            val e2eState = isE2EChatActive(session, chatId)
            if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
            if (e2eState.value == true) return@withContext GatewayResult(
                error = "Изменение заблокировано: этот клиент пока не поддерживает MLS-операции для E2E-чата.", statusCode = 409
            )
        }
        val response = if (kind == "chat_settings") {
            request("POST", "rest/v1/rpc/apply_chat_settings_v2", session = session,
                body = JSONObject().put("p_operation_id", operationId).put("p_chat_id", chatId)
                    .put("p_payload", payload).put("p_base_revision", baseRevision ?: JSONObject.NULL))
        } else request("POST", "rest/v1/rpc/apply_offline_chat_operation", session = session,
            body = JSONObject().put("p_operation_id", operationId).put("p_chat_id", chatId)
                .put("p_kind", kind).put("p_payload", payload).put("p_base_revision", baseRevision ?: JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val result = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный результат синхронизации.")
        val status = result.optString("status")
        if (status !in setOf("applied", "conflict")) return@withContext GatewayResult(error = "Неизвестный результат офлайн-операции.")
        GatewayResult(value = OfflineChatOperationResult(status, result.optLong("revision", result.optLong("current_revision", 0L))))
    }

    suspend fun loadEncryptedChatDraft(session: SupabaseSession, chatId: String): GatewayResult<EncryptedDraftSnapshot?> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/chat_drafts?select=chat_id,device_id,revision,encrypted_payload,payload_hash,updated_at&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(value = null)
        val updatedAt = runCatching { java.time.Instant.parse(row.optString("updated_at")).toEpochMilli() }.getOrDefault(0L)
        GatewayResult(value = EncryptedDraftSnapshot(
            chatId = row.optString("chat_id"), deviceId = row.optString("device_id"),
            revision = row.optLong("revision"), encryptedPayload = row.optString("encrypted_payload"),
            payloadHash = row.optString("payload_hash"), updatedAtEpochMs = updatedAt
        ))
    }

    /** Revision compare-and-set; callers must encrypt and hash draft payload before calling. */
    suspend fun saveEncryptedChatDraft(
        session: SupabaseSession, chatId: String, deviceId: String, revision: Long,
        encryptedPayload: String, payloadHash: String
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (revision <= 0 || deviceId.length !in 8..128 || encryptedPayload.isBlank() || encryptedPayload.length > 65536 || payloadHash.length !in 32..128) {
            return@withContext GatewayResult(error = "Некорректный зашифрованный черновик.")
        }
        val response = request(
            "POST", "rest/v1/rpc/upsert_chat_draft", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_device_id", deviceId)
                .put("p_revision", revision).put("p_encrypted_payload", encryptedPayload).put("p_payload_hash", payloadHash)
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = response.second.trim().trim('"').ifBlank { "applied" })
    }

    /** Portable passphrase-encrypted draft save; Android Keystore keys never leave this device. */
    suspend fun saveEncryptedChatDraftCas(
        session: SupabaseSession, chatId: String, deviceId: String, baseRevision: Long,
        newRevision: Long, encryptedPayload: String, payloadHash: String
    ): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        if (baseRevision < 0 || newRevision <= baseRevision || deviceId.length !in 8..128 ||
            encryptedPayload.length !in 1..65536 || !payloadHash.matches(Regex("[a-fA-F0-9]{64}"))) {
            return@withContext GatewayResult(error = "Некорректный зашифрованный черновик.")
        }
        val response = request("POST", "rest/v1/rpc/upsert_chat_draft_cas", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_device_id", deviceId)
                .put("p_base_revision", baseRevision).put("p_new_revision", newRevision)
                .put("p_encrypted_payload", encryptedPayload).put("p_payload_hash", payloadHash))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Некорректный ответ сохранения черновика."))
    }

    suspend fun deleteEncryptedChatDraft(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_own_chat_draft", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    /** Server-side schedule for ordinary cloud chats. The UI must disclose that this text
     * is stored server-side and must never offer this path for an active MLS conversation. */
    suspend fun scheduleCloudMessage(
        session: SupabaseSession, chatId: String, body: String, scheduledAtEpochMs: Long,
        clientMessageId: String = java.util.UUID.randomUUID().toString()
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank() || clean.length > 20_000 ||
            !ScheduledMessagePolicy.validate(scheduledAtEpochMs, System.currentTimeMillis()) ||
            !clientMessageId.matches(Regex("[0-9a-fA-F-]{36}"))) {
            return@withContext GatewayResult(error = "Проверьте текст и время отправки (от 1 минуты до 365 дней).")
        }
        val e2e = isE2EChatActive(session, chatId)
        if (e2e.error != null) return@withContext GatewayResult(error = e2e.error, statusCode = e2e.statusCode)
        if (e2e.value == true) return@withContext GatewayResult(error = "Облачное расписание недоступно для E2E-чатов. Для защиты переписки текст не будет отправлен на сервер открытым.")
        val scheduledAt = java.time.Instant.ofEpochMilli(scheduledAtEpochMs).toString()
        val response = request("POST", "rest/v1/rpc/pulse_schedule_plaintext_message", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_body", clean)
                .put("p_scheduled_for", scheduledAt).put("p_client_message_id", clientMessageId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
            ?: return@withContext GatewayResult(error = "Сервер не вернул идентификатор запланированного сообщения."))
    }

    suspend fun listCloudScheduledMessages(session: SupabaseSession, chatId: String): GatewayResult<List<CloudScheduledMessageUi>> = withContext(Dispatchers.IO) {
        val response = request("GET", "rest/v1/scheduled_messages?select=id,message_body,scheduled_for,status,last_error,client_message_id&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&crypto_protocol=eq.SERVER_STORED&status=in.(pending,processing,failed)&order=scheduled_for.asc&limit=100", session = session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать облачную очередь.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("id"); val clientId = row.optString("client_message_id")
            val scheduled = runCatching { java.time.Instant.parse(row.optString("scheduled_for")).toEpochMilli() }.getOrDefault(0L)
            if (!id.matches(Regex("[0-9a-fA-F-]{36}")) || scheduled <= 0L) null else CloudScheduledMessageUi(
                id, row.optString("message_body").takeUnless { it.isBlank() || it == "null" } ?: "", scheduled, row.optString("status"),
                row.optString("last_error").takeIf { it.isNotBlank() && it != "null" }, clientId)
        })
    }

    suspend fun rescheduleCloudMessage(
        session: SupabaseSession, scheduledId: String, body: String, scheduledAtEpochMs: Long
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (!scheduledId.matches(Regex("[0-9a-fA-F-]{36}")) || clean.isBlank() || clean.length > 20_000 ||
            !ScheduledMessagePolicy.validate(scheduledAtEpochMs, System.currentTimeMillis())) {
            return@withContext GatewayResult(error = "Проверьте текст и время отправки.")
        }
        val response = request("POST", "rest/v1/rpc/pulse_reschedule_cloud_scheduled_message", session = session,
            body = JSONObject().put("p_schedule_id", scheduledId).put("p_body", clean)
                .put("p_scheduled_for", java.time.Instant.ofEpochMilli(scheduledAtEpochMs).toString()))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (response.second.trim().trim('"') == "true") GatewayResult(value = Unit)
        else GatewayResult(error = "Сообщение уже отправлено или не может быть изменено.")
    }

    suspend fun cancelCloudScheduledMessage(session: SupabaseSession, scheduledId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!scheduledId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
        val response = request("POST", "rest/v1/rpc/pulse_cancel_cloud_scheduled_message", session = session,
            body = JSONObject().put("p_schedule_id", scheduledId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else if (response.second.trim().trim('"') == "true") GatewayResult(value = Unit)
        else GatewayResult(error = "Сообщение уже отправлено или не может быть отменено.")
    }

    /** Records a bounded watch interval; recommendation signals are aggregated per user/day. */
    suspend fun loadSocialClipCreatorInsights(session: SupabaseSession, days: Int = 30): GatewayResult<List<SocialClipCreatorInsightUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_clip_creator_insights", session = session,
            body = JSONObject().put("p_days", days.coerceIn(1, 90)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать аналитику клипов.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
            SocialClipCreatorInsightUi(row.optString("clip_id"), row.optString("body"), row.optLong("views"),
                row.optLong("unique_viewers"), row.optLong("watch_time_ms"), row.optDouble("average_completion"),
                row.optLong("completions"), row.optLong("skips"))
        } })
    }

    suspend fun updateOwnSocialClip(session: SupabaseSession, postId: String, body: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || clean.length > 2000) return@withContext GatewayResult(error = "Некорректное описание клипа.")
        val response = request("POST", "rest/v1/rpc/update_own_social_clip", session = session,
            body = JSONObject().put("p_post_id", postId).put("p_body", clean))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = response.second.trim().trim('"') == "true")
    }

    suspend fun recordSocialClipWatch(
        session: SupabaseSession, postId: String, watchSessionId: String, watchedMs: Long, durationMs: Long,
        completed: Boolean, skipped: Boolean
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || !watchSessionId.matches(Regex("[0-9a-fA-F-]{36}")) || watchedMs !in 0L..90_000L || durationMs !in 1L..90_000L) {
            return@withContext GatewayResult(error = "Некорректные данные просмотра клипа.")
        }
        val response = request("POST", "rest/v1/rpc/record_social_clip_watch", session = session,
            body = JSONObject().put("p_post_id", postId).put("p_watch_session_id", watchSessionId).put("p_watched_ms", watchedMs)
                .put("p_duration_ms", durationMs).put("p_completed", completed).put("p_skipped", skipped))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else GatewayResult(value = response.second.trim().trim('"') == "true")
    }

    /**
     * Enqueues an already MLS-encrypted application message. This API deliberately has no
     * plaintext parameter: scheduling is unavailable until the caller has a valid MLS envelope.
     * The server revalidates the device and epoch again at delivery time.
     */
    suspend fun scheduleEncryptedMessage(
        session: SupabaseSession,
        chatId: String,
        senderDeviceId: String,
        clientMessageId: String,
        encryptedPayloadBase64Url: String,
        cryptoEpoch: Long,
        scheduledForEpochMs: Long
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!ScheduledMessagePolicy.validate(scheduledForEpochMs, now) || cryptoEpoch < 0L ||
            !senderDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !clientMessageId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            encryptedPayloadBase64Url.length !in 1..262144 ||
            !encryptedPayloadBase64Url.matches(Regex("[A-Za-z0-9_-]+={0,2}"))) {
            return@withContext GatewayResult(error = "Некорректные параметры зашифрованного отложенного сообщения.")
        }
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error)
        if (e2eState.value != true) return@withContext GatewayResult(error = "Отложенная отправка доступна только после активации и проверки MLS в чате.")

        val conversationResponse = request(
            "GET", "rest/v1/pulse_e2e_conversations?select=state,epoch&chat_id=eq.${enc(chatId)}&limit=1",
            session = session
        )
        if (conversationResponse.first !in 200..299) return@withContext GatewayResult(error = errorMessage(conversationResponse.second))
        val conversation = runCatching { JSONArray(conversationResponse.second).optJSONObject(0) }.getOrNull()
        if (conversation == null || conversation.optString("state") != "active" || conversation.optLong("epoch", -1L) != cryptoEpoch) {
            return@withContext GatewayResult(error = "Ключевой эпохе чата уже не соответствует подготовленное сообщение. Зашифруйте его заново.")
        }
        val deviceResponse = request(
            "GET", "rest/v1/pulse_devices?select=id&user_id=eq.${enc(session.userId)}&id=eq.${enc(senderDeviceId)}&status=eq.active&limit=1",
            session = session
        )
        if (deviceResponse.first !in 200..299 || runCatching { JSONArray(deviceResponse.second).length() == 0 }.getOrDefault(true)) {
            return@withContext GatewayResult(error = "Устройство отправителя не зарегистрировано или отозвано.")
        }
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("user_id", session.userId)
            .put("sender_device", senderDeviceId)
            .put("client_message_id", clientMessageId)
            .put("encrypted_payload", encryptedPayloadBase64Url)
            .put("crypto_protocol", "MLS")
            .put("crypto_epoch", cryptoEpoch)
            .put("scheduled_for", java.time.Instant.ofEpochMilli(scheduledForEpochMs).toString())
            .put("status", "pending")
        val response = request(
            "POST", "rest/v1/scheduled_messages?on_conflict=user_id,client_message_id&select=id,status,scheduled_for",
            session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        if (row != null) return@withContext GatewayResult(value = row.optString("id"))
        val existing = request(
            "GET", "rest/v1/scheduled_messages?select=id,chat_id,encrypted_payload,crypto_epoch,status&user_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(clientMessageId)}&limit=1",
            session = session
        )
        val found = if (existing.first in 200..299) runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull() else null
        if (found == null || found.optString("chat_id") != chatId || found.optString("encrypted_payload") != encryptedPayloadBase64Url || found.optLong("crypto_epoch", -1L) != cryptoEpoch) {
            GatewayResult(error = "Конфликт повторной постановки отложенного сообщения.")
        } else GatewayResult(value = found.optString("id"))
    }

    suspend fun cancelScheduledMessage(session: SupabaseSession, scheduledMessageId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!scheduledMessageId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор отложенного сообщения.")
        val response = request(
            "PATCH", "rest/v1/scheduled_messages?id=eq.${enc(scheduledMessageId)}&user_id=eq.${enc(session.userId)}&status=eq.pending",
            session = session,
            body = JSONObject().put("status", "cancelled").put("updated_at", java.time.Instant.now().toString()),
            prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val changed = runCatching { JSONArray(response.second).length() }.getOrDefault(0)
        if (changed == 0) GatewayResult(error = "Сообщение уже отправлено, отменено или недоступно.") else GatewayResult(value = Unit)
    }

    suspend fun loadChatRetentionSettings(
        session: SupabaseSession,
        chatId: String
    ): GatewayResult<ChatRetentionSettings> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/chat_retention_settings?select=ttl_seconds,start_from&chat_id=eq.${enc(chatId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        val ttl = row?.optLong("ttl_seconds", 0L) ?: 0L
        val mode = row?.optString("start_from", "after_read") ?: "after_read"
        if (ttl !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) || mode !in setOf("after_send", "after_read")) {
            return@withContext GatewayResult(error = "Сервер вернул неподдерживаемые настройки исчезающих сообщений.")
        }
        GatewayResult(value = ChatRetentionSettings(ttl, mode))
    }

    suspend fun updateChatRetentionSettings(
        session: SupabaseSession,
        chatId: String,
        ttlSeconds: Long,
        startFrom: String
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (ttlSeconds !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) || startFrom !in setOf("after_send", "after_read")) {
            return@withContext GatewayResult(error = "Недопустимый срок исчезновения сообщений.")
        }
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("changed_by", session.userId)
            .put("ttl_seconds", ttlSeconds)
            .put("start_from", startFrom)
            .put("updated_at", java.time.Instant.now().toString())
        val response = request(
            "POST", "rest/v1/chat_retention_settings?on_conflict=chat_id",
            session = session, body = body, prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun updateChatRetentionCategory(
        session: SupabaseSession, chatId: String, category: String, ttlSeconds: Long,
        startFrom: String, excludedSenderIds: List<String> = emptyList()
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (category !in setOf("text", "media", "voice", "file", "sticker") ||
            ttlSeconds !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) ||
            startFrom !in setOf("after_send", "after_read") || excludedSenderIds.size > 100 ||
            excludedSenderIds.any { !it.matches(Regex("[0-9a-fA-F-]{36}")) }) {
            return@withContext GatewayResult(error = "Некорректные настройки срока хранения категории.")
        }
        val body = JSONObject().put("p_chat_id", chatId).put("p_category", category)
            .put("p_ttl_seconds", ttlSeconds).put("p_start_from", startFrom)
            .put("p_excluded_sender_ids", JSONArray(excludedSenderIds))
        val response = request("POST", "rest/v1/rpc/update_chat_retention_category", session = session, body = body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun claimViewOnceMessage(session: SupabaseSession, messageId: String): GatewayResult<ViewOnceClaimUi> = withContext(Dispatchers.IO) {
        if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректное сообщение.")
        val guard = guardMessageMutationById(session, messageId)
        if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
        val response = request("POST", "rest/v1/rpc/claim_view_once_message", session = session,
            body = JSONObject().put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный сеанс просмотра.")
        val status = json.optString("status")
        val token = json.optString("lease_token").takeIf { it.matches(Regex("^[0-9a-fA-F-]{36}$")) }
        if (status == "claimed" && token == null) GatewayResult(error = "Сервер не выдал токен просмотра.")
        else if (status !in setOf("sender", "claimed")) GatewayResult(error = "Медиа уже просмотрено или недоступно.")
        else GatewayResult(value = ViewOnceClaimUi(status, token))
    }

    /**
     * Streams View-once bytes through the authenticated Edge Function. Unlike a signed Storage
     * URL, this does not create a reusable bearer URL that remains valid after the viewing lease.
     */
    suspend fun downloadViewOnceToTempFile(
        session: SupabaseSession,
        messageId: String,
        leaseToken: String?,
        storagePath: String,
        fileName: String,
        tempDirectory: File
    ): GatewayResult<File> = withContext(Dispatchers.IO) {
        if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$")) ||
            (!leaseToken.isNullOrBlank() && !leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) ||
            storagePath.isBlank() || storagePath.startsWith("/") ||
            storagePath.split('/').any { it.isBlank() || it == "." || it == ".." || '\\' in it }) {
            return@withContext GatewayResult(error = "Недопустимый одноразовый файл.")
        }
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(100).ifBlank { "view-once.bin" }
        if (!tempDirectory.exists() && !tempDirectory.mkdirs()) {
            return@withContext GatewayResult(error = "Не удалось подготовить временное хранилище.")
        }
        val file = File.createTempFile("pulse-view-once-", "-$safeName", tempDirectory)
        try {
            val body = JSONObject()
                .put("message_id", messageId)
                .put("lease_token", leaseToken ?: JSONObject.NULL)
                .put("storage_path", storagePath)
            val req = Request.Builder()
                .url(projectUrl.trimEnd('/') + "/functions/v1/view-once-media")
                .header("apikey", publishableKey)
                .header("Authorization", "Bearer ${session.accessToken}")
                .header("Cache-Control", "no-store")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { result ->
                if (!result.isSuccessful) {
                    val message = result.body?.string()?.take(400).orEmpty()
                    error("Не удалось открыть одноразовый файл (HTTP ${result.code}): ${message.ifBlank { result.message }}")
                }
                val responseBody = result.body ?: error("Сервер вернул пустой одноразовый файл.")
                val expectedLength = responseBody.contentLength()
                if (expectedLength > 30L * 1024L * 1024L) {
                    error("Одноразовый файл превышает 30 МБ.")
                }
                var total = 0L
                responseBody.byteStream().use { input -> file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total = Math.addExact(total, count.toLong())
                        if (total > 30L * 1024L * 1024L) error("Одноразовый файл превышает 30 МБ.")
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                } }
                if (total <= 0L || file.length() != total || (expectedLength >= 0L && total != expectedLength)) {
                    error("Одноразовый файл пуст или загружен не полностью.")
                }
            }
            GatewayResult(value = file)
        } catch (error: Exception) {
            file.delete()
            GatewayResult(error = error.message ?: "Ошибка загрузки одноразового медиа.")
        }
    }

    suspend fun listStickerCatalog(session: SupabaseSession, query: String = ""): GatewayResult<List<StickerPackUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_sticker_catalog", session=session,
            body=JSONObject().put("p_query",query.take(80)).put("p_limit",80))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось разобрать каталог стикеров.") }
        GatewayResult(value=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> StickerPackUi(
            row.optString("pack_id"),row.optString("title"),row.optString("description"),
            row.optString("creator_id").takeIf { it.isNotBlank() && it!="null" },row.optString("creator_name"),
            row.optBoolean("is_public"),row.optBoolean("is_installed"),row.optInt("stickers_count")
        ) } })
    }

    suspend fun loadStickersForPack(session: SupabaseSession, packId: String): GatewayResult<List<StickerUi>> = withContext(Dispatchers.IO) {
        val response=request("POST","rest/v1/rpc/list_stickers_for_pack",session=session,body=JSONObject().put("p_pack_id",packId))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить стикерпак.") }
        val pending=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("storage_path") } }
        val signed=createSocialMediaSignedUrls(session,"pulse-stickers",pending.map { it.second }.filter(String::isNotBlank).distinct())
        GatewayResult(value=pending.mapNotNull { (row,path) -> signed[path]?.let { url -> StickerUi(
            row.optString("sticker_id"),row.optString("pack_id"),url,row.optString("mime_type"),
            row.optInt("width",512),row.optInt("height",512),row.optString("emoji").takeIf { it.isNotBlank() && it!="null" },
            row.optBoolean("is_favorite"),row.optInt("sort_order"),row.optBoolean("is_public",true)
        ) } })
    }

    suspend fun loadMyStickerState(session: SupabaseSession,state:String):GatewayResult<List<StickerUi>> = withContext(Dispatchers.IO) {
        if(state !in setOf("favorites","recent")) return@withContext GatewayResult(error="Неизвестный список стикеров.")
        val response=request("POST","rest/v1/rpc/list_my_sticker_state",session=session,body=JSONObject().put("p_state",state))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить стикеры.") }
        val pending=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("storage_path") } }
        val signed=createSocialMediaSignedUrls(session,"pulse-stickers",pending.map { it.second }.filter(String::isNotBlank).distinct())
        GatewayResult(value=pending.mapNotNull { (row,path) -> signed[path]?.let { StickerUi(
            row.optString("sticker_id"),row.optString("pack_id"),it,row.optString("mime_type"),row.optInt("width",512),row.optInt("height",512),
            row.optString("emoji").takeIf { e -> e.isNotBlank() && e!="null" },row.optBoolean("is_favorite"),row.optInt("sort_order"),row.optBoolean("is_public",true)
        ) } })
    }

    suspend fun createStickerPack(session:SupabaseSession,title:String,description:String,isPublic:Boolean):GatewayResult<String> = withContext(Dispatchers.IO) {
        val response=request("POST","rest/v1/rpc/create_sticker_pack",session=session,body=JSONObject()
            .put("p_title",title.trim().take(80)).put("p_description",description.trim().take(300)).put("p_is_public",isPublic))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        GatewayResult(value=response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun addStickerToPack(session:SupabaseSession,packId:String,fileName:String,mimeType:String,bytes:ByteArray,width:Int,height:Int,emoji:String?):GatewayResult<String> = withContext(Dispatchers.IO) {
        val policyError=StickerAssetPolicy.validate(mimeType,bytes.size.toLong(),width,height,0)
        if(policyError!=null) return@withContext GatewayResult(error=policyError)
        val ext=when(mimeType){"image/webp"->"webp";"image/png"->"png";"image/jpeg"->"jpg";"image/gif"->"gif";"image/webm","video/webm"->"webm";else->"mp4"}
        val path="$packId/${java.util.UUID.randomUUID()}.$ext"
        val upload=Request.Builder().url(projectUrl.trimEnd("/")+"/storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)})
            .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
            .header("Content-Type",mimeType).header("x-upsert","false").post(bytes.toRequestBody(mimeType.toMediaType())).build()
        val result=try{mediaUploadClient.newCall(upload).execute().use{it.code to it.body?.string().orEmpty()}}catch(e:Exception){0 to (e.message?:"Ошибка загрузки стикера")}
        if(result.first !in 200..299) return@withContext GatewayResult(error=errorMessage(result.second))
        val register=request("POST","rest/v1/rpc/register_sticker",session=session,body=JSONObject()
            .put("p_pack_id",packId).put("p_storage_path",path).put("p_mime_type",mimeType)
            .put("p_width",width.coerceIn(1,2048)).put("p_height",height.coerceIn(1,2048))
            .put("p_emoji",emoji?:JSONObject.NULL).put("p_file_size_bytes",bytes.size))
        if(register.first !in 200..299){request("DELETE","storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)},session=session);return@withContext GatewayResult(error=errorMessage(register.second))}
        GatewayResult(value=register.second.trim().trim('"'))
    }

    suspend fun listMusicTracks(session: SupabaseSession, query: String = ""): GatewayResult<List<MusicTrackUi>> = withContext(Dispatchers.IO) {
        val q = query.trim().take(80)
        // PostgREST accepts one top-level `or` parameter. Combine visibility and
        // title/artist search in `and` so one filter cannot overwrite the other.
        val visibility = "or(is_public.eq.true,owner_id.eq.${enc(session.userId)})"
        val search = if (q.isBlank()) null else "or(title.ilike.*${enc(q)}*,artist.ilike.*${enc(q)}*,album.ilike.*${enc(q)}*)"
        val filter = if (search == null) "&$visibility" else "&and=($visibility,$search)"
        val response = request("GET", "rest/v1/music_tracks?select=id,owner_id,title,artist,album,mime_type,duration_ms,storage_path,is_public&is_deleted=eq.false$filter&order=created_at.desc&limit=200", session=session)
        if (response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось разобрать музыкальную библиотеку.") }
        val parsed = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull { row ->
            val id=row.optString("id"); val path=row.optString("storage_path")
            if(id.isBlank()||path.isBlank()) null else row to path
        }
        // Long-form tracks can exceed the normal 15-minute social-media URL TTL.
        val signed = createSocialMediaSignedUrls(session, "pulse-music", parsed.map { it.second }, expiresInSeconds = 6 * 60 * 60)
        val favoriteResponse=request("GET","rest/v1/music_favorites?select=track_id&user_id=eq.${enc(session.userId)}",session=session)
        val favorites=if(favoriteResponse.first in 200..299) runCatching { JSONArray(favoriteResponse.second) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("track_id") }.toSet() } ?: emptySet() else emptySet()
        GatewayResult(value=parsed.mapNotNull { (row,path) -> signed[path]?.let { url -> MusicTrackUi(row.optString("id"),row.optString("owner_id"),row.optString("title"),row.optString("artist"),row.optString("album").takeIf { it.isNotBlank()&&it!="null" },row.optString("mime_type"),row.optLong("duration_ms"),url,row.optString("id") in favorites,row.optBoolean("is_public")) } })
    }

    /** Downloads a signed pulse-music object into the app-private offline cache without buffering it in RAM. */
    suspend fun downloadMusicTrackToFile(
        session: SupabaseSession, trackId: String, signedUrl: String, target: File
    ): GatewayResult<File> = withContext(Dispatchers.IO) {
        if (!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный трек.")
        val base = runCatching { java.net.URI(projectUrl) }.getOrNull()
        val media = runCatching { java.net.URI(signedUrl) }.getOrNull()
        if (base == null || media == null || media.scheme != "https" || media.host != base.host ||
            !media.rawPath.orEmpty().contains("/storage/v1/object/sign/pulse-music/")) {
            return@withContext GatewayResult(error = "Ссылка на офлайн-файл не принадлежит хранилищу Pulse Music.")
        }
        val parent = target.parentFile ?: return@withContext GatewayResult(error = "Не удалось определить каталог офлайн-хранилища.")
        if (!parent.exists() && !parent.mkdirs()) return@withContext GatewayResult(error = "Не удалось создать каталог офлайн-хранилища.")
        val part = File(parent, target.name + ".part")
        val callRequest = Request.Builder().url(signedUrl).header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}").get().build()
        try {
            mediaUploadClient.newCall(callRequest).execute().use { response ->
                if (!response.isSuccessful) return@withContext GatewayResult(error = "Не удалось скачать трек (${response.code}).", statusCode = response.code)
                val body = response.body ?: return@withContext GatewayResult(error = "Storage вернул пустой файл.")
                val maxBytes = 100L * 1024L * 1024L
                if (body.contentLength() > maxBytes) return@withContext GatewayResult(error = "Офлайн-трек превышает лимит 100 МБ.")
                var total = 0L
                body.byteStream().use { input -> part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IllegalStateException("Офлайн-трек превышает лимит 100 МБ.")
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                } }
                if (total <= 0L) throw IllegalStateException("Storage вернул пустой файл.")
                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить старую офлайн-копию.")
                if (!part.renameTo(target)) throw IllegalStateException("Не удалось завершить сохранение офлайн-файла.")
            }
            GatewayResult(value = target)
        } catch (e: Exception) {
            part.delete()
            GatewayResult(error = e.message ?: "Ошибка загрузки офлайн-трека.")
        }
    }

    suspend fun uploadMusicTrack(session: SupabaseSession,title:String,artist:String,album:String?,mimeType:String,durationMs:Long,bytes:ByteArray):GatewayResult<String> = withContext(Dispatchers.IO) {
        val allowed=setOf("audio/mpeg","audio/mp4","audio/aac","audio/flac","audio/ogg","audio/opus","audio/wav","audio/x-wav","audio/webm")
        if(mimeType.lowercase(Locale.ROOT) !in allowed) return@withContext GatewayResult(error="Неподдерживаемый аудиоформат.")
        if(bytes.isEmpty()||bytes.size>100*1024*1024) return@withContext GatewayResult(error="Размер аудиофайла должен быть от 1 байта до 100 МБ.")
        val safeTitle=title.trim().take(120); val safeArtist=artist.trim().take(120)
        if(safeTitle.isBlank()||safeArtist.isBlank()) return@withContext GatewayResult(error="Укажите название и исполнителя.")
        val extension=when(mimeType.lowercase(Locale.ROOT)){"audio/mpeg"->"mp3";"audio/mp4"->"m4a";"audio/aac"->"aac";"audio/flac"->"flac";"audio/ogg","audio/opus"->"ogg";"audio/wav","audio/x-wav"->"wav";else->"webm"}
        val path="${session.userId}/${java.util.UUID.randomUUID()}.$extension"
        val upload=Request.Builder().url(projectUrl.trimEnd("/")+"/storage/v1/object/pulse-music/"+path.split('/').joinToString("/"){enc(it)})
            .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
            .header("Content-Type",mimeType).header("x-upsert","false").post(bytes.toRequestBody(mimeType.toMediaType())).build()
        val result=try{mediaUploadClient.newCall(upload).execute().use{it.code to it.body?.string().orEmpty()}}catch(e:Exception){0 to (e.message?:"Ошибка загрузки аудио")}
        if(result.first !in 200..299) return@withContext GatewayResult(error=errorMessage(result.second))
        val register=request("POST","rest/v1/music_tracks?select=id",session=session,body=JSONObject()
            .put("owner_id",session.userId).put("title",safeTitle).put("artist",safeArtist).put("album",album?.trim()?.take(120)?.takeIf{it.isNotBlank()}?:JSONObject.NULL)
            .put("mime_type",mimeType).put("duration_ms",durationMs.coerceAtLeast(0L)).put("storage_path",path).put("is_public",false).put("is_deleted",false),prefer="return=representation")
        val id=if(register.first in 200..299) runCatching{JSONArray(register.second).optJSONObject(0)?.optString("id")}.getOrNull() else null
        if(id.isNullOrBlank()){
            request("DELETE","storage/v1/object/pulse-music/"+path.split('/').joinToString("/"){enc(it)},session=session)
            return@withContext GatewayResult(error=errorMessage(register.second))
        }
        GatewayResult(value=id)
    }

    suspend fun setMusicFavorite(session:SupabaseSession,trackId:String,favorite:Boolean):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if(!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный трек.")
        val filter="user_id=eq.${enc(session.userId)}&track_id=eq.${enc(trackId)}"
        val response=if(favorite) request("POST","rest/v1/music_favorites?on_conflict=user_id,track_id",session=session,body=JSONObject().put("user_id",session.userId).put("track_id",trackId),prefer="resolution=merge-duplicates,return=minimal") else request("DELETE","rest/v1/music_favorites?$filter",session=session)
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
    }

    suspend fun createMusicPlaylist(session:SupabaseSession,title:String):GatewayResult<String> = withContext(Dispatchers.IO) {
        val safe=title.trim().take(80); if(safe.isBlank()) return@withContext GatewayResult(error="Укажите название плейлиста.")
        val response=request("POST","rest/v1/music_playlists?select=id",session=session,body=JSONObject().put("owner_id",session.userId).put("title",safe),prefer="return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        GatewayResult(value=runCatching{JSONArray(response.second).optJSONObject(0)?.optString("id")}.getOrNull())
    }

    suspend fun addMusicTrackToPlaylist(session:SupabaseSession,playlistId:String,trackId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))||!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист или трек.")
        val response=request("POST","rest/v1/music_playlist_tracks?on_conflict=playlist_id,track_id",session=session,body=JSONObject().put("playlist_id",playlistId).put("track_id",trackId),prefer="resolution=ignore-duplicates,return=minimal")
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
    }


    suspend fun listMusicPlaylists(session:SupabaseSession):GatewayResult<List<MusicPlaylistUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/music_playlists?select=id,title,is_public,music_playlist_tracks(count)&owner_id=eq.${enc(session.userId)}&order=updated_at.desc&limit=100",session=session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows=runCatching{JSONArray(response.second)}.getOrElse{return@withContext GatewayResult(error="Не удалось разобрать плейлисты.")}
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{row->
            val id=row.optString("id"); if(id.isBlank()) null else {
                val nested=row.optJSONArray("music_playlist_tracks")
                val count=nested?.optJSONObject(0)?.optInt("count") ?: 0
                MusicPlaylistUi(id,row.optString("title"),row.optBoolean("is_public"),count)
            }
        }})
    }

    suspend fun listMusicPlaylistTracks(session:SupabaseSession,playlistId:String):GatewayResult<List<MusicTrackUi>> = withContext(Dispatchers.IO) {
        if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист.")
        val response=request("GET","rest/v1/music_playlist_tracks?select=position,track:music_tracks(id,owner_id,title,artist,album,mime_type,duration_ms,storage_path,is_public)&playlist_id=eq.${enc(playlistId)}&order=position.asc&limit=500",session=session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val rows=runCatching{JSONArray(response.second)}.getOrElse{return@withContext GatewayResult(error="Не удалось загрузить содержимое плейлиста.")}
        val parsed=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.optJSONObject("track")}.mapNotNull{row->
            val id=row.optString("id"); val path=row.optString("storage_path"); if(id.isBlank()||path.isBlank()) null else row to path
        }
        val signed=createSocialMediaSignedUrls(session,"pulse-music",parsed.map{it.second},expiresInSeconds=6*60*60)
        val favoriteResponse=request("GET","rest/v1/music_favorites?select=track_id&user_id=eq.${enc(session.userId)}",session=session)
        val favorites=if(favoriteResponse.first in 200..299) runCatching{JSONArray(favoriteResponse.second)}.getOrNull()?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)?.optString("track_id")}.toSet()}?:emptySet() else emptySet()
        GatewayResult(value=parsed.mapNotNull{(row,path)->signed[path]?.let{url->MusicTrackUi(row.optString("id"),row.optString("owner_id"),row.optString("title"),row.optString("artist"),row.optString("album").takeIf{it.isNotBlank()&&it!="null"},row.optString("mime_type"),row.optLong("duration_ms"),url,row.optString("id") in favorites,row.optBoolean("is_public"))}})
    }

    suspend fun setMusicTrackPublic(session:SupabaseSession,trackId:String,isPublic:Boolean):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if(!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный трек.")
        val response=request("PATCH","rest/v1/music_tracks?id=eq.${enc(trackId)}&owner_id=eq.${enc(session.userId)}",session=session,body=JSONObject().put("is_public",isPublic).put("updated_at",java.time.Instant.now().toString()),prefer="return=minimal")
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
    }

    suspend fun removeMusicTrackFromPlaylist(session:SupabaseSession,playlistId:String,trackId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))||!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист или трек.")
        val response=request("DELETE","rest/v1/music_playlist_tracks?playlist_id=eq.${enc(playlistId)}&track_id=eq.${enc(trackId)}",session=session)
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
    }

    suspend fun searchGifs(session:SupabaseSession, query:String):GatewayResult<List<GifSearchItem>> = withContext(Dispatchers.IO) {
        val safe=query.trim().take(80)
        if(safe.length<2) return@withContext GatewayResult(value=emptyList())
        val response=request("POST","functions/v1/gif-search",session=session,body=JSONObject().put("query",safe).put("limit",24))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
        val array=runCatching{JSONArray(JSONObject(response.second).optJSONArray("items").toString())}.getOrElse{return@withContext GatewayResult(error="Не удалось разобрать GIF-поиск.")}
        GatewayResult(value=(0 until array.length()).mapNotNull{array.optJSONObject(it)?.let{row->
            val url=row.optString("url");val id=row.optString("id")
            if(id.isBlank()||url.isBlank()) null else GifSearchItem(id,row.optString("title"),url,row.optString("mime_type","image/gif"))
        }})
    }

    suspend fun sendGifFromUrl(session:SupabaseSession,chatId:String,url:String):GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val parsed=runCatching{url.toHttpUrl()}.getOrNull() ?: return@withContext GatewayResult(error="Некорректная ссылка GIF.")
        val host=parsed.host.lowercase(Locale.ROOT)
        if(!(host=="media.tenor.com"||host.endsWith(".tenor.com"))) return@withContext GatewayResult(error="GIF разрешено загружать только с домена Tenor.")
        val result=try{client.newCall(Request.Builder().url(parsed).get().build()).execute().use{r->
            val finalHost=r.request.url.host.lowercase(Locale.ROOT)
            if(!(finalHost=="media.tenor.com"||finalHost.endsWith(".tenor.com"))) return@use 403 to ByteArray(0)
            if(r.code !in 200..299) return@use r.code to ByteArray(0)
            val body=r.body ?: return@use r.code to ByteArray(0)
            if(body.contentLength()>20L*1024*1024) return@use 413 to ByteArray(0)
            r.code to body.bytes().takeIf{it.size<=20*1024*1024}.orEmptyBytes()
        }}catch(e:Exception){0 to ByteArray(0)}
        if(result.first !in 200..299 || result.second.isEmpty()) return@withContext GatewayResult(error="Не удалось загрузить GIF (HTTP ${result.first}).")
        val ext=if(parsed.encodedPath.lowercase(Locale.ROOT).endsWith(".mp4")) "mp4" else "gif"
        val mime=if(ext=="mp4") "video/mp4" else "image/gif"
        sendAttachment(session,chatId,"pulse-gif-${java.util.UUID.randomUUID()}.$ext",mime,result.second,if(ext=="mp4")"video" else "image")
    }

    private fun ByteArray?.orEmptyBytes():ByteArray = this ?: ByteArray(0)

    suspend fun renameStickerPack(session:SupabaseSession,packId:String,title:String,description:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response=request("POST","rest/v1/rpc/rename_sticker_pack",session=session,body=JSONObject().put("p_pack_id",packId).put("p_title",title.trim().take(80)).put("p_description",description.trim().take(300)))
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
    }

    suspend fun deleteSticker(session:SupabaseSession,stickerId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val media=request("POST","rest/v1/rpc/get_sticker_media",session=session,body=JSONObject().put("p_sticker_id",stickerId))
        if(media.first !in 200..299) return@withContext GatewayResult(error=errorMessage(media.second))
        val path=runCatching{JSONArray(media.second).optJSONObject(0)?.optString("storage_path")}.getOrNull().orEmpty()
        val deleted=request("POST","rest/v1/rpc/delete_sticker",session=session,body=JSONObject().put("p_sticker_id",stickerId))
        if(deleted.first !in 200..299) return@withContext GatewayResult(error=errorMessage(deleted.second))
        if(path.isNotBlank()) request("DELETE","storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)},session=session)
        GatewayResult(value=Unit)
    }

    suspend fun setStickerPackInstalled(session:SupabaseSession,packId:String,installed:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/set_sticker_pack_installed",session=session,body=JSONObject().put("p_pack_id",packId).put("p_installed",installed))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun setStickerFavorite(session:SupabaseSession,stickerId:String,favorite:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/set_sticker_favorite",session=session,body=JSONObject().put("p_sticker_id",stickerId).put("p_favorite",favorite))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun recordStickerUsed(session:SupabaseSession,stickerId:String):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/record_sticker_used",session=session,body=JSONObject().put("p_sticker_id",stickerId))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun loadStickerMedia(session:SupabaseSession,stickerId:String):GatewayResult<StickerMediaUi> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/get_sticker_media",session=session,body=JSONObject().put("p_sticker_id",stickerId))
        if(r.first !in 200..299) return@withContext GatewayResult(error=errorMessage(r.second))
        val row=runCatching { JSONArray(r.second).optJSONObject(0) }.getOrNull() ?: return@withContext GatewayResult(error="Стикер недоступен.")
        val path=row.optString("storage_path")
        val url=createSocialMediaSignedUrls(session,"pulse-stickers",listOf(path))[path]
            ?: return@withContext GatewayResult(error="Не удалось получить ссылку на стикер.")
        GatewayResult(value=StickerMediaUi(url,row.optString("mime_type"),row.optInt("width",512),row.optInt("height",512)))
    }

    /** Sends an installed/public pack asset or a built-in emoji as a typed sticker message. */
    suspend fun sendStickerMessage(
        session: SupabaseSession,
        chatId: String,
        sticker: String,
        clientMessageId: String = java.util.UUID.randomUUID().toString()
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        if (sticker.isBlank() || sticker.length > 128 || sticker.any { it.isISOControl() }) {
            return@withContext GatewayResult(error = "Некорректный стикер.")
        }
        val assetPrefix = "pulse-sticker:"
        val stickerAssetId = sticker.removePrefix(assetPrefix).takeIf { sticker.startsWith(assetPrefix) }
        if (sticker.startsWith(assetPrefix)) {
            val uuid = runCatching { java.util.UUID.fromString(stickerAssetId) }.getOrNull()
                ?: return@withContext GatewayResult(error = "Некорректный идентификатор стикера.")
            val permitted = request("POST", "rest/v1/rpc/get_sendable_sticker", session=session,
                body=JSONObject().put("p_sticker_id",uuid.toString()))
            if (permitted.first !in 200..299 || !permitted.second.trim().equals("true",true))
                return@withContext GatewayResult(error = "Этот стикер нельзя отправить: используйте публичный пак.")
        }
        val e2eState = guardPlaintextMessageMutation(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = "Отправка стикеров заблокирована: ${e2eState.error}", statusCode = e2eState.statusCode)
        val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
        if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
        val body = JSONObject().put("chat_id", chatId).put("sender_id", session.userId)
            .put("body", sticker).put("message_type", "sticker").put("client_message_id", safeClientId)
        val response = request(
            "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id",
            session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        var row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        if (row == null) {
            val existing = request(
                "GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1",
                session = session
            )
            if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
        }
        val resolved = row ?: return@withContext GatewayResult(error = "Стикер не подтверждён сервером.")
        stickerAssetId?.let { recordStickerUsed(session, it) }
        GatewayResult(value = resolved.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
    }

    /** Shares a one-time location point. E2E chats fail closed until the MLS client can encrypt coordinates. */
    suspend fun sendLocationMessage(
        session: SupabaseSession,
        chatId: String,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Double? = null,
        label: String? = null,
        clientMessageId: String = java.util.UUID.randomUUID().toString()
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        if (!latitude.isFinite() || latitude !in -90.0..90.0 || !longitude.isFinite() || longitude !in -180.0..180.0 ||
            (accuracyMeters != null && (!accuracyMeters.isFinite() || accuracyMeters !in 0.0..100_000.0))) {
            return@withContext GatewayResult(error = "Координаты или точность геолокации некорректны.")
        }
        val e2eState = guardPlaintextMessageMutation(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = "Отправка геолокации заблокирована: ${e2eState.error}", statusCode = e2eState.statusCode)
        val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
        if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
        val messageBody = JSONObject()
            .put("chat_id", chatId).put("sender_id", session.userId)
            .put("body", JSONObject.NULL).put("message_type", "location")
            .put("client_message_id", safeClientId)
        val inserted = request(
            "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,created_at",
            session = session, body = messageBody,
            prefer = "resolution=ignore-duplicates,return=representation"
        )
        if (inserted.first !in 200..299) return@withContext GatewayResult(error = errorMessage(inserted.second), statusCode = inserted.first)
        var row = runCatching { JSONArray(inserted.second).optJSONObject(0) }.getOrNull()
        if (row == null) {
            val existing = request(
                "GET", "rest/v1/messages?select=id,created_at&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1",
                session = session
            )
            if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
        }
        val messageId = row?.optString("id")?.takeIf { it.isNotBlank() }
            ?: return@withContext GatewayResult(error = "Сообщение геолокации не подтверждено сервером.")
        val locationBody = JSONObject()
            .put("message_id", messageId).put("chat_id", chatId).put("sender_id", session.userId)
            .put("latitude", latitude).put("longitude", longitude)
            .put("accuracy_m", accuracyMeters ?: JSONObject.NULL)
            .put("label", label?.trim()?.take(160)?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        val locationResult = request(
            "POST", "rest/v1/message_locations?on_conflict=message_id",
            session = session, body = locationBody,
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (locationResult.first !in 200..299) {
            request("DELETE", "rest/v1/messages?id=eq.${enc(messageId)}&sender_id=eq.${enc(session.userId)}", session = session)
            return@withContext GatewayResult(error = "Не удалось сохранить координаты: ${errorMessage(locationResult.second)}")
        }
        val createdAt = row?.optString("created_at").orEmpty().ifBlank { java.time.Instant.now().toString() }
        GatewayResult(value = MessageUi(
            id = messageSequence.getAndIncrement(), text = "Местоположение", time = formatCloudTime(createdAt),
            isMine = true, read = false, deliveryStatus = DeliveryStatus.SENT, messageType = "location",
            serverId = messageId, clientMessageId = safeClientId, createdAt = createdAt,
            locationLatitude = latitude, locationLongitude = longitude, locationAccuracyMeters = accuracyMeters,
            locationLabel = label
        ))
    }

    suspend fun shouldMaskChatNotification(session:SupabaseSession,chatId:String):Boolean = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/chat_user_settings?select=is_hidden,hide_notification_content&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&limit=1",session=session)
        if(response.first !in 200..299) return@withContext true // fail closed: do not leak private chat content.
        val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull() ?: return@withContext false
        row.optBoolean("is_hidden") || row.optBoolean("hide_notification_content")
    }

    suspend fun updateChatUserSettings(
        session: SupabaseSession,
        chatId: String,
        archived: Boolean,
        favorite: Boolean,
        folderName: String?,
        pinned: Boolean,
        hidden: Boolean = false,
        hideNotificationContent: Boolean = hidden
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val folder = folderName?.trim()?.take(32)?.takeIf { it.isNotBlank() }
        val body = JSONObject()
            .put("user_id", session.userId)
            .put("chat_id", chatId)
            .put("is_archived", archived)
            .put("is_favorite", favorite)
            .put("folder_name", folder ?: JSONObject.NULL)
            .put("is_pinned", pinned)
            .put("is_hidden", hidden)
            .put("hide_notification_content", hideNotificationContent)
            .put("updated_at", java.time.Instant.now().toString())
        val response = request(
            "POST", "rest/v1/chat_user_settings?on_conflict=user_id,chat_id",
            session = session,
            body = body,
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = Unit)
    }

    suspend fun loadChats(session: SupabaseSession): GatewayResult<List<ChatUi>> = withContext(Dispatchers.IO) {
        // Fetch chat metadata first. Message previews are loaded only after the E2E state is
        // known, through a server RPC that excludes active protected conversations in SQL.
        val path = "rest/v1/chats?select=id,type,title,created_at,is_backup_archive,sync_revision,chat_members(user_id,role)&order=created_at.desc"
        val chatsResponse = request("GET", path, session = session)
        if (chatsResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(chatsResponse.second), statusCode = chatsResponse.first)
        }
        val array = runCatching { JSONArray(chatsResponse.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать список чатов.")
        }
        val inboxChatIds = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }
        }.toSet()
        val activeE2eResult = activeE2EChatIds(session, inboxChatIds)
        val activeE2eChats = activeE2eResult.value
            ?: return@withContext GatewayResult(error = activeE2eResult.error ?: "Не удалось проверить режим E2E.", statusCode = activeE2eResult.statusCode)
        val unprotectedIds = inboxChatIds.filterNot { it in activeE2eChats }
        val previewsByChat = mutableMapOf<String, JSONObject>()
        for (batch in unprotectedIds.chunked(100)) {
            if (batch.isEmpty()) continue
            val previewResponse = request(
                "POST", "rest/v1/rpc/pulse_chat_inbox_previews", session = session,
                body = JSONObject().put("p_chat_ids", JSONArray().apply { batch.forEach { id -> put(id) } })
            )
            if (previewResponse.first in 200..299) {
                val previewRows = runCatching { JSONArray(previewResponse.second) }.getOrNull()
                    ?: return@withContext GatewayResult(error = "Не удалось разобрать предварительные сообщения чатов.")
                for (index in 0 until previewRows.length()) {
                    val preview = previewRows.optJSONObject(index) ?: continue
                    val chatId = preview.optString("chat_id").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    previewsByChat[chatId] = preview
                }
            } else {
                val detail = previewResponse.second.lowercase()
                // Older staged databases may not have this privacy RPC yet. Do not fall back
                // to a nested messages select, because that would fetch E2E plaintext previews.
                if (previewResponse.first != 404 || !("pulse_chat_inbox_previews" in detail || "schema cache" in detail)) {
                    return@withContext GatewayResult(error = "Не удалось безопасно загрузить предпросмотр чатов: ${errorMessage(previewResponse.second)}", statusCode = previewResponse.first)
                }
                break
            }
        }
        val profilesResponse = request("GET", "rest/v1/profiles?select=id,display_name,username", session = session)
        val profiles = if (profilesResponse.first in 200..299) runCatching { JSONArray(profilesResponse.second) }.getOrNull() else null
        val names = mutableMapOf<String, String>()
        if (profiles != null) {
            for (i in 0 until profiles.length()) {
                val profile = profiles.optJSONObject(i) ?: continue
                names[profile.optString("id")] = profile.optString("display_name").ifBlank { profile.optString("username") }
            }
        }
        val result = mutableListOf<ChatUi>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val members = row.optJSONArray("chat_members") ?: JSONArray()
            var otherUserId: String? = null
            for (j in 0 until members.length()) {
                val memberId = members.optJSONObject(j)?.optString("user_id") ?: continue
                if (memberId != session.userId) { otherUserId = memberId; break }
            }
            val kind = when (row.optString("type")) {
                "group" -> ChatKind.GROUP
                "channel" -> ChatKind.CHANNEL
                else -> ChatKind.PERSONAL
            }
            val title = row.optString("title").takeIf { it.isNotBlank() }
                ?: otherUserId?.let { names[it] }?.takeIf { it.isNotBlank() }
                ?: "Личный чат"
            val chatId = row.optString("id")
            val latest = previewsByChat[chatId]
            val protectedByE2e = chatId in activeE2eChats
            val latestBody = latest?.optString("body")?.takeIf { it.isNotBlank() && it != "null" }
            val latestText = if (protectedByE2e) "Сообщения защищены E2E — обновите Pulse" else latestBody ?: when (latest?.optString("message_type")) {
                "image" -> "Фотография"
                "video" -> "Видео"
                "audio" -> "Аудио"
                "voice" -> "Голосовое сообщение"
                "file" -> "Файл"
                "location" -> "Местоположение"
                "sticker" -> "Стикер"
                else -> "Нет сообщений"
            }
            val latestTime = latest?.optString("created_at")?.let(::formatCloudTime) ?: formatCloudTime(row.optString("created_at"))
            val latestMessage = if (protectedByE2e) null else latest?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
            result += ChatUi(
                id = chatId,
                title = title,
                initials = title.split(" ").take(2).mapNotNull { it.firstOrNull()?.toString() }.joinToString("").uppercase().ifBlank { "Ч" },
                subtitle = if (kind == ChatKind.PERSONAL) "Личный чат" else if (kind == ChatKind.GROUP) "Группа" else "Канал",
                lastMessage = latestText,
                time = latestTime,
                kind = kind,
                messages = latestMessage?.let(::listOf) ?: emptyList(),
                otherUserId = otherUserId,
                isBackupArchive = row.optBoolean("is_backup_archive", false),
                syncRevision = row.optLong("sync_revision", 0L),
                isE2EProtected = protectedByE2e
            )
        }
        // Per-user chat organization is stored separately from shared chat metadata.
        // If the migration is not installed yet, keep the inbox usable with default settings.
        val settingsResponse = request(
            "GET", "rest/v1/chat_user_settings?select=chat_id,is_archived,is_favorite,folder_name,is_pinned,is_hidden,hide_notification_content&user_id=eq.${enc(session.userId)}",
            session = session
        )
        if (settingsResponse.first in 200..299) {
            val settingsRows = runCatching { JSONArray(settingsResponse.second) }.getOrNull()
            if (settingsRows != null) {
                val settingsByChat = mutableMapOf<String, JSONObject>()
                for (index in 0 until settingsRows.length()) {
                    val settings = settingsRows.optJSONObject(index) ?: continue
                    settingsByChat[settings.optString("chat_id")] = settings
                }
                for (index in result.indices) {
                    val chat = result[index]
                    val settings = settingsByChat[chat.id] ?: continue
                    result[index] = chat.copy(
                        archived = settings.optBoolean("is_archived"),
                        favorite = settings.optBoolean("is_favorite"),
                        folderName = settings.optString("folder_name").takeIf { it.isNotBlank() && it != "null" },
                        pinned = settings.optBoolean("is_pinned"),
                        hidden = settings.optBoolean("is_hidden"),
                        hideNotificationContent = settings.optBoolean("hide_notification_content")
                    )
                }
            }
        }
        result.sortWith(compareByDescending<ChatUi> { it.pinned })

        val presenceIds = result.filter { it.kind == ChatKind.PERSONAL }.mapNotNull { it.otherUserId }.distinct()
        if (presenceIds.isNotEmpty()) {
            val inFilter = presenceIds.joinToString(",")
            val presenceResponse = request(
                "GET", "rest/v1/user_presence?select=user_id,is_online,last_seen_at,show_online_status,show_last_seen&user_id=in.($inFilter)",
                session = session
            )
            if (presenceResponse.first in 200..299) {
                val presenceRows = runCatching { JSONArray(presenceResponse.second) }.getOrNull()
                if (presenceRows != null) {
                    val presenceMap = mutableMapOf<String, JSONObject>()
                    for (index in 0 until presenceRows.length()) {
                        val presence = presenceRows.optJSONObject(index) ?: continue
                        presenceMap[presence.optString("user_id")] = presence
                    }
                    val now = System.currentTimeMillis()
                    for (index in result.indices) {
                        val chat = result[index]
                        if (chat.kind != ChatKind.PERSONAL) continue
                        val presence = chat.otherUserId?.let { presenceMap[it] } ?: continue
                        val heartbeat = parseCloudEpoch(presence.optString("last_seen_at"))
                        val privacyAllows = presence.optBoolean("show_online_status", true)
                        val online = privacyAllows && presence.optBoolean("is_online") && heartbeat > now - 90_000L
                        val lastSeenAllowed = presence.optBoolean("show_last_seen", true)
                        result[index] = chat.copy(
                            online = online,
                            subtitle = when {
                                online -> "в сети"
                                lastSeenAllowed && heartbeat > 0L -> "был(а) ${formatRelativePresence(heartbeat)}"
                                else -> "не в сети"
                            }
                        )
                    }
                }
            }
        }
        GatewayResult(value = result)
    }

    suspend fun loadMessages(
        session: SupabaseSession,
        chatId: String,
        pageSize: Int = 50
    ): GatewayResult<List<MessageUi>> =
        loadMessagePage(session, chatId, beforeCreatedAt = null, beforeMessageId = null, pageSize = pageSize.coerceIn(10, 100))

    /**
     * Searches message bodies across the full accessible history of one chat.
     * Results are bounded to keep the response and UI work predictable.
     */
    suspend fun searchChatMessages(
        session: SupabaseSession,
        chatId: String,
        query: String,
        limit: Int = 100
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val normalized = query.trim()
        if (normalized.length < 2) {
            return@withContext GatewayResult(error = "Введите минимум два символа для поиска.")
        }
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "Поиск по этому чату недоступен: сообщения защищены E2E и этот клиент пока не поддерживает их расшифровку.", statusCode = 409)
        val escaped = normalized.replace("%", "\\%").replace("_", "\\_")
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&body=ilike.*${enc(escaped)}*&order=created_at.desc&limit=${limit.coerceIn(1, 200)}",
            session = session
        )
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        val found = (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }.asReversed()
        GatewayResult(value = found)
    }


    /**
     * Loads one message by its server id. Used when a reply points to a message
     * outside the currently loaded history window.
     */
    suspend fun loadMessageById(
        session: SupabaseSession,
        chatId: String,
        messageId: String
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "Сообщение защищено E2E и недоступно этому клиенту для расшифровки.", statusCode = 409)
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&id=eq.${enc(messageId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось разобрать сообщение.")
        val row = rows.optJSONObject(0)
            ?: return@withContext GatewayResult(error = "Исходное сообщение недоступно в этом чате.")
        val message = row.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        val senderId = row.optString("sender_id")
        var authorName = if (senderId == session.userId) "Вы" else "Участник"
        if (senderId.isNotBlank() && senderId != session.userId) {
            val profileResponse = request(
                "GET",
                "rest/v1/profiles?select=id,display_name,username&id=eq.${enc(senderId)}&limit=1",
                session = session
            )
            if (profileResponse.first in 200..299) {
                val profiles = runCatching { JSONArray(profileResponse.second) }.getOrNull()
                val profile = profiles?.optJSONObject(0)
                authorName = profile?.optString("display_name").orEmpty()
                    .ifBlank { profile?.optString("username").orEmpty() }
                    .ifBlank { authorName }
            }
        }
        GatewayResult(value = message.copy(replyAuthorName = authorName))
    }

    suspend fun loadOlderMessages(
        session: SupabaseSession,
        chatId: String,
        beforeCreatedAt: String,
        pageSize: Int = 50
    ): GatewayResult<List<MessageUi>> =
        loadMessagePage(session, chatId, beforeCreatedAt, null, pageSize.coerceIn(10, 100))

    /** Stable keyset cursor; the UUID tie-breaker prevents skipping messages with equal timestamps. */
    suspend fun loadOlderMessages(
        session: SupabaseSession,
        chatId: String,
        cursor: MessageHistoryCursor,
        pageSize: Int = 50
    ): GatewayResult<List<MessageUi>> =
        loadMessagePage(session, chatId, cursor.createdAt, cursor.messageId, pageSize.coerceIn(10, 100))

    private suspend fun loadMessagePage(
        session: SupabaseSession,
        chatId: String,
        beforeCreatedAt: String?,
        beforeMessageId: String?,
        pageSize: Int
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "История этого чата защищена E2E. Установите совместимую версию Pulse с проверенным MLS-клиентом.", statusCode = 409)
        val cursorFilter = when {
            beforeCreatedAt.isNullOrBlank() -> ""
            !beforeMessageId.isNullOrBlank() -> "&or=(created_at.lt.${enc(beforeCreatedAt)},and(created_at.eq.${enc(beforeCreatedAt)},id.lt.${enc(beforeMessageId)}))"
            else -> "&created_at=lt.${enc(beforeCreatedAt)}"
        }
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}$cursorFilter&order=created_at.desc,id.desc&limit=$pageSize",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать историю сообщений.")
        }
        val newestFirst = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }
        val messages = newestFirst.asReversed()
        val previews = messages.associateBy { it.serverId }
        val missingReplyIds = messages.mapNotNull { it.replyToServerId }
            .filterNot { it in previews }
            .distinct()
        if (missingReplyIds.isNotEmpty()) {
            // Resolve quoted messages outside the current 50-message page.
            // Keep the lookup scoped to this chat; RLS remains authoritative.
            val idsFilter = missingReplyIds.joinToString(",") { enc(it) }
            val parentResponse = request(
                "GET",
                "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes)&chat_id=eq.${enc(chatId)}&id=in.($idsFilter)",
                session = session
            )
            if (parentResponse.first in 200..299) {
                val parentRows = runCatching { JSONArray(parentResponse.second) }.getOrNull()
                if (parentRows != null) {
                    for (index in 0 until parentRows.length()) {
                        val parent = parentRows.optJSONObject(index)
                            ?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
                            ?: continue
                        parent.serverId?.let { previews[it] = parent }
                    }
                }
            }
        }
        // Resolve display names for senders of both visible messages and quoted parents.
        val idsToResolve = (messages + previews.values).mapNotNull { it.serverId }.distinct()
        val messageSenderIds = linkedMapOf<String, String>()
        // Sender ids are collected from the rows directly to avoid relying on profile data in the UI.
        val profileResponse = if (idsToResolve.isNotEmpty()) {
            request(
                "GET",
                "rest/v1/messages?select=id,sender_id&id=in.(${idsToResolve.joinToString(",") { enc(it) }})&chat_id=eq.${enc(chatId)}",
                session = session
            )
        } else null
        if (profileResponse != null && profileResponse.first in 200..299) {
            val rows = runCatching { JSONArray(profileResponse.second) }.getOrNull()
            if (rows != null) for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                messageSenderIds[row.optString("id")] = row.optString("sender_id")
            }
        }
        val distinctSenders = messageSenderIds.values.filter { it.isNotBlank() }.distinct()
        val displayNames = mutableMapOf<String, String>()
        if (distinctSenders.isNotEmpty()) {
            val profilesResponse = request(
                "GET",
                "rest/v1/profiles?select=id,display_name,username&id=in.(${distinctSenders.joinToString(",") { enc(it) }})",
                session = session
            )
            if (profilesResponse.first in 200..299) {
                val rows = runCatching { JSONArray(profilesResponse.second) }.getOrNull()
                if (rows != null) for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    val name = row.optString("display_name").ifBlank { row.optString("username") }
                    if (name.isNotBlank()) displayNames[row.optString("id")] = name
                }
            }
        }
        val enrichedMessages = messages.map { message ->
            val senderId = message.serverId?.let { messageSenderIds[it] }
            message.copy(replyAuthorName = senderId?.let { displayNames[it] } ?: if (message.isMine) "Вы" else "Участник")
        }
        val enrichedParents = previews.mapValues { (_, message) ->
            val senderId = message.serverId?.let { messageSenderIds[it] }
            message.copy(replyAuthorName = senderId?.let { displayNames[it] } ?: if (message.isMine) "Вы" else "Участник")
        }
        val withReplyPreview = enrichedMessages.map { message ->
            val parent = message.replyToServerId?.let { enrichedParents[it] }
            val preview = parent?.text
                ?: message.replyToServerId?.let { "Исходное сообщение недоступно" }
            message.copy(
                replyPreview = preview,
                replyAuthorName = parent?.replyAuthorName ?: message.replyAuthorName
            )
        }
        GatewayResult(value = withReplyPreview)
    }

    suspend fun markChatRead(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val receipt = request("POST", "rest/v1/rpc/mark_chat_read", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (receipt.first !in 200..299) return@withContext GatewayResult(error = errorMessage(receipt.second))
        val readAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val member = request(
            "PATCH",
            "rest/v1/chat_members?chat_id=eq.${enc(chatId)}&user_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("last_read_at", readAt),
            prefer = "return=minimal"
        )
        if (member.first !in 200..299) GatewayResult(error = errorMessage(member.second)) else GatewayResult(value = Unit)
    }

    suspend fun markChatDelivered(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_chat_delivered", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun markAllChatsDelivered(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_all_chats_delivered", session = session)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun registerPushToken(session: SupabaseSession, token: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request(
            "POST", "rest/v1/push_tokens?on_conflict=token", session = session,
            body = JSONObject().put("token", token).put("user_id", session.userId).put("platform", "android"),
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun removePushToken(session: SupabaseSession, token: String) = withContext(Dispatchers.IO) {
        request("DELETE", "rest/v1/push_tokens?token=eq.${enc(token)}&user_id=eq.${enc(session.userId)}", session = session)
    }

    private suspend fun activeE2EChatIds(
        session: SupabaseSession,
        candidateChatIds: Set<String>
    ): GatewayResult<Set<String>> {
        // Query only IDs the current UI operation can expose. This avoids an arbitrary global
        // max_rows cap and keeps the security check bounded even for large accounts.
        val ids = candidateChatIds.filter { it.matches(Regex("[0-9a-fA-F-]{36}")) }.distinct()
        if (ids.isEmpty()) return GatewayResult(value = emptySet())
        val active = linkedSetOf<String>()
        for (batch in ids.chunked(100)) {
            val filter = batch.joinToString(",") { enc(it) }
            val response = request(
                "GET", "rest/v1/pulse_e2e_conversations?select=chat_id&chat_id=in.($filter)&state=eq.active&limit=${batch.size}",
                session = session
            )
            if (response.first in 200..299) {
                val rows = runCatching { JSONArray(response.second) }.getOrNull()
                    ?: return GatewayResult(error = "Не удалось проверить защищённые E2E-чаты.")
                for (index in 0 until rows.length()) {
                    rows.optJSONObject(index)?.optString("chat_id")
                        ?.takeIf { it.isNotBlank() && it != "null" }?.let(active::add)
                }
                continue
            }
            // A missing relation means the additive migration has not been applied; no active row
            // can exist in this database yet. Any other error must fail closed for plaintext reads.
            val detail = response.second.lowercase()
            if (response.first == 404 && ("pulse_e2e_conversations" in detail || "schema cache" in detail)) {
                return GatewayResult(value = emptySet())
            }
            return GatewayResult(error = "Не удалось безопасно проверить режим E2E чатов: ${errorMessage(response.second)}", statusCode = response.first)
        }
        return GatewayResult(value = active)
    }

    /** Refuse legacy plaintext message mutations unless the chat is known to be non-E2E. */
    private suspend fun guardPlaintextMessageMutation(
        session: SupabaseSession,
        chatId: String
    ): GatewayResult<Unit> {
        val state = isE2EChatActive(session, chatId)
        if (state.error != null) return GatewayResult(error = state.error, statusCode = state.statusCode)
        if (state.value == true) return GatewayResult(
            error = "Операция заблокирована: этот клиент пока не поддерживает MLS-операции для E2E-чата.",
            statusCode = 409
        )
        return GatewayResult(value = Unit)
    }

    /** Resolve the owning chat under RLS before allowing a message-ID-only mutation. */
    private suspend fun guardMessageMutationById(
        session: SupabaseSession,
        messageServerId: String
    ): GatewayResult<Unit> {
        val lookup = request(
            "GET", "rest/v1/messages?select=chat_id&id=eq.${enc(messageServerId)}&limit=1",
            session = session
        )
        if (lookup.first !in 200..299) {
            return GatewayResult(error = errorMessage(lookup.second), statusCode = lookup.first)
        }
        val row = runCatching { JSONArray(lookup.second).optJSONObject(0) }.getOrNull()
            ?: return GatewayResult(error = "Сообщение недоступно.")
        val chatId = row.optString("chat_id").takeIf { it.isNotBlank() && it != "null" }
            ?: return GatewayResult(error = "Не удалось определить чат сообщения.")
        return guardPlaintextMessageMutation(session, chatId)
    }

    private suspend fun isE2EChatActive(session: SupabaseSession, chatId: String): GatewayResult<Boolean> {
        val response = request(
            "GET", "rest/v1/pulse_e2e_conversations?select=state&chat_id=eq.${enc(chatId)}&limit=1",
            session = session
        )
        if (response.first in 200..299) {
            val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            return GatewayResult(value = row?.optString("state") == "active")
        }
        val detail = response.second.lowercase()
        if (response.first == 404 && ("pulse_e2e_conversations" in detail || "schema cache" in detail)) {
            return GatewayResult(value = false)
        }
        return GatewayResult(error = "Не удалось безопасно проверить режим E2E чата: ${errorMessage(response.second)}", statusCode = response.first)
    }

    suspend fun sendMessage(
        session: SupabaseSession,
        chatId: String,
        text: String,
        replyToServerId: String? = null,
        clientMessageId: String? = null,
        topicId: String? = null,
        threadRootId: String? = null
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "В этом чате включено E2E. Отправка обычного текста заблокирована до подключения криптографического клиента.", statusCode = 409)
        val stableClientId = clientMessageId ?: java.util.UUID.randomUUID().toString()
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", session.userId)
            .put("body", text)
            .put("message_type", "text")
            .put("client_message_id", stableClientId)
        if (!replyToServerId.isNullOrBlank()) body.put("reply_to", replyToServerId)
        if (!topicId.isNullOrBlank()) body.put("topic_id", topicId)
        if (!threadRootId.isNullOrBlank()) body.put("thread_root_id", threadRootId)
        val response = request(
            "POST",
            "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,reply_to,client_message_id,topic_id,thread_root_id",
            session = session,
            body = body,
            prefer = "resolution=ignore-duplicates,return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        var row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        if (row == null) {
            val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,client_message_id,topic_id,thread_root_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(stableClientId)}&limit=1", session = session)
            if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
        }
        row ?: return@withContext GatewayResult(error = "Сервер не вернул сообщение после идемпотентной отправки.")
        GatewayResult(value = row.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
    }

    suspend fun editMessage(session: SupabaseSession, messageServerId: String, text: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardMessageMutationById(session, messageServerId)
        if (guard.error != null) return@withContext guard
        val editedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "PATCH", "rest/v1/messages?id=eq.${enc(messageServerId)}&sender_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("body", text).put("edited_at", editedAt),
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun moderateDeleteGroupMessage(
        session: SupabaseSession, chatId: String, messageServerId: String
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardPlaintextMessageMutation(session, chatId)
        if (guard.error != null) return@withContext guard
        val response = request(
            "POST", "rest/v1/rpc/moderate_delete_group_message", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageServerId)
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = Unit)
    }

    suspend fun deleteMessage(session: SupabaseSession, messageServerId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardMessageMutationById(session, messageServerId)
        if (guard.error != null) return@withContext guard
        val deletedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "PATCH", "rest/v1/messages?id=eq.${enc(messageServerId)}&sender_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("deleted_at", deletedAt).put("body", "Сообщение удалено"),
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun toggleReaction(session: SupabaseSession, messageServerId: String, emoji: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardMessageMutationById(session, messageServerId)
        if (guard.error != null) return@withContext guard
        val filter = "message_id=eq.${enc(messageServerId)}&user_id=eq.${enc(session.userId)}&reaction=eq.${enc(emoji)}"
        val existing = request("GET", "rest/v1/message_reactions?$filter&select=message_id", session = session)
        if (existing.first !in 200..299) return@withContext GatewayResult(error = errorMessage(existing.second))
        val rows = runCatching { JSONArray(existing.second) }.getOrNull() ?: JSONArray()
        val response = if (rows.length() > 0) {
            request("DELETE", "rest/v1/message_reactions?$filter", session = session)
        } else {
            request(
                "POST", "rest/v1/message_reactions", session = session,
                body = JSONObject().put("message_id", messageServerId).put("user_id", session.userId).put("reaction", emoji),
                prefer = "return=minimal"
            )
        }
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    /** Sets a reaction to an explicit state; safe to retry after an ambiguous network timeout. */
    suspend fun setReactionState(session: SupabaseSession, messageServerId: String, emoji: String, reacted: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardMessageMutationById(session, messageServerId)
        if (guard.error != null) return@withContext guard
        if (emoji.length !in 1..16) return@withContext GatewayResult(error = "Некорректная реакция.")
        val filter = "message_id=eq.${enc(messageServerId)}&user_id=eq.${enc(session.userId)}&reaction=eq.${enc(emoji)}"
        val response = if (reacted) {
            request(
                "POST", "rest/v1/message_reactions?on_conflict=message_id,user_id,reaction",
                session = session,
                body = JSONObject().put("message_id", messageServerId).put("user_id", session.userId).put("reaction", emoji),
                prefer = "resolution=ignore-duplicates,return=minimal"
            )
        } else request("DELETE", "rest/v1/message_reactions?$filter", session = session)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun setPinned(session: SupabaseSession, chatId: String, messageServerId: String, pinned: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val guard = guardPlaintextMessageMutation(session, chatId)
        if (guard.error != null) return@withContext guard
        val chatResponse = request("GET", "rest/v1/chats?id=eq.${enc(chatId)}&select=type", session = session)
        if (chatResponse.first !in 200..299) return@withContext GatewayResult(error = errorMessage(chatResponse.second))
        val isGroup = runCatching { JSONArray(chatResponse.second).optJSONObject(0)?.optString("type") == "group" }.getOrDefault(false)
        if (isGroup) {
            val response = request(
                "POST", "rest/v1/rpc/set_group_message_pin", session = session,
                body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageServerId).put("p_pinned", pinned)
            )
            if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
            else GatewayResult(value = Unit)
        } else {
            val filter = "chat_id=eq.${enc(chatId)}&message_id=eq.${enc(messageServerId)}"
            val response = if (pinned) {
                request(
                    "POST", "rest/v1/pinned_messages?on_conflict=message_id", session = session,
                    body = JSONObject().put("chat_id", chatId).put("message_id", messageServerId).put("pinned_by", session.userId),
                    prefer = "resolution=ignore-duplicates,return=minimal"
                )
            } else request("DELETE", "rest/v1/pinned_messages?$filter", session = session)
            if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
        }
    }

    /** Uploads a file to the private Storage bucket, then creates the message and attachment row. */
    suspend fun sendAttachment(
        session: SupabaseSession,
        chatId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        messageType: String,
        viewOnce: Boolean = false,
        clientMessageId: String = java.util.UUID.randomUUID().toString(),
        topicId: String? = null,
        threadRootId: String? = null,
        resumableUploadUrl: String? = null,
        onUploadProgress: (suspend (String?, Long) -> Unit)? = null
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "Загрузка открытого файла заблокирована: в чате включено E2E, но клиентское шифрование медиа ещё не подключено.", statusCode = 409)
        if (bytes.isEmpty()) return@withContext GatewayResult(error = "Файл пустой.")
        if (bytes.size > 30 * 1024 * 1024) return@withContext GatewayResult(error = "Максимальный размер файла — 30 МБ.")
        if (messageType !in setOf("image", "video", "audio", "file", "voice")) {
            return@withContext GatewayResult(error = "Неподдерживаемый тип вложения.")
        }
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(90).ifBlank { "attachment" }
        val extension = safeName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
        if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
        val storagePath = "$chatId/$safeClientId$extension"
        val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
        val uploadUrl = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-media/$encodedPath"
        // A previous attempt may have uploaded the deterministic object and failed before
        // inserting its message row. Check membership-protected Storage first so retrying
        // does not require UPDATE permission or create a duplicate object.
        fun storageRequest(method: String) = Request.Builder()
            .url(uploadUrl)
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
            .let { builder -> if (method == "HEAD") builder.head() else builder.post(bytes.toRequestBody((mimeType.ifBlank { "application/octet-stream" }).toMediaType())) }
            .build()
        val existingObject = try {
            client.newCall(storageRequest("HEAD")).execute().use { it.code in 200..299 }
        } catch (_: Exception) { false }
        if (!existingObject) {
            if (bytes.size > TUS_THRESHOLD_BYTES || !resumableUploadUrl.isNullOrBlank()) {
                val tusResult = uploadStorageObjectResumable(
                    session = session,
                    storagePath = storagePath,
                    mimeType = mimeType,
                    bytes = bytes,
                    initialUploadUrl = resumableUploadUrl,
                    onProgress = onUploadProgress
                )
                if (tusResult.error != null) return@withContext GatewayResult(error = tusResult.error)
            } else {
                val uploadResult = try {
                    client.newCall(storageRequest("POST")).execute().use { it.code to (it.body?.string().orEmpty()) }
                } catch (error: Exception) {
                    0 to (error.message ?: "Ошибка загрузки файла")
                }
                if (uploadResult.first !in 200..299) {
                    val appearedAfterRace = try {
                        client.newCall(storageRequest("HEAD")).execute().use { it.code in 200..299 }
                    } catch (_: Exception) { false }
                    if (!appearedAfterRace) return@withContext GatewayResult(error = errorMessage(uploadResult.second), statusCode = uploadResult.first)
                }
            }
        }

        if (viewOnce && messageType !in setOf("image", "video", "audio", "voice")) {
            return@withContext GatewayResult(error = "Режим «Просмотр один раз» доступен только для фото, видео и аудио.")
        }
        val messageBody = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", session.userId)
            .put("body", JSONObject.NULL)
            .put("message_type", messageType)
            .put("view_once", viewOnce)
            .put("client_message_id", safeClientId)
        if (!topicId.isNullOrBlank()) messageBody.put("topic_id", topicId)
        if (!threadRootId.isNullOrBlank()) messageBody.put("thread_root_id", threadRootId)
        val messageResponse = request(
            "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id,topic_id,thread_root_id",
            session = session, body = messageBody,
            prefer = "resolution=ignore-duplicates,return=representation"
        )
        if (messageResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(messageResponse.second), statusCode = messageResponse.first)
        }
        var messageRow = runCatching { JSONArray(messageResponse.second).optJSONObject(0) }.getOrNull()
        if (messageRow == null) {
            val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id,topic_id,thread_root_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1", session = session)
            if (existing.first in 200..299) messageRow = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
        }
        val resolvedMessageRow = messageRow
            ?: return@withContext GatewayResult(error = "Файл загружен, но запись сообщения пока не подтверждена. Повторите отправку.")
        val messageUuid = resolvedMessageRow.optString("id")
        val attachmentBody = JSONObject()
            .put("message_id", messageUuid)
            .put("storage_path", storagePath)
            .put("file_name", safeName)
            .put("mime_type", mimeType)
            .put("size_bytes", bytes.size)
        val attachmentResponse = request(
            "POST", "rest/v1/message_attachments?on_conflict=message_id,storage_path",
            session = session, body = attachmentBody,
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (attachmentResponse.first !in 200..299) {
            return@withContext GatewayResult(error = "Файл загружен, но не удалось сохранить его связь с сообщением: ${errorMessage(attachmentResponse.second)}", statusCode = attachmentResponse.first)
        }
        val attachment = AttachmentUi(
            id = "", storagePath = storagePath, fileName = safeName,
            mimeType = mimeType, sizeBytes = bytes.size.toLong()
        )
        GatewayResult(value = resolvedMessageRow.toCloudMessage(session.userId, messageSequence.getAndIncrement()).copy(attachment = attachment))
    }

    /** Uploads several media objects and creates exactly one message row for their album. */
    suspend fun sendAlbum(
        session: SupabaseSession,
        chatId: String,
        zipBytes: ByteArray,
        clientMessageId: String,
        initialUploadStates: Map<String, PendingAlbumUploadState> = emptyMap(),
        onUploadProgress: (suspend (String, String?, Long) -> Unit)? = null
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "Загрузка альбома заблокирована: клиентское E2E-шифрование медиа ещё не подключено.", statusCode = 409)
        if (zipBytes.isEmpty() || zipBytes.size > 30 * 1024 * 1024) return@withContext GatewayResult(error = "Альбом должен занимать не более 30 МБ.")
        val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
        if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор альбома.")
        val entries = mutableListOf<Triple<String, String, ByteArray>>()
        var total = 0L
        try {
            java.util.zip.ZipInputStream(zipBytes.inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (entries.size >= 10) return@withContext GatewayResult(error = "В одном альбоме может быть не более 10 файлов.")
                    val safeName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(90).ifBlank { "media_${entries.size + 1}" }
                    val bytes = input.readBytes()
                    total += bytes.size
                    if (bytes.isEmpty() || total > 30L * 1024L * 1024L) return@withContext GatewayResult(error = "Размер альбома превышает 30 МБ или содержит пустой файл.")
                    val mime = when (safeName.substringAfterLast('.', "").lowercase()) {
                        "jpg", "jpeg" -> "image/jpeg"
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "mp4", "m4v" -> "video/mp4"
                        "mov" -> "video/quicktime"
                        else -> "application/octet-stream"
                    }
                    if (!mime.startsWith("image/") && !mime.startsWith("video/")) return@withContext GatewayResult(error = "Альбомы поддерживают только фото и видео.")
                    entries += Triple(safeName, mime, bytes)
                    input.closeEntry()
                }
            }
        } catch (error: Exception) {
            return@withContext GatewayResult(error = "Не удалось прочитать альбом: ${error.message}")
        }
        if (entries.size !in 2..10) return@withContext GatewayResult(error = "Для альбома выберите от 2 до 10 фото или видео.")

        val attachmentUi = mutableListOf<AttachmentUi>()
        entries.forEachIndexed { index, (name, mime, bytes) ->
            val path = "$chatId/$safeClientId/${index + 1}_$name"
            val encoded = path.split('/').joinToString("/") { enc(it) }
            val url = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-media/$encoded"
            val exists = runCatching { client.newCall(Request.Builder().url(url).header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}").head().build()).execute().use { it.code in 200..299 } }.getOrDefault(false)
            if (!exists) {
                val previous = initialUploadStates[path]
                if (bytes.size > TUS_THRESHOLD_BYTES || previous != null) {
                    val uploaded = uploadStorageObjectResumable(
                        session = session,
                        storagePath = path,
                        mimeType = mime,
                        bytes = bytes,
                        initialUploadUrl = previous?.uploadUrl,
                        onProgress = { uploadUrl, offset -> onUploadProgress?.invoke(path, uploadUrl, offset) }
                    )
                    if (uploaded.error != null) {
                        return@withContext GatewayResult(error = "Не удалось загрузить ${index + 1}-й файл альбома: ${uploaded.error}")
                    }
                } else {
                    val upload = runCatching {
                        client.newCall(Request.Builder().url(url).header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
                            .header("Content-Type", mime).header("x-upsert", "true").post(bytes.toRequestBody(mime.toMediaType())).build())
                            .execute().use { it.code to it.body?.string().orEmpty() }
                    }.getOrElse { 0 to (it.message ?: "Ошибка загрузки") }
                    if (upload.first !in 200..299) return@withContext GatewayResult(error = "Не удалось загрузить ${index + 1}-й файл альбома: ${errorMessage(upload.second)}")
                }
            }
            attachmentUi += AttachmentUi("", path, name, mime, bytes.size.toLong())
        }

        val body = JSONObject().put("chat_id", chatId).put("sender_id", session.userId).put("body", JSONObject.NULL)
            .put("message_type", "album").put("client_message_id", safeClientId)
        val inserted = request("POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id",
            session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation")
        if (inserted.first !in 200..299) return@withContext GatewayResult(error = errorMessage(inserted.second), statusCode = inserted.first)
        var row = runCatching { JSONArray(inserted.second).optJSONObject(0) }.getOrNull()
        if (row == null) {
            val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1", session = session)
            row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
        }
        val resolved = row ?: return@withContext GatewayResult(error = "Файлы загружены, но сообщение альбома не подтверждено.")
        val messageId = resolved.optString("id")
        // The gateway's REST helper intentionally accepts a single JSONObject. Insert each
        // attachment independently; the deterministic storage path makes retries idempotent.
        for (attachment in attachmentUi) {
            val rowBody = JSONObject().put("message_id", messageId)
                .put("storage_path", attachment.storagePath)
                .put("file_name", attachment.fileName)
                .put("mime_type", attachment.mimeType)
                .put("size_bytes", attachment.sizeBytes)
            val attached = request("POST", "rest/v1/message_attachments?on_conflict=message_id,storage_path", session = session,
                body = rowBody, prefer = "resolution=merge-duplicates,return=minimal")
            if (attached.first !in 200..299) return@withContext GatewayResult(error = "Альбом загружен, но не удалось сохранить его состав: ${errorMessage(attached.second)}", statusCode = attached.first)
        }
        val message = resolved.toCloudMessage(session.userId, messageSequence.getAndIncrement()).copy(
            text = "Альбом · ${attachmentUi.size} файла", attachment = attachmentUi.firstOrNull(), attachments = attachmentUi
        )
        GatewayResult(value = message)
    }

    /**
     * Supabase Storage TUS uploader. It persists the resource URL and confirmed offset
     * through the outbox callback after creation and after each acknowledged chunk.
     * A later WorkManager run HEADs the same resource and continues at server offset.
     */
    private suspend fun uploadStorageObjectResumable(
        session: SupabaseSession,
        storagePath: String,
        mimeType: String,
        bytes: ByteArray,
        initialUploadUrl: String?,
        onProgress: (suspend (String?, Long) -> Unit)?
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val endpoint = projectUrl.trimEnd('/') + "/storage/v1/upload/resumable"
        val tusClient = client.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .writeTimeout(2, TimeUnit.MINUTES)
            .build()
        fun common(builder: Request.Builder): Request.Builder = builder
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Tus-Resumable", "1.0.0")
        var resourceUrl = initialUploadUrl
        try {
            if (resourceUrl.isNullOrBlank()) {
                fun b64(value: String) = android.util.Base64.encodeToString(value.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                val metadata = listOf(
                    "bucketName ${b64("pulse-media")}",
                    "objectName ${b64(storagePath)}",
                    "contentType ${b64(mimeType.ifBlank { "application/octet-stream" })}",
                    "cacheControl ${b64("3600") }"
                ).joinToString(",")
                val create = common(Request.Builder().url(endpoint))
                    .header("Upload-Length", bytes.size.toString())
                    .header("Upload-Metadata", metadata)
                    .header("x-upsert", "true")
                    .post(ByteArray(0).toRequestBody(null))
                    .build()
                tusClient.newCall(create).execute().use { response ->
                    if (response.code != 201) {
                        return@withContext GatewayResult(error = "Storage TUS не создал загрузку (${response.code}): ${response.body?.string().orEmpty().take(240)}")
                    }
                    val location = response.header("Location")
                        ?: return@withContext GatewayResult(error = "Storage TUS не вернул Location.")
                    resourceUrl = endpoint.toHttpUrl().resolve(location)?.toString()
                        ?: return@withContext GatewayResult(error = "Storage TUS вернул некорректный Location.")
                }
                onProgress?.invoke(resourceUrl, 0L)
            }
            val url = resourceUrl ?: return@withContext GatewayResult(error = "Не удалось восстановить URL загрузки.")
            var offset = 0L
            val head = common(Request.Builder().url(url)).head().build()
            tusClient.newCall(head).execute().use { response ->
                if (response.code !in 200..299) {
                    return@withContext GatewayResult(error = "Не удалось восстановить загрузку (HTTP ${response.code}). Создайте новое вложение.")
                }
                offset = response.header("Upload-Offset")?.toLongOrNull() ?: 0L
            }
            if (offset !in 0L..bytes.size.toLong()) return@withContext GatewayResult(error = "Storage вернул некорректное смещение загрузки.")
            val chunkSize = TUS_CHUNK_BYTES
            while (offset < bytes.size) {
                val end = minOf(bytes.size.toLong(), offset + chunkSize).toInt()
                val start = offset.toInt()
                val chunk = bytes.copyOfRange(start, end)
                val patch = common(Request.Builder().url(url))
                    .header("Upload-Offset", offset.toString())
                    .header("Content-Type", "application/offset+octet-stream")
                    .patch(chunk.toRequestBody("application/offset+octet-stream".toMediaType()))
                    .build()
                tusClient.newCall(patch).execute().use { response ->
                    if (response.code != 204) {
                        return@withContext GatewayResult(error = "Загрузка прервана на ${offset / 1024 / 1024} МБ (HTTP ${response.code}). Повторная попытка продолжит с подтверждённого фрагмента.")
                    }
                    offset = response.header("Upload-Offset")?.toLongOrNull() ?: end.toLong()
                }
                onProgress?.invoke(url, offset)
            }
            onProgress?.invoke(null, bytes.size.toLong())
            GatewayResult(value = Unit)
        } catch (error: Exception) {
            // The last acknowledged URL/offset was already committed by onProgress.
            // Leave it untouched so the next worker run can HEAD and resume safely.
            GatewayResult(error = "Ошибка возобновляемой загрузки: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Copies an attachment the current user can access into another chat, preserving the original file type. */
    suspend fun forwardAttachment(
        session: SupabaseSession,
        sourceStoragePath: String,
        targetChatId: String,
        fileName: String,
        mimeType: String,
        messageType: String
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val signed = createSignedAttachmentUrl(session, sourceStoragePath)
        val url = signed.value ?: return@withContext GatewayResult(error = signed.error ?: "Не удалось получить доступ к исходному файлу.")
        val download = try {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.bytes()
            }
        } catch (_: Exception) { null }
        if (download == null || download.isEmpty()) {
            return@withContext GatewayResult(error = "Не удалось скачать исходное вложение для пересылки.")
        }
        sendAttachment(session, targetChatId, fileName, mimeType, download, messageType)
    }

    /** Creates a short-lived URL for a private object. Default expiry is 30 minutes. */
    suspend fun createSignedAttachmentUrl(session: SupabaseSession, storagePath: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
        val response = request(
            "POST", "storage/v1/object/sign/pulse-media/$encodedPath",
            session = session, body = JSONObject().put("expiresIn", 1800)
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val signedPath = runCatching { JSONObject(response.second).optString("signedURL") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext GatewayResult(error = "Storage не вернул ссылку на файл.")
        val fullUrl = when {
            signedPath.startsWith("https://") -> signedPath
            signedPath.startsWith("/storage/v1/") -> projectUrl.trimEnd('/') + signedPath
            signedPath.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signedPath
            else -> projectUrl.trimEnd('/') + "/storage/v1/" + signedPath
        }
        GatewayResult(value = fullUrl)
    }

    suspend fun searchProfiles(session: SupabaseSession, query: String): GatewayResult<List<CloudProfile>> = withContext(Dispatchers.IO) {
        val clean = query.trim().replace(Regex("[^\\p{L}\\p{N}_ .-]"), " ").trim().take(40)
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())
        val filter = "(display_name.ilike.*$clean*,username.ilike.*$clean*)"
        val response = request(
            "GET",
            "rest/v1/profiles?select=id,display_name,username&or=${URLEncoder.encode(filter, "UTF-8")}&limit=25",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать список пользователей.")
        }
        val profiles = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            CloudProfile(
                id = row.optString("id"),
                displayName = row.optString("display_name").ifBlank { row.optString("username") },
                username = row.optString("username").takeIf { it.isNotBlank() }
            )
        }.filter { it.id != session.userId }
        GatewayResult(value = profiles)
    }

    /** Loads account-wide notification categories; Supabase RPC makes them consistent across devices. */
    suspend fun loadNotificationsMasterEnabled(session: SupabaseSession): GatewayResult<NotificationMasterSettingUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_my_notifications_enabled", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val setting = runCatching {
            val json = JSONObject(response.second)
            NotificationMasterSettingUi(
                enabled = json.optBoolean("enabled", true),
                updatedAtEpochMs = json.optLong("updated_at_epoch_ms", 0L).coerceAtLeast(0L)
            )
        }.getOrElse {
            val legacy = response.second.trim().equals("true", ignoreCase = true)
            NotificationMasterSettingUi(legacy, 0L)
        }
        GatewayResult(value = setting)
    }

    suspend fun setNotificationsMasterEnabled(session: SupabaseSession, enabled: Boolean): GatewayResult<NotificationMasterSettingUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_my_notifications_enabled", session = session, body = JSONObject().put("p_enabled", enabled))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val setting = runCatching {
            val json = JSONObject(response.second)
            NotificationMasterSettingUi(
                enabled = json.optBoolean("enabled", enabled),
                updatedAtEpochMs = json.optLong("updated_at_epoch_ms", System.currentTimeMillis()).coerceAtLeast(0L)
            )
        }.getOrElse { NotificationMasterSettingUi(enabled, System.currentTimeMillis()) }
        GatewayResult(value = setting)
    }

    suspend fun loadNotificationPreferences(session: SupabaseSession): GatewayResult<List<NotificationPreferenceUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_notification_preferences", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить настройки уведомлений.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            NotificationPreferenceUi(
                eventType = row.optString("event_type"),
                enabled = row.optBoolean("enabled", true),
                soundEnabled = row.optBoolean("sound_enabled", true),
                vibrationEnabled = row.optBoolean("vibration_enabled", true),
                importance = row.optInt("importance", 3).coerceIn(1, 3)
            )
        })
    }

    suspend fun setNotificationDeliveryPreference(
        session: SupabaseSession,
        eventType: String,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean,
        importance: Int
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (importance !in 1..3) return@withContext GatewayResult(error = "Недопустимый уровень важности уведомления.")
        val response = request("POST", "rest/v1/rpc/set_notification_delivery_preference", session = session, body = JSONObject()
            .put("p_event_type", eventType)
            .put("p_sound_enabled", soundEnabled)
            .put("p_vibration_enabled", vibrationEnabled)
            .put("p_importance", importance))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadNotificationQuietHours(session: SupabaseSession): GatewayResult<NotificationQuietHoursUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_my_notification_quiet_hours", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать расписание «Не беспокоить».") }
        val row = rows.optJSONObject(0) ?: return@withContext GatewayResult(value = NotificationQuietHoursUi())
        GatewayResult(value = NotificationQuietHoursUi(
            enabled = row.optBoolean("enabled", false),
            startTime = row.optString("start_time", "22:00").take(5),
            endTime = row.optString("end_time", "07:00").take(5),
            daysMask = row.optInt("days_mask", 127).coerceIn(1, 127),
            allowCalls = row.optBoolean("allow_calls", true),
            allowHighPriority = row.optBoolean("allow_high_priority", false),
            timeZone = row.optString("time_zone", "UTC").ifBlank { "UTC" }
        ))
    }

    suspend fun setNotificationQuietHours(
        session: SupabaseSession,
        schedule: NotificationQuietHoursUi
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!schedule.startTime.matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$")) ||
            !schedule.endTime.matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$"))) {
            return@withContext GatewayResult(error = "Укажите время в формате ЧЧ:ММ.")
        }
        if (schedule.startTime == schedule.endTime) return@withContext GatewayResult(error = "Время начала и окончания не должно совпадать.")
        if (schedule.daysMask !in 1..127) return@withContext GatewayResult(error = "Выберите хотя бы один день недели.")
        val response = request("POST", "rest/v1/rpc/set_my_notification_quiet_hours", session = session, body = JSONObject()
            .put("p_enabled", schedule.enabled)
            .put("p_start_time", schedule.startTime)
            .put("p_end_time", schedule.endTime)
            .put("p_days_mask", schedule.daysMask)
            .put("p_allow_calls", schedule.allowCalls)
            .put("p_allow_high_priority", schedule.allowHighPriority)
            .put("p_time_zone", schedule.timeZone))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setNotificationPreference(session: SupabaseSession, eventType: String, enabled: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_notification_preference", session = session, body = JSONObject()
            .put("p_event_type", eventType).put("p_enabled", enabled))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadNotifications(session: SupabaseSession): GatewayResult<List<AppNotificationUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_my_notifications", session = session, body = JSONObject().put("p_limit", 100))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать уведомления.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            AppNotificationUi(
                row.optString("notification_id"), row.optString("event_type"), row.optString("title"),
                row.optString("body"), row.optString("target_id").takeIf { it.isNotBlank() && it != "null" },
                row.optBoolean("is_read"), row.optString("created_at")
            )
        })
    }

    suspend fun markNotificationRead(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_notification_read", session = session, body = JSONObject().put("p_notification_id", notificationId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun markAllNotificationsRead(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_all_notifications_read", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteNotification(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_my_notification", session = session, body = JSONObject().put("p_notification_id", notificationId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadFriends(session: SupabaseSession): GatewayResult<List<FriendUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_friends", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить друзей.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" })
        })
    }

    suspend fun loadFriendRequests(session: SupabaseSession): GatewayResult<List<FriendRequestUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_friend_requests", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить заявки.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            FriendRequestUi(row.optString("request_id"), FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }), row.optString("direction") == "incoming")
        })
    }

    /** Stores OCR/transcription text in a private per-user index, never in the message body. */
    suspend fun saveAttachmentSearchText(
        session: SupabaseSession,
        storagePath: String,
        searchText: String,
        source: String
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val clean = searchText.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Текст для индексации не найден.")
        if (clean.length > 50_000) return@withContext GatewayResult(error = "Распознанный текст превышает лимит 50 000 символов.")
        if (source !in setOf("ocr", "transcription")) return@withContext GatewayResult(error = "Неизвестный тип индексации.")
        val response = request("POST", "rest/v1/rpc/save_attachment_search_text", session = session,
            body = JSONObject().put("p_storage_path", storagePath).put("p_search_text", clean).put("p_source", source))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Calls the authenticated Edge Function; OPENAI_API_KEY remains server-side. */
    suspend fun transcribeAttachment(session: SupabaseSession, storagePath: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/transcribe-attachment", session = session,
            body = JSONObject().put("storage_path", storagePath))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val transcript = runCatching { JSONObject(response.second).optString("text") }.getOrNull().orEmpty().trim()
        if (transcript.isBlank()) return@withContext GatewayResult(error = "Сервис транскрибации не вернул текст.")
        GatewayResult(value = transcript)
    }

    suspend fun loadMessagingPrivacy(session: SupabaseSession): GatewayResult<MessagingPrivacyUi> = withContext(Dispatchers.IO) {
        val response = request("GET", "rest/v1/profiles?select=who_can_message_first,allow_phone_discovery&id=eq.${enc(session.userId)}&limit=1", session = session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Настройки приватности не найдены. Примените миграции.")
        GatewayResult(value = MessagingPrivacyUi(row.optString("who_can_message_first", "everyone"), row.optBoolean("allow_phone_discovery", false)))
    }

    suspend fun updateMessagingPrivacy(session: SupabaseSession, privacy: MessagingPrivacyUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (privacy.whoCanMessageFirst !in setOf("everyone", "friends", "nobody")) return@withContext GatewayResult(error = "Выберите корректное правило первых сообщений.")
        val response = request("POST", "rest/v1/rpc/update_my_message_privacy", session = session,
            body = JSONObject().put("p_who_can_message_first", privacy.whoCanMessageFirst).put("p_allow_phone_discovery", privacy.allowPhoneDiscovery))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun findUsersByPhone(session: SupabaseSession, phoneNumbers: List<String>): GatewayResult<List<FriendUi>> = withContext(Dispatchers.IO) {
        val normalized = phoneNumbers.map { it.filter(Char::isDigit) }.filter { it.length in 8..15 }.distinct().take(100)
        if (normalized.isEmpty()) return@withContext GatewayResult(value = emptyList())
        val payload = JSONArray().apply { normalized.forEach { payload.put(it) } }
        val response = request("POST", "rest/v1/rpc/find_users_by_phone", session = session,
            body = JSONObject().put("p_phone_numbers", payload))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать совпадения телефонной книги.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
                row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" })
        })
    }

    suspend fun setUserBlock(session: SupabaseSession, userId: String, blocked: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_user_block", session = session,
            body = JSONObject().put("p_user_id", userId).put("p_blocked", blocked))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadBlockedUsers(session: SupabaseSession): GatewayResult<List<BlockedUserUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_blocked_users", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить список блокировок.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            BlockedUserUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
                row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
        })
    }

    suspend fun reportUser(
        session: SupabaseSession,
        userId: String,
        reason: String,
        details: String = "",
        messageId: String? = null
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val allowed = setOf("spam", "harassment", "impersonation", "scam", "inappropriate_content", "other")
        if (reason !in allowed) return@withContext GatewayResult(error = "Выберите причину жалобы.")
        val body = JSONObject().put("p_user_id", userId).put("p_reason", reason).put("p_details", details.take(1000))
            .put("p_message_id", messageId ?: JSONObject.NULL)
        val response = request("POST", "rest/v1/rpc/report_user", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun sendFriendRequestByUserId(session: SupabaseSession, userId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/send_friend_request_by_id", session = session, body = JSONObject().put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun sendFriendRequest(session: SupabaseSession, username: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/send_friend_request", session = session, body = JSONObject().put("p_username", username.trim().removePrefix("@")))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun respondFriendRequest(session: SupabaseSession, requestId: String, accept: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/respond_friend_request", session = session, body = JSONObject().put("p_request_id", requestId).put("p_accept", accept))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Creates a privacy-aware feed post, clip or quote/repost with private media objects. */
    suspend fun createSocialPostV2(
        session: SupabaseSession,
        body: String,
        audience: String,
        excludedUserIds: List<String>,
        postKind: String,
        media: List<SocialMediaUpload>,
        repostOfId: String? = null
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.length > SocialFeedPolicies.MAX_POST_CHARS || (clean.isBlank() && media.isEmpty() && repostOfId == null)) {
            return@withContext GatewayResult(error = "Добавьте текст, медиафайл или исходную публикацию для репоста.")
        }
        if (audience !in setOf("public", "friends", "only_me")) return@withContext GatewayResult(error = "Выберите доступную аудиторию публикации.")
        if (postKind !in setOf("post", "clip")) return@withContext GatewayResult(error = "Неизвестный тип публикации.")
        if (media.size > SocialFeedPolicies.MAX_MEDIA_ITEMS) return@withContext GatewayResult(error = "Можно прикрепить не более ${SocialFeedPolicies.MAX_MEDIA_ITEMS} файлов.")
        if (media.sumOf { it.file.length() } > 100L * 1024L * 1024L) return@withContext GatewayResult(error = "Общий размер вложений превышает 100 МБ.")
        val videos = media.filter { it.mimeType.startsWith("video/") }
        if (videos.size > 1 || (videos.isNotEmpty() && media.size != 1)) return@withContext GatewayResult(error = "Видео публикуется отдельно от фотографий.")
        if (postKind == "clip" && (videos.size != 1 || !SocialFeedPolicies.isValidClip(videos.firstOrNull()?.mimeType.orEmpty(), videos.firstOrNull()?.durationMs ?: 0L, media.size))) {
            return@withContext GatewayResult(error = "Клип должен содержать одно MP4-видео длительностью от 1 до 90 секунд.")
        }
        val postId = java.util.UUID.randomUUID().toString()
        val uploadedPaths = mutableListOf<String>()
        val mediaJson = JSONArray()
        try {
            media.forEachIndexed { index, item ->
                val allowed = item.mimeType in setOf("image/jpeg", "image/png", "image/webp", "video/mp4")
                if (!allowed) error("Формат ${item.mimeType} не поддерживается.")
                if (!item.file.isFile || item.file.length() <= 0L) error("Файл ${item.fileName} пустой или недоступен.")
                val sizeLimit = if (item.mimeType.startsWith("video/")) SocialFeedPolicies.MAX_VIDEO_BYTES else SocialFeedPolicies.MAX_IMAGE_BYTES
                if (item.file.length() > sizeLimit) error("Файл ${item.fileName} превышает допустимый размер.")
                val extension = when (item.mimeType) {
                    "image/jpeg" -> "jpg"
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    "video/mp4" -> "mp4"
                    else -> error("Формат файла не поддерживается.")
                }
                val path = "${session.userId}/$postId/${index}-${java.util.UUID.randomUUID()}.$extension"
                val encodedPath = path.split('/').joinToString("/") { enc(it) }
                val uploadRequest = Request.Builder()
                    .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-social-media-v2/$encodedPath")
                    .header("apikey", publishableKey)
                    .header("Authorization", "Bearer ${session.accessToken}")
                    .header("Content-Type", item.mimeType)
                    .header("x-upsert", "false")
                    .post(item.file.asRequestBody(item.mimeType.toMediaType()))
                    .build()
                val upload = try { mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
                    catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки медиа") }
                if (upload.first !in 200..299) error(errorMessage(upload.second))
                uploadedPaths += path
                mediaJson.put(JSONObject()
                    .put("storage_path", path)
                    .put("mime_type", item.mimeType)
                    .put("position", index)
                    .put("duration_ms", item.durationMs)
                    .put("width", item.width ?: JSONObject.NULL)
                    .put("height", item.height ?: JSONObject.NULL))
            }
            val response = request("POST", "rest/v1/rpc/create_social_post_v2", session = session,
                body = JSONObject()
                    .put("p_post_id", postId)
                    .put("p_body", clean)
                    .put("p_audience", audience)
                    .put("p_excluded_user_ids", JSONArray(excludedUserIds))
                    .put("p_post_kind", postKind)
                    .put("p_repost_of", repostOfId ?: JSONObject.NULL)
                    .put("p_media", mediaJson))
            if (response.first !in 200..299) error(errorMessage(response.second))
            GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() } ?: postId)
        } catch (e: Exception) {
            uploadedPaths.forEach { path ->
                val encodedPath = path.split('/').joinToString("/") { enc(it) }
                val delete = Request.Builder().url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-social-media-v2/$encodedPath")
                    .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}").delete().build()
                runCatching { client.newCall(delete).execute().close() }
            }
            GatewayResult(error = e.message ?: "Не удалось создать публикацию.")
        }
    }

    /** Returns signed, short-lived media URLs only after the server has filtered the feed by audience. */
    suspend fun loadSocialFeedV2(
        session: SupabaseSession,
        sort: String = "latest",
        hashtag: String? = null,
        clipsOnly: Boolean = false
    ): GatewayResult<List<SocialPostUi>> = withContext(Dispatchers.IO) {
        val feedRpc = if (clipsOnly && sort == "recommended" && hashtag.isNullOrBlank())
            "list_social_recommended_clips_v3" else "list_social_feed_v2"
        val response = request("POST", "rest/v1/rpc/$feedRpc", session = session,
            body = if (feedRpc == "list_social_recommended_clips_v3") JSONObject().put("p_limit", 40)
            else JSONObject().put("p_sort", sort).put("p_hashtag", hashtag ?: JSONObject.NULL)
                .put("p_clips_only", clipsOnly).put("p_limit", 40).put("p_before", JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать социальную ленту.") }
        data class PendingSocialPost(val row: JSONObject, val media: List<JSONObject>)
        val pending = mutableListOf<PendingSocialPost>()
        val pathsByBucket = linkedMapOf<String, MutableList<String>>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val mediaArray = row.optJSONArray("media_items") ?: JSONArray()
            val mediaRows = (0 until mediaArray.length()).mapNotNull { mediaArray.optJSONObject(it) }
            pending += PendingSocialPost(row, mediaRows)
            mediaRows.forEach { item ->
                val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@forEach
                val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
                pathsByBucket.getOrPut(bucket) { mutableListOf() }.add(path)
            }
        }
        // Batch-sign each bucket: one Storage request instead of a request per attachment.
        val signedByBucket = pathsByBucket.mapValues { (bucket, paths) ->
            createSocialMediaSignedUrls(session, bucket, paths.distinct())
        }
        val authorIds = pending.map { it.row.optString("author_id") }.filter { it.matches(Regex("[0-9a-fA-F-]{36}")) && it != session.userId }.distinct()
        val following = if (authorIds.isEmpty()) emptySet() else {
            val filter = authorIds.joinToString(",", "(", ")")
            val followResponse = request("GET", "rest/v1/social_creator_follows?select=creator_id&follower_id=eq.${enc(session.userId)}&creator_id=in.$filter", session)
            if (followResponse.first in 200..299) runCatching { JSONArray(followResponse.second) }.getOrNull()?.let { rows ->
                (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("creator_id") }.toSet()
            }.orEmpty() else emptySet()
        }
        val posts = pending.map { pendingPost ->
            val row = pendingPost.row
            val media = pendingPost.media.mapNotNull { item ->
                val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                val mime = item.optString("mime_type", "application/octet-stream")
                val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
                val signedUrl = signedByBucket[bucket]?.get(path) ?: return@mapNotNull null
                SocialMediaUi(signedUrl, mime, item.optInt("position"), item.optLong("duration_ms"),
                    item.optInt("width").takeIf { it > 0 }, item.optInt("height").takeIf { it > 0 })
            }
            val hashtagArray = row.optJSONArray("hashtags") ?: JSONArray()
            SocialPostUi(
                id = row.optString("post_id"), authorId = row.optString("author_id"),
                authorName = row.optString("author_name", "Пользователь"),
                username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                body = row.optString("body"), createdAt = row.optString("created_at"),
                likes = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
                mediaItems = media, audience = row.optString("audience", "public"),
                postKind = row.optString("post_kind", "post"),
                repostOfId = row.optString("repost_of").takeIf { it.isNotBlank() && it != "null" },
                originalAuthorName = row.optString("original_author_name").takeIf { it.isNotBlank() && it != "null" },
                originalBody = row.optString("original_body").takeIf { it.isNotBlank() && it != "null" },
                comments = row.optInt("comments_count"), shares = row.optInt("shares_count"),
                views = row.optInt("views_count"),
                hashtags = (0 until hashtagArray.length()).mapNotNull { hashtagArray.optString(it).takeIf(String::isNotBlank) },
                isFollowing = row.optString("author_id") in following
            )
        }
        GatewayResult(value = posts)
    }

    /** Privacy-filtered creator page: the server applies the same audience gate as the main feed. */
    suspend fun loadSocialAuthorClips(
        session: SupabaseSession, authorId: String, before: String? = null, beforeId: String? = null, limit: Int = 100
    ): GatewayResult<List<SocialPostUi>> = withContext(Dispatchers.IO) {
        if (!authorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
        val response = request("POST", "rest/v1/rpc/list_social_author_clips_v2", session = session,
            body = JSONObject().put("p_author_id", authorId).put("p_limit", limit.coerceIn(1, 100)).put("p_before", before ?: JSONObject.NULL).put("p_before_id", beforeId ?: JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать страницу автора.") }
        val pending = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val media = row.optJSONArray("media_items") ?: JSONArray()
            row to (0 until media.length()).mapNotNull { media.optJSONObject(it) }
        }
        val pathsByBucket = linkedMapOf<String, MutableList<String>>()
        pending.forEach { (_, media) -> media.forEach { item ->
            val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@forEach
            val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
            pathsByBucket.getOrPut(bucket) { mutableListOf() }.add(path)
        } }
        val signed = pathsByBucket.mapValues { (bucket, paths) -> createSocialMediaSignedUrls(session, bucket, paths.distinct()) }
        GatewayResult(value = pending.map { (row, mediaRows) ->
            val media = mediaRows.mapNotNull { item ->
                val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
                val url = signed[bucket]?.get(path) ?: return@mapNotNull null
                SocialMediaUi(url, item.optString("mime_type", "application/octet-stream"), item.optInt("position"),
                    item.optLong("duration_ms"), item.optInt("width").takeIf { it > 0 }, item.optInt("height").takeIf { it > 0 })
            }
            val hashtags = row.optJSONArray("hashtags") ?: JSONArray()
            SocialPostUi(
                id = row.optString("post_id"), authorId = row.optString("author_id"),
                authorName = row.optString("author_name", "Пользователь"),
                username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                body = row.optString("body"), createdAt = row.optString("created_at"),
                likes = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
                mediaItems = media, audience = row.optString("audience", "public"), postKind = row.optString("post_kind", "clip"),
                repostOfId = row.optString("repost_of").takeIf { it.isNotBlank() && it != "null" },
                originalAuthorName = row.optString("original_author_name").takeIf { it.isNotBlank() && it != "null" },
                originalBody = row.optString("original_body").takeIf { it.isNotBlank() && it != "null" },
                comments = row.optInt("comments_count"), shares = row.optInt("shares_count"), views = row.optInt("views_count"),
                hashtags = (0 until hashtags.length()).mapNotNull { hashtags.optString(it).takeIf(String::isNotBlank) }
            )
        })
    }

    private fun createSocialMediaSignedUrls(
        session: SupabaseSession,
        bucket: String,
        paths: List<String>,
        expiresInSeconds: Int = 900
    ): Map<String, String> {
        if (paths.isEmpty()) return emptyMap()
        val signedUrls = linkedMapOf<String, String>()
        // Keep each Storage request small; the feed may contain up to 400 media objects.
        paths.distinct().chunked(100).forEach { batch ->
            val response = request("POST", "storage/v1/object/sign/$bucket", session = session,
                body = JSONObject().put("expiresIn", expiresInSeconds.coerceIn(60, 86_400)).put("paths", JSONArray(batch)))
            if (response.first !in 200..299) return@forEach
            val array = runCatching { JSONArray(response.second) }.getOrNull() ?: return@forEach
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                if (!row.isNull("error")) continue
                val path = row.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val signed = row.optString("signedURL").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val url = when {
                    signed.startsWith("https://") || signed.startsWith("http://") -> signed
                    signed.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signed
                    else -> projectUrl.trimEnd('/') + "/storage/v1/" + signed
                }
                signedUrls[path] = url
            }
        }
        return signedUrls
    }

    suspend fun loadSocialTrendingHashtags(session: SupabaseSession): GatewayResult<List<SocialHashtagUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_trending_hashtags", session = session,
            body = JSONObject().put("p_limit", 16))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить хэштеги.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            SocialHashtagUi(row.optString("tag"), row.optInt("posts_count"))
        })
    }

    suspend fun recordSocialPostImpression(session: SupabaseSession, postId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/record_social_post_impression", session = session,
            body = JSONObject().put("p_post_id", postId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun recordSocialPostShare(session: SupabaseSession, postId: String, target: String = "external"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/record_social_post_share", session = session,
            body = JSONObject().put("p_post_id", postId).put("p_target", target))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun setSocialFeedFeedback(session: SupabaseSession, postId: String, feedbackType: String, enabled: Boolean = true): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || feedbackType !in setOf("not_interested", "hide_author"))
            return@withContext GatewayResult(error = "Некорректная настройка ленты.")
        val response = request("POST", "rest/v1/rpc/set_social_feed_feedback", session,
            JSONObject().put("p_post_id", postId).put("p_feedback_type", feedbackType).put("p_enabled", enabled))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun reportSocialPost(session: SupabaseSession, postId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/report_social_post", session = session,
            body = JSONObject().put("p_post_id", postId).put("p_reason", reason).put("p_details", details.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun loadMySocialAnalytics(session: SupabaseSession, days: Int = 30): GatewayResult<SocialAnalyticsUi> = withContext(Dispatchers.IO) {
        val period = days.coerceIn(7, 365)
        val response = request("POST", "rest/v1/rpc/get_my_social_analytics_period", session = session, body = JSONObject().put("p_days", period))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать аналитику.") }
        val dailyJson = json.optJSONArray("daily") ?: JSONArray()
        val topJson = json.optJSONArray("top_posts") ?: JSONArray()
        val daily = (0 until dailyJson.length()).mapNotNull { i -> dailyJson.optJSONObject(i)?.let { SocialDailyAnalyticsUi(it.optString("day"),it.optInt("views"),it.optInt("reach")) } }
        val top = (0 until topJson.length()).mapNotNull { i -> topJson.optJSONObject(i)?.let { SocialTopPostAnalyticsUi(it.optString("id"),it.optString("body"),it.optInt("views"),it.optInt("likes")) } }
        val creatorRaw = request("POST", "rest/v1/rpc/get_creator_funnel_analytics", session = session, body = JSONObject().put("p_days", period))
        val creator = if (creatorRaw.first in 200..299) runCatching { JSONObject(creatorRaw.second) }.getOrNull() else null
        val sourceRows = creator?.optJSONArray("follower_sources") ?: JSONArray()
        val sourceValues = (0 until sourceRows.length()).mapNotNull { i -> sourceRows.optJSONObject(i)?.let { it.optString("source") to it.optInt("count") } }
        GatewayResult(value = SocialAnalyticsUi(json.optInt("posts_count"),json.optInt("views_count"),json.optInt("reach_count"),
            json.optInt("likes_count"),json.optInt("comments_count"),json.optInt("shares_count"),daily,top,
            creator?.optInt("followers_total") ?: 0, creator?.optInt("paid_subscribers") ?: 0,
            creator?.optLong("tip_revenue_minor") ?: 0L, creator?.optString("tip_currency", "EUR") ?: "EUR", sourceValues,
            creator?.optDouble("engagement_rate") ?: 0.0, creator?.optDouble("clip_avg_watch_ratio") ?: 0.0,
            creator?.optDouble("clip_completion_rate") ?: 0.0, creator?.optLong("clip_watch_time_ms") ?: 0L,
            ((creator?.optInt("follows_period") ?: 0) - (creator?.optInt("unfollows_period") ?: 0)), period))
    }

    suspend fun loadSocialModerationQueue(session: SupabaseSession): GatewayResult<List<SocialModerationReportUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_moderation_queue", session = session, body = JSONObject().put("p_limit", 50))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать очередь жалоб.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { row ->
            SocialModerationReportUi(row.optString("report_id"),row.optString("post_id"),row.optString("post_body"),
                row.optString("author_name"),row.optString("reason"),row.optString("details"),row.optString("reporter_name"),
                row.optString("created_at"),row.optString("status"))
        } })
    }

    suspend fun reviewSocialReport(session: SupabaseSession, reportId: String, action: String, note: String = ""): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/review_social_report", session = session,
            body = JSONObject().put("p_report_id", reportId).put("p_action", action).put("p_note", note.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun loadActiveStories(session: SupabaseSession): GatewayResult<List<StoryUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_active_stories", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать истории.") }
        val pending = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val path = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            row to path
        }
        val signed = createSocialMediaSignedUrls(session, "pulse-stories", pending.map { it.second }.distinct())
        GatewayResult(value = pending.mapNotNull { (row, path) ->
            val signedUrl = signed[path] ?: return@mapNotNull null
            StoryUi(
                id = row.optString("story_id"), authorId = row.optString("author_id"),
                authorName = row.optString("author_name", "Пользователь"),
                username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                mediaUrl = signedUrl, mediaType = row.optString("media_type"),
                createdAt = row.optString("created_at"), expiresAt = row.optString("expires_at"),
                viewedByMe = row.optBoolean("viewed_by_me"), viewsCount = row.optInt("views_count"),
                caption = row.optString("caption"), audience = row.optString("audience", "friends"),
                isMine = row.optBoolean("is_mine"), overlayData = row.optJSONObject("overlay_data") ?: JSONObject(),
                reactionsCount = row.optInt("reactions_count"),
                myReaction = row.optString("my_reaction").takeIf { it.isNotBlank() && it!="null" }
            )
        })
    }

    suspend fun createStoryMedia(
        session: SupabaseSession, fileName: String, mimeType: String, bytes: ByteArray,
        audience: String, selectedUserIds: Set<String>, excludedUserIds: Set<String>,
        caption: String, overlayData: JSONObject
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val policyError = StoryMediaPolicy.validate(mimeType, bytes.size.toLong(), audience,
            selectedUserIds.size, caption.length, overlayData.toString().toByteArray(Charsets.UTF_8).size)
        if (policyError != null) return@withContext GatewayResult(error = policyError)
        val cleanName = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "story" }
        val extension = when (mimeType) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
            "video/mp4" -> "mp4"; "video/webm" -> "webm"; "audio/mp4" -> "m4a"; "audio/aac" -> "aac"
            "audio/mpeg" -> "mp3"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; else -> "3gp"
        }
        val path = "${session.userId}/${java.util.UUID.randomUUID()}_${cleanName.substringBeforeLast('.', cleanName).take(30)}.$extension"
        val uploadRequest = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-stories/" + path.split('/').joinToString("/") { enc(it) })
            .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mimeType).header("x-upsert", "false")
            .post(bytes.toRequestBody(mimeType.toMediaType())).build()
        val upload = try { mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
            catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки истории") }
        if (upload.first !in 200..299) return@withContext GatewayResult(error = errorMessage(upload.second))
        val body = JSONObject().put("p_media_path", path).put("p_media_type", mimeType)
            .put("p_audience", audience).put("p_selected_user_ids", JSONArray(selectedUserIds.toList()))
            .put("p_excluded_user_ids", JSONArray(excludedUserIds.toList()))
            .put("p_caption", caption.take(1000)).put("p_overlay_data", overlayData)
        val response = request("POST", "rest/v1/rpc/create_story_v2", session = session, body = body)
        if (response.first !in 200..299) {
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            request("DELETE", "storage/v1/object/pulse-stories/$encodedPath", session = session)
            return@withContext GatewayResult(error = "Медиа загружено, но история не создана: ${errorMessage(response.second)}")
        }
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun createStoryWithImage(session: SupabaseSession, fileName: String, mimeType: String, bytes: ByteArray): GatewayResult<String> =
        createStoryMedia(session, fileName, mimeType, bytes, "friends", emptySet(), emptySet(), "", JSONObject())

    suspend fun markStoryViewed(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_story_viewed", session = session, body = JSONObject().put("p_story_id", storyId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun replyToStory(session: SupabaseSession, storyId: String, body: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/reply_to_story", session = session,
            body = JSONObject().put("p_story_id", storyId).put("p_body", body.take(1000)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun toggleStoryReaction(session: SupabaseSession, storyId: String, reaction: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/toggle_story_reaction", session = session,
            body = JSONObject().put("p_story_id", storyId).put("p_reaction", reaction))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun loadStoryReplies(session: SupabaseSession, storyId: String): GatewayResult<List<StoryReplyUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_story_replies", session = session, body = JSONObject().put("p_story_id", storyId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить ответы.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { StoryReplyUi(
            it.optString("reply_id"), it.optString("author_id"), it.optString("author_name"),
            it.optString("username").takeIf { u -> u.isNotBlank() && u != "null" }, it.optString("body"), it.optString("created_at")
        ) } })
    }

    suspend fun loadStoryViewers(session: SupabaseSession, storyId: String): GatewayResult<List<StoryViewerUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_story_viewers", session = session, body = JSONObject().put("p_story_id", storyId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить зрителей.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { StoryViewerUi(
            it.optString("viewer_id"), it.optString("display_name"), it.optString("username").takeIf { u -> u.isNotBlank() && u != "null" }, it.optString("viewed_at")
        ) } })
    }

    suspend fun loadStoryArchive(session: SupabaseSession): GatewayResult<List<StoryArchiveUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_my_story_archive", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить архив историй.") }
        val pending = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("media_path") } }
        val signed = createSocialMediaSignedUrls(session, "pulse-stories", pending.map { it.second }.filter(String::isNotBlank).distinct())
        GatewayResult(value = pending.mapNotNull { (row,path) -> signed[path]?.let { url -> StoryArchiveUi(
            row.optString("story_id"),url,row.optString("media_type"),row.optString("created_at"),row.optString("expires_at"),
            row.optString("caption"),row.optString("audience"),row.optInt("views_count")
        ) } })
    }

    suspend fun archiveStory(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/archive_my_story",session=session,body=JSONObject().put("p_story_id",storyId))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun republishArchivedStory(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/republish_archived_story",session=session,body=JSONObject().put("p_story_id",storyId))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun loadStoryCloseFriends(session: SupabaseSession): GatewayResult<Set<String>> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/list_story_close_friends",session=session,body=JSONObject())
        if(r.first !in 200..299) return@withContext GatewayResult(error=errorMessage(r.second))
        val rows=runCatching { JSONArray(r.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить близких друзей.") }
        GatewayResult(value=(0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("user_id") }.toSet())
    }

    suspend fun setStoryCloseFriend(session: SupabaseSession,userId:String,enabled:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r=request("POST","rest/v1/rpc/set_story_close_friend",session=session,body=JSONObject().put("p_user_id",userId).put("p_enabled",enabled))
        if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
    }

    suspend fun toggleSocialPostLike(session: SupabaseSession, postId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/toggle_social_post_like", session = session, body = JSONObject().put("p_post_id", postId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
    }

    suspend fun loadSocialComments(session: SupabaseSession, postId: String): GatewayResult<List<SocialCommentUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_comments", session = session, body = JSONObject().put("p_post_id", postId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать комментарии.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            SocialCommentUi(row.optString("comment_id"), row.optString("author_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("body"), row.optString("created_at"))
        })
    }

    suspend fun createSocialComment(session: SupabaseSession, postId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Введите комментарий.")
        if (clean.length > 1000) return@withContext GatewayResult(error = "Комментарий не должен превышать 1000 символов.")
        val response = request("POST", "rest/v1/rpc/create_social_comment", session = session, body = JSONObject().put("p_post_id", postId).put("p_body", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun loadChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_public_channels", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список каналов.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member"), row.optInt("members_count"), row.optBoolean("can_post"), subscriptionRequired = row.optBoolean("subscription_required"))
        })
    }

    suspend fun loadMyChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_my_channels", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать ваши каналы.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member", true), row.optInt("members_count"), row.optBoolean("can_post"), row.optBoolean("is_private"), row.optBoolean("subscription_required"))
        })
    }

    suspend fun createPrivateChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim(); val cleanDescription = description.trim()
        if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
        if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
        val response = request("POST", "rest/v1/rpc/create_private_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun createChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/create_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }


    suspend fun resolveChannelInvite(session: SupabaseSession, code: String): GatewayResult<ChannelInviteResolutionUi> = withContext(Dispatchers.IO) {
        val clean = code.trim().uppercase(Locale.ROOT)
        if (clean.length !in 8..20) return@withContext GatewayResult(error = "Введите корректный код приглашения.")
        val response = request("POST", "rest/v1/rpc/resolve_channel_invite", session, JSONObject().put("p_code", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Приглашение не вернуло данные канала.")
        GatewayResult(value = ChannelInviteResolutionUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optBoolean("subscription_required"), row.optBoolean("is_member")))
    }

    suspend fun joinChannelByInvite(session: SupabaseSession, code: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = code.trim().uppercase()
        if (clean.length !in 8..20) return@withContext GatewayResult(error = "Введите корректный код приглашения.")
        val response = request("POST", "rest/v1/rpc/join_channel_by_invite", session = session, body = JSONObject().put("p_code", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }



    suspend fun setChannelSubscriptionRequired(session: SupabaseSession, channelId: String, required: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!channelId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный канал.")
        val response = request("POST", "rest/v1/rpc/set_channel_subscription_required", session,
            JSONObject().put("p_channel_id", channelId).put("p_required", required))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun loadChannelSubscriptionTiers(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelSubscriptionTierUi>> = withContext(Dispatchers.IO) {
        if (!channelId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный канал.")
        val response = request("GET", "rest/v1/channel_subscription_tiers?select=id,channel_id,title,description,amount_minor,currency,billing_interval,is_active&channel_id=eq.${enc(channelId)}&is_active=eq.true&order=amount_minor.asc", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Не удалось прочитать тарифы канала.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { ChannelSubscriptionTierUi(
            it.optString("id"), it.optString("channel_id"), it.optString("title"), it.optString("description"),
            it.optLong("amount_minor"), it.optString("currency"), it.optString("billing_interval"), it.optBoolean("is_active")) } })
    }

    suspend fun createChannelSubscriptionTier(session: SupabaseSession, channelId: String, title: String, description: String, amountMinor: Long, currency: String, interval: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!channelId.matches(Regex("[0-9a-fA-F-]{36}")) || title.trim().length !in 1..80 || description.length > 500 ||
            amountMinor !in 100..100_000_000L || currency !in setOf("EUR", "USD", "GBP", "RUB") || interval !in setOf("month", "year"))
            return@withContext GatewayResult(error = "Проверьте название, сумму, валюту и период тарифа.")
        val response = request("POST", "rest/v1/channel_subscription_tiers", session,
            JSONObject().put("channel_id", channelId).put("title", title.trim()).put("description", description.take(500))
                .put("amount_minor", amountMinor).put("currency", currency).put("billing_interval", interval).put("is_active", true), "return=representation")
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val id = runCatching { JSONArray(response.second).optJSONObject(0)?.optString("id") }.getOrNull()
            ?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
            ?: return@withContext GatewayResult(error = "Не удалось получить ID тарифа.")
        GatewayResult(value = id)
    }

    suspend fun createChannelSubscriptionCheckout(session: SupabaseSession, tierId: String, currency: String, idempotencyKey: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!tierId.matches(Regex("[0-9a-fA-F-]{36}")) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}")) || currency !in setOf("EUR", "USD", "GBP", "RUB"))
            return@withContext GatewayResult(error = "Некорректный платный тариф канала.")
        val response = request("POST", "functions/v1/commerce-checkout", session,
            JSONObject().put("action", "channel_subscription").put("channel_tier_id", tierId).put("currency", currency).put("idempotency_key", idempotencyKey))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val link = runCatching { JSONObject(response.second).optString("checkout_url") }.getOrNull()
            ?.takeIf { it.startsWith("https://checkout.stripe.com/") }
            ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку оплаты.")
        GatewayResult(value = link)
    }

    suspend fun updateChannelDetails(session: SupabaseSession, channelId: String, title: String, description: String, isPrivate: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
        if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
        val response = request("POST", "rest/v1/rpc/update_channel_details", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_title", cleanTitle).put("p_description", cleanDescription)
            .put("p_visibility", if (isPrivate) "private" else "public"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun transferChannelOwnership(session: SupabaseSession, channelId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@")
        if (cleanUsername.length !in 2..32) return@withContext GatewayResult(error = "Укажите корректный username участника.")
        val response = request("POST", "rest/v1/rpc/transfer_channel_ownership", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_new_owner_username", cleanUsername))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun createChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim(); val cleanDescription = description.trim()
        if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
        if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
        val response = request("POST", "rest/v1/rpc/create_public_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun joinChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/join_public_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadChannelMessages(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMessageUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_messages", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать сообщения канала.") }
        val allMediaPaths: List<String> = buildList {
            for (rowIndex in 0 until array.length()) {
                val media = array.optJSONObject(rowIndex)?.optJSONArray("media_items") ?: continue
                for (mediaIndex in 0 until media.length()) {
                    val path = media.optJSONObject(mediaIndex)?.optString("path")?.takeIf { it.isNotBlank() && it != "null" }
                    if (path != null) add(path)
                }
            }
        }.distinct()
        val signedMediaUrls = if (allMediaPaths.isNotEmpty()) {
            val signed = createSignedChannelMediaUrls(session, allMediaPaths)
            signed.value ?: return@withContext GatewayResult(error = signed.error ?: "Не удалось открыть медиа канала.")
        } else emptyMap()
        GatewayResult(value = (0 until array.length()).mapNotNull messageLoop@ { i ->
            val row = array.optJSONObject(i) ?: return@messageLoop null
            val mediaJson = row.optJSONArray("media_items") ?: JSONArray()
            val media = (0 until mediaJson.length()).mapNotNull mediaLoop@ { mediaIndex ->
                val item = mediaJson.optJSONObject(mediaIndex) ?: return@mediaLoop null
                val path = item.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: return@mediaLoop null
                val signedUrl = signedMediaUrls[path] ?: return@mediaLoop null
                val mime = item.optString("mime_type", "application/octet-stream")
                ChannelMediaUi(signedUrl, mime)
            }
            val pollId = row.optString("poll_id").takeIf { it.isNotBlank() && it != "null" }
            val poll = pollId?.let { id ->
                val optionsJson = row.optJSONArray("poll_options") ?: JSONArray()
                val options = (0 until optionsJson.length()).mapNotNull optionLoop@ { optionIndex ->
                    val option = optionsJson.optJSONObject(optionIndex) ?: return@optionLoop null
                    ChannelPollOptionUi(option.optString("option_id"), option.optString("text"), option.optInt("votes"), option.optBoolean("voted_by_me"))
                }
                ChannelPollUi(id, row.optString("poll_question", row.optString("body")), row.optBoolean("poll_closed"), options,
                    row.optString("my_option_id").takeIf { it.isNotBlank() && it != "null" })
            }
            ChannelMessageUi(
                id = row.optString("message_id"), authorName = row.optString("author_name", "Автор"),
                body = row.optString("body"), createdAt = row.optString("created_at"), isPinned = row.optBoolean("is_pinned"),
                mediaItems = media, reactionsCount = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
                commentsCount = row.optInt("comments_count"), viewsCount = row.optInt("views_count"),
                forwardsCount = row.optInt("forwards_count"), poll = poll
            )
        })
    }

    /** Creates short-lived authenticated URLs for channel media in the private Storage bucket. */
    private suspend fun createSignedChannelMediaUrls(session: SupabaseSession, paths: List<String>): GatewayResult<Map<String, String>> = withContext(Dispatchers.IO) {
        if (paths.isEmpty()) return@withContext GatewayResult(value = emptyMap())
        val requestPaths = JSONArray().apply { paths.forEach { put(it) } }
        val response = request("POST", "storage/v1/object/sign/pulse-channel-media", session = session,
            body = JSONObject().put("expiresIn", 900).put("paths", requestPaths))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Storage вернул некорректный список ссылок.") }
        val result = mutableMapOf<String, String>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val path = row.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val signedPath = row.optString("signedURL").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val fullUrl = when {
                signedPath.startsWith("https://") -> signedPath
                signedPath.startsWith("/storage/v1/") -> projectUrl.trimEnd('/') + signedPath
                signedPath.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signedPath
                else -> projectUrl.trimEnd('/') + "/storage/v1/" + signedPath
            }
            result[path] = fullUrl
        }
        if (result.size != paths.distinct().size) return@withContext GatewayResult(error = "Не удалось получить доступ ко всем медиафайлам канала.")
        GatewayResult(value = result)
    }

    suspend fun sendChannelMessageWithMedia(session: SupabaseSession, channelId: String, body: String, files: List<ChannelUpload>): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (files.isEmpty() || files.size > 10) return@withContext GatewayResult(error = "Выберите от 1 до 10 медиафайлов.")
        if (body.length > 2000) return@withContext GatewayResult(error = "Подпись не должна превышать 2000 символов.")
        val mediaItems = JSONArray()
        val uploadedPaths = mutableListOf<String>()
        for (file in files) {
            val mime = file.mimeType.lowercase(Locale.ROOT).substringBefore(';')
            val isImage = mime in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif")
            val isVideo = mime in setOf("video/mp4", "video/webm", "video/quicktime")
            val maxBytes = if (isVideo) 60 * 1024 * 1024 else 15 * 1024 * 1024
            if (!isImage && !isVideo) return@withContext GatewayResult(error = "Формат ${file.fileName} не поддерживается.")
            if (file.bytes.isEmpty() || file.bytes.size > maxBytes) return@withContext GatewayResult(error = "Недопустимый размер файла ${file.fileName}.")
            val extension = when (mime) {
                "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
                "image/avif" -> "avif"; "video/mp4" -> "mp4"; "video/webm" -> "webm"; "video/quicktime" -> "mov"
                else -> "bin"
            }
            val path = "${session.userId}/$channelId/${java.util.UUID.randomUUID()}.$extension"
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            val uploadRequest = Request.Builder()
                .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-channel-media/$encodedPath")
                .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
                .header("Content-Type", mime).header("x-upsert", "false")
                .post(file.bytes.toRequestBody(mime.toMediaType())).build()
            val upload = try { client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
                catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки медиа") }
            if (upload.first !in 200..299) {
                deleteChannelMediaObjects(session, uploadedPaths)
                return@withContext GatewayResult(error = "Не удалось загрузить ${file.fileName}: ${errorMessage(upload.second)}")
            }
            uploadedPaths += path
            mediaItems.put(JSONObject().put("path", path).put("mime_type", mime).put("file_name", file.fileName.take(120)))
        }
        val response = request("POST", "rest/v1/rpc/send_channel_message_with_media", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_body", body.trim()).put("p_media_items", mediaItems))
        if (response.first !in 200..299) {
            deleteChannelMediaObjects(session, uploadedPaths)
            return@withContext GatewayResult(error = "Не удалось создать публикацию: ${errorMessage(response.second)}")
        }
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    /** Best-effort cleanup for files uploaded before a later file/RPC failed. */
    private fun deleteChannelMediaObjects(session: SupabaseSession, paths: List<String>) {
        paths.forEach { path ->
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            request("DELETE", "storage/v1/object/pulse-channel-media/$encodedPath", session = session)
        }
    }

    suspend fun toggleChannelPostReaction(session: SupabaseSession, channelId: String, messageId: String, reaction: String = "like"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/toggle_channel_post_reaction", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_reaction", reaction))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun loadChannelPostComments(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<List<ChannelCommentUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_post_comments", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать комментарии.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            ChannelCommentUi(row.optString("comment_id"), row.optString("author_name", "Пользователь"),
                row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("body"), row.optString("created_at"),
                row.optString("parent_comment_id").takeIf { it.isNotBlank() && it != "null" })
        })
    }

    suspend fun createChannelPostComment(session: SupabaseSession, channelId: String, messageId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank() || clean.length > 1000) return@withContext GatewayResult(error = "Комментарий должен содержать от 1 до 1000 символов.")
        val response = request("POST", "rest/v1/rpc/create_channel_post_comment", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_body", clean).put("p_parent_comment_id", JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun createChannelPoll(session: SupabaseSession, channelId: String, question: String, options: List<String>): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanOptions = options.map { it.trim() }.filter { it.isNotBlank() }
        if (question.trim().length !in 3..300 || cleanOptions.size !in 2..10) return@withContext GatewayResult(error = "Укажите вопрос и от 2 до 10 вариантов ответа.")
        val response = request("POST", "rest/v1/rpc/create_channel_poll", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_question", question.trim()).put("p_options", JSONArray(cleanOptions)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun voteChannelPoll(session: SupabaseSession, channelId: String, pollId: String, optionId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/vote_channel_poll", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_poll_id", pollId).put("p_option_id", optionId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun closeChannelPoll(session: SupabaseSession, channelId: String, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/close_channel_poll", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_poll_id", pollId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun recordChannelPostViews(session: SupabaseSession, channelId: String, messageIds: List<String>): GatewayResult<Int> = withContext(Dispatchers.IO) {
        if (messageIds.isEmpty()) return@withContext GatewayResult(value = 0)
        val response = request("POST", "rest/v1/rpc/record_channel_post_views", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_ids", JSONArray(messageIds)))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().toIntOrNull() ?: 0)
    }

    suspend fun recordChannelPostForward(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/record_channel_post_forward", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun scheduleChannelMessage(session: SupabaseSession, channelId: String, body: String, scheduledAt: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank() || clean.length > 2000) return@withContext GatewayResult(error = "Текст должен содержать от 1 до 2000 символов.")
        val response = request("POST", "rest/v1/rpc/schedule_channel_message", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_body", clean).put("p_scheduled_at", scheduledAt))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun loadScheduledChannelMessages(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelScheduledPostUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_scheduled_channel_messages", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать отложенные публикации.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            ChannelScheduledPostUi(row.optString("message_id"), row.optString("body"), row.optString("scheduled_at"), row.optString("author_name"))
        })
    }

    suspend fun cancelScheduledChannelMessage(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/cancel_scheduled_channel_message", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadChannelStatistics(session: SupabaseSession, channelId: String, days: Int = 30): GatewayResult<ChannelStatisticsUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_channel_analytics_detailed", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_days", days))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать статистику канала.") }
        val dailyJson = json.optJSONArray("daily") ?: JSONArray()
        val daily = (0 until dailyJson.length()).mapNotNull { index ->
            val row = dailyJson.optJSONObject(index) ?: return@mapNotNull null
            ChannelDailyStatUi(row.optString("day"), row.optInt("joins", row.optInt("followers")), row.optInt("views"), row.optInt("forwards"), row.optInt("joins"), row.optInt("leaves"))
        }
        val topJson = json.optJSONArray("top_posts") ?: JSONArray()
        val top = (0 until topJson.length()).mapNotNull { index ->
            val row = topJson.optJSONObject(index) ?: return@mapNotNull null
            ChannelTopPostStatUi(row.optString("message_id"), row.optString("body"), row.optInt("views"), row.optInt("forwards"))
        }
        val sourcesJson = json.optJSONArray("join_sources") ?: JSONArray()
        val sources = (0 until sourcesJson.length()).mapNotNull { i -> sourcesJson.optJSONObject(i)?.let { ChannelJoinSourceUi(it.optString("source"), it.optInt("count")) } }
        GatewayResult(value = ChannelStatisticsUi(json.optInt("followers_count"), json.optInt("posts_count"), json.optInt("views_total"), json.optInt("forwards_total"), daily, top,
            json.optInt("unique_reach"), json.optInt("active_members_7d"), json.optDouble("retention_7d"), sources))
    }

    fun publicChannelUrl(channelId: String): String = projectUrl.trimEnd('/') + "/functions/v1/public-channel?id=" + enc(channelId)

    suspend fun loadChannelAdminActions(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelAdminActionUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_admin_actions", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_limit", 50))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать журнал управления каналом.") }
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            ChannelAdminActionUi(row.optString("actor_name"), row.optString("target_name"), row.optString("action"),
                row.optString("details").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
        })
    }

    suspend fun setChannelMemberRole(session: SupabaseSession, channelId: String, userId: String, role: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (role !in setOf("admin", "editor", "member")) return@withContext GatewayResult(error = "Недопустимая роль участника.")
        val response = request("POST", "rest/v1/rpc/set_channel_member_role", session = session,
            body = JSONObject().put("p_channel_id", channelId).put("p_user_id", userId).put("p_role", role))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setChannelMessagePinned(session: SupabaseSession, channelId: String, messageId: String, pinned: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_channel_message_pinned", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_pinned", pinned))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteChannelMessage(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun revokeChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/revoke_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun sendChannelMessage(session: SupabaseSession, channelId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Введите текст публикации.")
        if (clean.length > 2000) return@withContext GatewayResult(error = "Сообщение не должно превышать 2000 символов.")
        val response = request("POST", "rest/v1/rpc/send_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_body", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }


    suspend fun loadChannelMembers(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMemberUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_members", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список участников.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelMemberUi(row.optString("member_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("role", "member"))
        })
    }

    suspend fun setChannelMemberAdmin(session: SupabaseSession, channelId: String, userId: String, makeAdmin: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_channel_member_role", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_user_id", userId).put("p_role", if (makeAdmin) "admin" else "member"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun removeChannelMember(session: SupabaseSession, channelId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/remove_channel_member", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun leaveChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/leave_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun createChat(session: SupabaseSession, type: String, title: String?, memberIds: List<String>): GatewayResult<String> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("p_type", type)
            .put("p_title", title ?: JSONObject.NULL)
            .put("p_member_ids", JSONArray(memberIds))
        val response = request("POST", "rest/v1/rpc/create_chat", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val id = response.second.trim().trim('"')
        GatewayResult(value = id.takeIf { it.isNotBlank() })
    }

    suspend fun loadPrivacySettings(session: SupabaseSession): GatewayResult<PresencePrivacy> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/user_presence?select=show_online_status,show_last_seen&user_id=eq.${enc(session.userId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        GatewayResult(value = PresencePrivacy(
            showOnlineStatus = row?.optBoolean("show_online_status", true) ?: true,
            showLastSeen = row?.optBoolean("show_last_seen", true) ?: true
        ))
    }

    suspend fun markOffline(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "PATCH", "rest/v1/user_presence?user_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("is_online", false).put("last_seen_at", now),
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun updatePresence(
        session: SupabaseSession,
        isOnline: Boolean,
        showOnlineStatus: Boolean = true,
        showLastSeen: Boolean = true
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "POST", "rest/v1/user_presence?on_conflict=user_id", session = session,
            body = JSONObject()
                .put("user_id", session.userId)
                .put("is_online", isOnline)
                .put("last_seen_at", now)
                .put("show_online_status", showOnlineStatus)
                .put("show_last_seen", showLastSeen),
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }


    data class GroupRoomCreated(val id: String, val livekitRoom: String)

    data class GroupRoomToken(val roomId: String, val token: String, val serverUrl: String, val roomName: String, val expiresIn: Long)

    data class GroupCallParticipantAdmin(
        val userId: String,
        val displayName: String,
        val role: String,
        val microphoneMuted: Boolean
    )

    data class GroupCallManagementData(
        val canManage: Boolean,
        val canPromote: Boolean,
        val participants: List<GroupCallParticipantAdmin>
    )

    suspend fun createGroupCallRoom(session: SupabaseSession, chatId: String): GatewayResult<GroupRoomCreated> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/start-group-call", session = session, body = JSONObject().put("chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val room = runCatching { JSONObject(response.second).getJSONObject("room") }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул комнату конференции.")
        GatewayResult(value = GroupRoomCreated(room.optString("id"), room.optString("livekit_room")))
    }

    suspend fun fetchGroupCallToken(session: SupabaseSession, roomId: String): GatewayResult<GroupRoomToken> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/livekit-token", session = session, body = JSONObject().put("room_id", roomId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный токен конференции.")
        val token = json.optString("token")
        val url = json.optString("server_url")
        val name = json.optString("room_name")
        if (token.isBlank() || url.isBlank() || name.isBlank()) return@withContext GatewayResult(error = "Не получены параметры LiveKit.")
        GatewayResult(value = GroupRoomToken(json.optString("room_id", roomId), token, url, name, json.optLong("expires_in", 600)))
    }

    suspend fun manageGroupCall(
        session: SupabaseSession,
        roomId: String,
        action: String = "list",
        targetUserId: String? = null
    ): GatewayResult<GroupCallManagementData> = withContext(Dispatchers.IO) {
        if (action !in setOf("list", "mute", "remove", "promote_moderator", "demote_moderator")) {
            return@withContext GatewayResult(error = "Недопустимое действие модерации конференции.")
        }
        val body = JSONObject().put("room_id", roomId).put("action", action)
        targetUserId?.let { body.put("target_user_id", it) }
        val response = request("POST", "functions/v1/manage-group-call", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список участников.")
        val rows = json.optJSONArray("participants") ?: JSONArray()
        val participants = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("user_id")
            if (id.isBlank()) return@mapNotNull null
            GroupCallParticipantAdmin(
                userId = id,
                displayName = row.optString("display_name", "Участник"),
                role = row.optString("role", "participant"),
                microphoneMuted = row.optBoolean("microphone_muted", true)
            )
        }
        GatewayResult(value = GroupCallManagementData(json.optBoolean("can_manage"), json.optBoolean("can_promote"), participants))
    }

    suspend fun heartbeatGroupCall(session: SupabaseSession, roomId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!roomId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректная конференция.")
        val response = request("POST", "rest/v1/rpc/pulse_group_call_heartbeat", session = session, body = JSONObject().put("p_room_id", roomId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit)
        else GatewayResult(error = "Участие в конференции завершено или недоступно.")
    }

    suspend fun leaveGroupCall(session: SupabaseSession, roomId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/manage-group-call", session = session,
            body = JSONObject().put("room_id", roomId).put("action", "leave"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    /** Sends aggregate WebRTC quality metrics only; no media payload, address, SDP or codec data. */
    suspend fun recordCallQualitySample(
        session: SupabaseSession,
        callId: String,
        sample: WebRtcQualitySnapshot
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (sample.transport !in setOf("p2p", "turn") || sample.connectionState !in setOf("new", "connecting", "connected", "disconnected", "failed", "closed")) {
            return@withContext GatewayResult(error = "Некорректные данные качества звонка.")
        }
        val body = JSONObject()
            .put("call_id", callId)
            .put("user_id", session.userId)
            .put("transport", sample.transport)
            .put("connection_state", sample.connectionState)
            .put("rtt_ms", sample.rttMs ?: JSONObject.NULL)
            .put("jitter_ms", sample.jitterMs ?: JSONObject.NULL)
            .put("packet_loss_pct", sample.packetLossPercent ?: JSONObject.NULL)
            .put("bitrate_kbps", sample.bitrateKbps ?: JSONObject.NULL)
            .put("video_fps", sample.videoFps ?: JSONObject.NULL)
            .put("network_type", "unknown")
        val response = request("POST", "rest/v1/call_quality_samples", session = session, body = body, prefer = "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    /** Persists aggregate LiveKit SFU quality metrics for an authenticated room participant. */
    suspend fun recordGroupCallQualitySample(
        session: SupabaseSession,
        roomId: String,
        rttMs: Int?,
        jitterMs: Int?,
        packetLossPercent: Double?,
        connectionState: String,
        bitrateKbps: Int? = null,
        videoFps: Double? = null
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!roomId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            connectionState !in setOf("new", "connecting", "connected", "disconnected", "failed", "closed") ||
            rttMs?.let { it !in 0..60_000 } == true ||
            jitterMs?.let { it !in 0..10_000 } == true ||
            packetLossPercent?.let { !it.isFinite() || it !in 0.0..100.0 } == true ||
            bitrateKbps?.let { it !in 0..100_000 } == true ||
            videoFps?.let { !it.isFinite() || it !in 0.0..240.0 } == true) {
            return@withContext GatewayResult(error = "Некорректные данные качества группового звонка.")
        }
        val body = JSONObject()
            .put("room_id", roomId)
            .put("user_id", session.userId)
            .put("transport", "livekit")
            .put("connection_state", connectionState)
            .put("rtt_ms", rttMs ?: JSONObject.NULL)
            .put("jitter_ms", jitterMs ?: JSONObject.NULL)
            .put("packet_loss_pct", packetLossPercent ?: JSONObject.NULL)
            .put("bitrate_kbps", bitrateKbps ?: JSONObject.NULL)
            .put("video_fps", videoFps ?: JSONObject.NULL)
        val response = request("POST", "rest/v1/group_call_quality_samples", session = session, body = body, prefer = "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun fetchTurnCredentials(session: SupabaseSession): GatewayResult<TurnCredentials> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/turn-credentials", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "TURN-сервис вернул некорректный ответ.")
        val urlsJson = json.optJSONArray("urls") ?: JSONArray()
        val urls = buildList {
            for (i in 0 until urlsJson.length()) {
                val url = urlsJson.optString(i).trim()
                if (url.startsWith("turn:") || url.startsWith("turns:")) add(url)
            }
        }.distinct()
        val username = json.optString("username")
        val credential = json.optString("credential")
        val ttl = json.optLong("ttl", 3600L).coerceIn(300L, 86400L)
        if (urls.isEmpty() || username.isBlank() || credential.isBlank()) {
            return@withContext GatewayResult(error = "TURN-сервис не выдал временные учётные данные.")
        }
        GatewayResult(value = TurnCredentials(urls, username, credential, ttl))
    }

    // WebRTC call signaling. SDP/ICE are exchanged through authenticated REST rows;
    // the app polls only while a call is ringing/active, so no permanent background polling is used.
    data class CallSessionData(
        val id: String,
        val callerId: String,
        val calleeId: String,
        val callType: String,
        val status: String,
        val offerSdp: String? = null,
        val answerSdp: String? = null
    )

    data class CallIceData(
        val id: Long,
        val senderId: String,
        val candidate: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int
    )

    suspend fun loadCallHistory(session: SupabaseSession): GatewayResult<List<CallHistoryItem>> = withContext(Dispatchers.IO) {
        val userId = enc(session.userId)
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,created_at" +
                "&or=(caller_id.eq.$userId,callee_id.eq.$userId)&order=created_at.desc&limit=50",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать историю вызовов.")
        val otherIds = buildSet {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                add(if (row.optString("caller_id") == session.userId) row.optString("callee_id") else row.optString("caller_id"))
            }
        }.filter { it.isNotBlank() }
        val profilesById = mutableMapOf<String, String>()
        if (otherIds.isNotEmpty()) {
            val filter = otherIds.joinToString(",") { enc(it) }
            val profilesResponse = request("GET", "rest/v1/profiles?select=id,display_name&id=in.($filter)", session = session)
            if (profilesResponse.first in 200..299) {
                runCatching { JSONArray(profilesResponse.second) }.getOrNull()?.let { profiles ->
                    for (i in 0 until profiles.length()) {
                        val profile = profiles.optJSONObject(i) ?: continue
                        profilesById[profile.optString("id")] = profile.optString("display_name").ifBlank { "Пользователь" }
                    }
                }
            }
        }
        val result = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val outgoing = row.optString("caller_id") == session.userId
                val peerId = if (outgoing) row.optString("callee_id") else row.optString("caller_id")
                add(CallHistoryItem(
                    id = row.optString("id"), peerUserId = peerId,
                    peerName = profilesById[peerId] ?: "Пользователь",
                    isOutgoing = outgoing,
                    isVideo = row.optString("call_type") == "video",
                    status = row.optString("status"),
                    time = formatCloudTime(row.optString("created_at"))
                ))
            }
        }
        GatewayResult(value = result)
    }

    suspend fun createCallSession(
        session: SupabaseSession,
        calleeId: String,
        callType: String
    ): GatewayResult<CallSessionData> = withContext(Dispatchers.IO) {
        if (calleeId.isBlank() || calleeId == session.userId) {
            return@withContext GatewayResult(error = "Нельзя вызвать этого пользователя.")
        }
        if (callType !in setOf("audio", "video")) {
            return@withContext GatewayResult(error = "Неизвестный тип вызова.")
        }
        val body = JSONObject()
            .put("caller_id", session.userId)
            .put("callee_id", calleeId)
            .put("call_type", callType)
            .put("status", "ringing")
        val response = request(
            "POST", "rest/v1/call_sessions", session = session, body = body,
            prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул созданный вызов.")
        GatewayResult(value = row.toCallSessionData())
    }

    suspend fun findIncomingCall(session: SupabaseSession, requestedCallId: String? = null): GatewayResult<CallSessionData?> = withContext(Dispatchers.IO) {
        val callFilter = requestedCallId?.takeIf { it.isNotBlank() }?.let { "&id=eq.${enc(it)}" }.orEmpty()
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,offer_sdp,answer_sdp" +
                "&callee_id=eq.${enc(session.userId)}&status=eq.ringing$callFilter&order=created_at.asc&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        GatewayResult(value = row?.toCallSessionData())
    }

    suspend fun getCallSession(session: SupabaseSession, callId: String): GatewayResult<CallSessionData> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,offer_sdp,answer_sdp" +
                "&id=eq.${enc(callId)}&limit=1", session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Вызов не найден или уже недоступен.")
        GatewayResult(value = row.toCallSessionData())
    }

    suspend fun heartbeatCallSession(session: SupabaseSession, callId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (!callId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный вызов.")
        val response = request("POST", "rest/v1/rpc/pulse_call_heartbeat", session = session, body = JSONObject().put("p_call_id", callId))
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else if (response.second.trim() == "true") GatewayResult(value = Unit)
        else GatewayResult(error = "Сеанс звонка завершён или потерял участника.")
    }

    suspend fun updateCallSession(
        session: SupabaseSession,
        callId: String,
        status: String? = null,
        offerSdp: String? = null,
        answerSdp: String? = null
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val body = JSONObject()
        if (status != null) body.put("status", status)
        if (offerSdp != null) body.put("offer_sdp", offerSdp)
        if (answerSdp != null) body.put("answer_sdp", answerSdp)
        if (body.length() == 0) return@withContext GatewayResult(error = "Нет изменений вызова.")
        val response = request(
            "PATCH", "rest/v1/call_sessions?id=eq.${enc(callId)}", session = session, body = body,
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun sendCallIceCandidate(
        session: SupabaseSession,
        callId: String,
        targetId: String,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("call_id", callId)
            .put("sender_id", session.userId)
            .put("target_id", targetId)
            .put("candidate", candidate)
            .put("sdp_mid", sdpMid ?: JSONObject.NULL)
            .put("sdp_mline_index", sdpMLineIndex)
        val response = request("POST", "rest/v1/call_ice_candidates", session = session, body = body, prefer = "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    /** Sends an authenticated renegotiation event used only for ICE recovery after a network change. */
    suspend fun sendCallNegotiationEvent(
        session: SupabaseSession,
        callId: String,
        targetId: String,
        eventType: String,
        negotiationId: String,
        sdp: String? = null
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        if (eventType !in setOf("restart_request", "relay_restart_request", "offer", "answer")) return@withContext GatewayResult(error = "Недопустимый сигнал звонка.")
        if ((eventType == "offer" || eventType == "answer") && sdp.isNullOrBlank()) return@withContext GatewayResult(error = "Пустое SDP-предложение.")
        val body = JSONObject().put("call_id", callId).put("sender_id", session.userId)
            .put("target_id", targetId).put("event_type", eventType).put("negotiation_id", negotiationId)
        if (sdp != null) body.put("sdp", sdp)
        val response = request("POST", "rest/v1/call_signaling_events", session = session, body = body, prefer = "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    /** Fetches only events addressed to the signed-in participant. */
    suspend fun loadCallNegotiationEvents(
        session: SupabaseSession,
        callId: String,
        afterId: Long
    ): GatewayResult<List<CallNegotiationEvent>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/call_signaling_events?select=id,sender_id,event_type,negotiation_id,sdp" +
                "&call_id=eq.${enc(callId)}&target_id=eq.${enc(session.userId)}&id=gt.$afterId&order=id.asc&limit=100",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректные сигналы звонка.")
        GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            CallNegotiationEvent(
                row.optLong("id"), row.optString("sender_id"), row.optString("event_type"),
                row.optString("negotiation_id"), row.optString("sdp").takeIf { it.isNotBlank() && it != "null" }
            )
        })
    }

    suspend fun loadCallIceCandidates(
        session: SupabaseSession,
        callId: String,
        afterId: Long
    ): GatewayResult<List<CallIceData>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/call_ice_candidates?select=id,sender_id,candidate,sdp_mid,sdp_mline_index" +
                "&call_id=eq.${enc(callId)}&target_id=eq.${enc(session.userId)}&id=gt.$afterId&order=id.asc&limit=100",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать ICE-кандидаты.")
        val result = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                add(CallIceData(
                    id = row.optLong("id"), senderId = row.optString("sender_id"),
                    candidate = row.optString("candidate"), sdpMid = row.optString("sdp_mid").takeIf { it != "null" && it.isNotBlank() },
                    sdpMLineIndex = row.optInt("sdp_mline_index")
                ))
            }
        }
        GatewayResult(value = result)
    }

    private fun JSONObject.toCallSessionData() = CallSessionData(
        id = optString("id"), callerId = optString("caller_id"), calleeId = optString("callee_id"),
        callType = optString("call_type", "audio"), status = optString("status", "ringing"),
        offerSdp = optString("offer_sdp").takeIf { it.isNotBlank() && it != "null" },
        answerSdp = optString("answer_sdp").takeIf { it.isNotBlank() && it != "null" }
    )

    fun observeChatMessages(
        session: SupabaseSession,
        chatId: String,
        onIncoming: (MessageUi) -> Unit,
        onStatus: (String) -> Unit = {},
        onReceiptsChanged: () -> Unit = {},
        onTyping: (Boolean) -> Unit = {}
    ): WebSocket? {
        if (!isConfigured) return null
        val base = runCatching { projectUrl.trimEnd('/').toHttpUrl() }.getOrNull() ?: return null
        val httpsSocketUrl = base.newBuilder()
            .addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey", publishableKey)
            .addQueryParameter("vsn", "2.0.0")
            .build()
            .toString()
        val wsUrl = httpsSocketUrl.replaceFirst("https://", "wss://")
        val topic = "realtime:chat:$chatId"
        val heartbeatExecutor = Executors.newSingleThreadScheduledExecutor()
        val heartbeatRef = AtomicLong(2)
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                val messageFilter = JSONObject()
                    .put("event", "INSERT")
                    .put("schema", "public")
                    .put("table", "messages")
                    .put("filter", "chat_id=eq.$chatId")
                val receiptFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "message_receipts")
                    .put("filter", "chat_id=eq.$chatId")
                val reactionFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "message_reactions")
                val pinnedFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "pinned_messages")
                val config = JSONObject()
                    .put("broadcast", JSONObject().put("ack", false).put("self", false))
                    .put("presence", JSONObject().put("enabled", false).put("key", ""))
                    .put("postgres_changes", JSONArray().put(messageFilter).put(receiptFilter).put(reactionFilter).put(pinnedFilter))
                    .put("private", false)
                val payload = JSONObject().put("config", config).put("access_token", session.accessToken)
                val join = JSONArray().put("1").put("1").put(topic).put("phx_join").put(payload)
                webSocket.send(join.toString())
                heartbeatExecutor.scheduleAtFixedRate({
                    val ref = heartbeatRef.getAndIncrement().toString()
                    val heartbeat = JSONArray().put(JSONObject.NULL).put(ref).put("phoenix").put("heartbeat").put(JSONObject())
                    webSocket.send(heartbeat.toString())
                }, 25, 25, TimeUnit.SECONDS)
                onStatus("Подключено к обновлениям")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                heartbeatExecutor.shutdownNow()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val frame = JSONArray(text)
                    val event = frame.optString(3)
                    val payload = frame.optJSONObject(4) ?: return
                    if (event == "broadcast") {
                        val eventName = payload.optString("event")
                        if (eventName == "typing") {
                            val typingPayload = payload.optJSONObject("payload") ?: return
                            if (typingPayload.optString("user_id") != session.userId) {
                                onTyping(typingPayload.optBoolean("typing"))
                            }
                        }
                        return
                    }
                    if (event != "postgres_changes") return
                    val data = payload.optJSONObject("data") ?: payload
                    val table = data.optString("table", payload.optString("table"))
                    if (table == "message_receipts" || table == "message_reactions" || table == "pinned_messages") {
                        onReceiptsChanged()
                        return
                    }
                    val record = data.optJSONObject("record") ?: payload.optJSONObject("record") ?: return
                    // Realtime postgres_changes contains only the inserted row, not PostgREST relations.
                    // Fetch the keyboard via a membership-checked RPC only for bot-authored messages.
                    val messageId = record.optString("id")
                    if (!record.isNull("bot_id") && messageId.matches(Regex("[0-9a-fA-F-]{36}"))) {
                        val markupResponse = request("POST", "rest/v1/rpc/pulse_get_message_bot_markup", session = session, body = JSONObject().put("p_message_id", messageId))
                        if (markupResponse.first in 200..299) {
                            val markup = runCatching { JSONObject(markupResponse.second) }.getOrNull()
                            if (markup != null && markup.length() > 0) record.put("pulse_bot_message_markup", JSONArray().put(JSONObject().put("reply_markup", markup)))
                        }
                    }
                    val message = record.toCloudMessage(session.userId, messageSequence.getAndIncrement())
                    if (!message.isMine) onIncoming(message)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                heartbeatExecutor.shutdownNow()
                onStatus("Realtime недоступен: ${t.message ?: "ошибка соединения"}")
            }
        }
        val request = Request.Builder().url(wsUrl).build()
        return client.newWebSocket(request, listener)
    }

    fun sendTyping(socket: WebSocket?, chatId: String, userId: String, typing: Boolean) {
        if (socket == null) return
        val joinedTopic = "realtime:chat:$chatId"
        val ref = typingSequence.getAndIncrement().toString()
        val payload = JSONObject()
            .put("type", "broadcast")
            .put("event", "typing")
            .put("payload", JSONObject().put("user_id", userId).put("typing", typing))
        val frame = JSONArray().put("1").put(ref).put(joinedTopic).put("broadcast").put(payload)
        socket.send(frame.toString())
    }

    // ---------------------------------------------------------------------
    // Business workspace / commerce / analytics / history import (4.54.0).
    // All privileged operations remain behind authenticated Edge Functions.
    // ---------------------------------------------------------------------
    suspend fun loadBusinessWorkspace(session: SupabaseSession): GatewayResult<BusinessProfileUi?> = withContext(Dispatchers.IO) {
        val response = request("GET", "rest/v1/business_profiles?select=id,public_name,description,email,phone,website,timezone,currency,is_published&owner_id=eq.${enc(session.userId)}&limit=1", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        if (row == null) GatewayResult(value = null) else GatewayResult(value = BusinessProfileUi(
            row.optString("id"), row.optString("public_name"), row.optString("description"), row.optString("email"),
            row.optString("phone"), row.optString("website"), row.optString("timezone", "UTC"),
            row.optString("currency", "EUR"), row.optBoolean("is_published")
        ))
    }

    suspend fun createBusinessWorkspace(session: SupabaseSession, publicName: String, description: String): GatewayResult<BusinessProfileUi> = withContext(Dispatchers.IO) {
        val name = publicName.trim().take(100)
        if (name.length < 2) return@withContext GatewayResult(error = "Название бизнеса должно содержать минимум два символа.")
        val body = JSONObject().put("owner_id", session.userId).put("public_name", name)
            .put("description", description.trim().take(2000)).put("currency", "EUR")
        val response = request("POST", "rest/v1/business_profiles", session, body, "return=representation")
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул созданный бизнес-профиль.")
        GatewayResult(value = BusinessProfileUi(row.optString("id"), row.optString("public_name"), row.optString("description"),
            row.optString("email"), row.optString("phone"), row.optString("website"), row.optString("timezone", "UTC"), row.optString("currency", "EUR"), row.optBoolean("is_published")))
    }

    suspend fun updateBusinessWorkspace(
        session: SupabaseSession, businessId: String, publicName: String, description: String,
        email: String, phone: String, website: String, timezone: String, currency: String, isPublished: Boolean
    ): GatewayResult<BusinessProfileUi> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный ID бизнес-профиля.")
        val name = publicName.trim().take(100)
        if (name.length < 2 || email.length > 254 || phone.length > 40 || website.length > 500 || description.length > 2000 || currency !in setOf("EUR","USD","RUB","GBP")) {
            return@withContext GatewayResult(error = "Проверьте название, контакты, описание и валюту бизнеса.")
        }
        val body = JSONObject().put("public_name", name).put("description", description.trim()).put("email", email.trim())
            .put("phone", phone.trim()).put("website", website.trim()).put("timezone", timezone.take(80))
            .put("currency", currency).put("is_published", isPublished).put("updated_at", java.time.Instant.now().toString())
        val response = request("PATCH", "rest/v1/business_profiles?id=eq.${enc(businessId)}", session, body, "return=representation")
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось сохранить бизнес-профиль.")
        GatewayResult(value = BusinessProfileUi(row.optString("id"), row.optString("public_name"), row.optString("description"), row.optString("email"),
            row.optString("phone"), row.optString("website"), row.optString("timezone"), row.optString("currency"), row.optBoolean("is_published")))
    }

    suspend fun listBusinessProducts(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessProductUi>> = withContext(Dispatchers.IO) {
        val response = request("GET", "rest/v1/business_products?select=id,title,description,product_type,price_minor,currency,billing_interval,is_active,is_public&business_id=eq.${enc(businessId)}&order=sort_order.asc,created_at.desc&limit=200", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
        GatewayResult(value = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let { row -> BusinessProductUi(
            row.optString("id"), row.optString("title"), row.optString("description"), row.optString("product_type"),
            row.optLong("price_minor"), row.optString("currency"), row.optString("billing_interval").takeIf { it.isNotBlank() && it != "null" },
            row.optBoolean("is_active"), row.optBoolean("is_public")) } })
    }

    suspend fun listPublicCommerceProducts(session:SupabaseSession):GatewayResult<List<BusinessProductUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/business_products?select=id,business_id,title,description,product_type,price_minor,currency,billing_interval,is_active,is_public&is_public=eq.true&is_active=eq.true&order=created_at.desc&limit=100",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessProductUi(r.optString("id"),r.optString("title"),r.optString("description"),r.optString("product_type"),r.optLong("price_minor"),r.optString("currency"),r.optString("billing_interval").takeIf{it.isNotBlank()&&it!="null"},r.optBoolean("is_active"),r.optBoolean("is_public"),r.optString("business_id").takeIf{it.isNotBlank()&&it!="null"})}})
    }

    suspend fun createBusinessProduct(
        session: SupabaseSession, businessId: String, title: String, description: String,
        productType: String, priceMinor: Long, currency: String, billingInterval: String?, isPublic: Boolean
    ): GatewayResult<BusinessProductUi> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || title.trim().isEmpty() || title.length > 120 || description.length > 4000 ||
            productType !in setOf("physical","digital","subscription","service") || priceMinor !in 0..1_000_000_000L ||
            currency !in setOf("EUR","USD","RUB","GBP") || (productType == "subscription") != (billingInterval in setOf("week","month","year"))) {
            return@withContext GatewayResult(error = "Проверьте параметры товара, цену и период подписки.")
        }
        val body = JSONObject().put("business_id",businessId).put("title",title.trim()).put("description",description.trim())
            .put("product_type",productType).put("price_minor",priceMinor).put("currency",currency)
            .put("billing_interval",billingInterval ?: JSONObject.NULL).put("is_public",isPublic).put("is_active",true)
        val response=request("POST","rest/v1/business_products",session,body,"return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull() ?: return@withContext GatewayResult(error="Сервер не вернул товар.")
        GatewayResult(value=BusinessProductUi(row.optString("id"),row.optString("title"),row.optString("description"),row.optString("product_type"),row.optLong("price_minor"),row.optString("currency"),row.optString("billing_interval").takeIf{it!="null"&&it.isNotBlank()},row.optBoolean("is_active"),row.optBoolean("is_public")))
    }

    suspend fun saveBusinessHours(session:SupabaseSession,businessId:String,hours:List<Triple<Int,String?,String?>>):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||hours.size!=7||hours.map{it.first}.toSet()!= (0..6).toSet()) return@withContext GatewayResult(error="Нужно указать расписание для всех семи дней.")
        val rows=JSONArray()
        for((day,open,close) in hours){
            val closed=open.isNullOrBlank()&&close.isNullOrBlank()
            if(!closed && (open==null||close==null||!open.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d"))||!close.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d"))||open==close))
                return@withContext GatewayResult(error="Неверное время работы для дня ${day+1}.")
            rows.put(JSONObject().put("business_id",businessId).put("weekday",day).put("opens_at",open?:JSONObject.NULL).put("closes_at",close?:JSONObject.NULL).put("is_closed",closed))
        }
        val response=request("POST","rest/v1/rpc/save_business_hours",session,JSONObject().put("p_business_id",businessId).put("p_rows",rows))
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
    }

    suspend fun listBusinessAutoReplies(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessAutoReplyUi>> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный бизнес-профиль.")
        val response = request("GET", "rest/v1/business_auto_replies?select=id,trigger_type,keyword,body,enabled,active_from,active_until,weekdays&business_id=eq.${enc(businessId)}&order=updated_at.desc&limit=100", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
            val days = row.optJSONArray("weekdays") ?: JSONArray()
            BusinessAutoReplyUi(row.optString("id"), row.optString("trigger_type"), row.optString("keyword"), row.optString("body"),
                row.optBoolean("enabled"), row.optString("active_from").takeIf { it.isNotBlank() && it != "null" },
                row.optString("active_until").takeIf { it.isNotBlank() && it != "null" },
                (0 until days.length()).mapNotNull { days.optInt(it, -1).takeIf { d -> d in 0..6 } })
        } })
    }

    suspend fun setBusinessAutoReplyEnabled(session: SupabaseSession, businessId: String, ruleId: String, enabled: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !ruleId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное правило автоответа.")
        val response = request("PATCH", "rest/v1/business_auto_replies?id=eq.${enc(ruleId)}&business_id=eq.${enc(businessId)}", session,
            JSONObject().put("enabled", enabled).put("updated_at", java.time.Instant.now().toString()), "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
    }

    suspend fun deleteBusinessAutoReply(session: SupabaseSession, businessId: String, ruleId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !ruleId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное правило автоответа.")
        val response = request("DELETE", "rest/v1/business_auto_replies?id=eq.${enc(ruleId)}&business_id=eq.${enc(businessId)}", session)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
    }

    suspend fun createBusinessAutoReply(
        session: SupabaseSession, businessId: String, trigger: String, keyword: String,
        bodyText: String, enabled: Boolean, activeFrom: String? = null, activeUntil: String? = null,
        weekdays: List<Int> = (0..6).toList()
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val timePattern = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || trigger !in setOf("welcome", "away", "keyword") ||
            bodyText.isBlank() || bodyText.length > 4000 || (trigger == "keyword" && keyword.isBlank()) || keyword.length > 100 ||
            (activeFrom != null && !timePattern.matches(activeFrom)) || (activeUntil != null && !timePattern.matches(activeUntil)) ||
            (activeFrom != null && activeUntil != null && activeFrom == activeUntil) ||
            weekdays.isEmpty() || weekdays.size > 7 || weekdays.any { it !in 0..6 } || weekdays.distinct().size != weekdays.size)
            return@withContext GatewayResult(error = "Проверьте тип, текст, дни недели и временное окно автоответа.")
        val dayArray = JSONArray().apply { weekdays.sorted().forEach { put(it) } }
        val body = JSONObject().put("business_id", businessId).put("trigger_type", trigger)
            .put("keyword", keyword.take(100)).put("body", bodyText.trim()).put("enabled", enabled)
            .put("active_from", activeFrom ?: JSONObject.NULL).put("active_until", activeUntil ?: JSONObject.NULL)
            .put("weekdays", dayArray)
        val response = request("POST", "rest/v1/business_auto_replies", session, body, "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
    }

    suspend fun createBusinessCrmConnection(session:SupabaseSession,businessId:String,name:String,endpoint:String):GatewayResult<String> = withContext(Dispatchers.IO) {
        val parsed=runCatching{endpoint.trim().toHttpUrl()}.getOrNull()
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||name.trim().isEmpty()||name.length>100||parsed==null||parsed.scheme!="https"||parsed.port!=443||parsed.host.isBlank()||parsed.host in setOf("localhost","127.0.0.1","0.0.0.0","::1"))
            return@withContext GatewayResult(error="CRM webhook должен использовать публичный HTTPS endpoint на стандартном порту.")
        val response=request("POST","rest/v1/business_crm_connections",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("endpoint_url",parsed.toString()).put("enabled",false).put("created_by",session.userId),"return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val id=runCatching{JSONArray(response.second).optJSONObject(0)?.optString("id")}.getOrNull()?.takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
            ?: return@withContext GatewayResult(error="CRM connection was not returned by the server.")
        GatewayResult(value=id)
    }

    suspend fun setBusinessCrmConnectionEnabled(session:SupabaseSession,businessId:String,connectionId:String,enabled:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!connectionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный CRM connection.")
        val response=request("PATCH","rest/v1/business_crm_connections?id=eq.${enc(connectionId)}&business_id=eq.${enc(businessId)}",session,JSONObject().put("enabled",enabled).put("updated_at",java.time.Instant.now().toString()),"return=minimal")
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
    }

    suspend fun linkBusinessChat(session:SupabaseSession,businessId:String,chatId:String,customerId:String):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!chatId.matches(Regex("[0-9a-fA-F-]{36}"))||!customerId.matches(Regex("[0-9a-fA-F-]{36}"))||customerId==session.userId)
            return@withContext GatewayResult(error="Проверьте ID бизнеса, чата и клиента.")
        val body=JSONObject().put("business_id",businessId).put("chat_id",chatId).put("customer_id",customerId).put("linked_by",session.userId)
        val response=request("POST","rest/v1/business_chat_links",session,body,"resolution=merge-duplicates,return=minimal")
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
    }

    suspend fun loadBusinessSlaPolicy(session:SupabaseSession,businessId:String):GatewayResult<BusinessSlaPolicyUi> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("POST","rest/v1/rpc/get_business_sla_policy",session,JSONObject().put("p_business_id",businessId))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ SLA.")
        GatewayResult(value=BusinessSlaPolicyUi(raw.optInt("first_response_minutes",15),raw.optInt("resolution_minutes",480)))
    }

    suspend fun saveBusinessSlaPolicy(session:SupabaseSession,businessId:String,firstResponseMinutes:Int,resolutionMinutes:Int):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||firstResponseMinutes !in 1..10080||resolutionMinutes !in firstResponseMinutes..43200)
            return@withContext GatewayResult(error="Первый ответ — 1–10080 минут, решение — не меньше времени ответа и не больше 43200 минут.")
        val response=request("POST","rest/v1/rpc/save_business_sla_policy",session,JSONObject().put("p_business_id",businessId).put("p_first_response_minutes",firstResponseMinutes).put("p_resolution_minutes",resolutionMinutes))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        GatewayResult(value=response.second.trim().equals("true",true))
    }

    suspend fun recordBusinessCrmTestEvent(session:SupabaseSession,businessId:String,connectionId:String):GatewayResult<String> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!connectionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректное CRM connection.")
        val response=request("POST","rest/v1/rpc/record_business_crm_test_event",session,JSONObject().put("p_business_id",businessId).put("p_connection_id",connectionId))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val eventId=response.second.trim().trim('"').takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
        GatewayResult(value=eventId,error=if(eventId==null) "CRM test event did not return an ID." else null)
    }

    suspend fun loadBusinessCrmHealth(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessCrmHealthUi>> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("POST","rest/v1/rpc/get_business_crm_health",session,JSONObject().put("p_business_id",businessId))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessCrmHealthUi(r.optString("connection_id"),r.optString("connection_name"),r.optBoolean("enabled"),r.optLong("pending_jobs"),r.optLong("failed_jobs"),r.optLong("sent_jobs"),r.optString("last_sent_at").takeIf{it.isNotBlank()&&it!="null"})}})
    }

    suspend fun retryBusinessCrmFailedJobs(session:SupabaseSession,businessId:String,limit:Int=20):GatewayResult<Int> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("POST","rest/v1/rpc/retry_business_crm_failed_jobs",session,JSONObject().put("p_business_id",businessId).put("p_limit",limit.coerceIn(1,100)))
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=response.second.trim().toIntOrNull()?:0)
    }

    suspend fun setBusinessOperatorProfile(session:SupabaseSession,businessId:String,skills:List<String>,capacity:Int,isAvailable:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||skills.size>20||skills.any{it.length>40}) return@withContext GatewayResult(error="Проверьте навыки оператора и лимиты.")
        val response=request("POST","rest/v1/rpc/set_business_operator_profile",session,JSONObject().put("p_business_id",businessId).put("p_skills",JSONArray(skills)).put("p_max_open_assignments",capacity.coerceIn(1,50)).put("p_is_available",isAvailable))
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=response.second.trim().equals("true",true))
    }

    suspend fun autoAssignBusinessConversation(session:SupabaseSession,businessId:String,chatId:String,requiredSkill:String?=null):GatewayResult<String> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!chatId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес или чат.")
        val response=request("POST","rest/v1/rpc/auto_assign_business_conversation",session,JSONObject().put("p_business_id",businessId).put("p_chat_id",chatId).put("p_required_skill",requiredSkill?.take(40)?:JSONObject.NULL))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val id=response.second.trim().trim('"').takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
        GatewayResult(value=id,error=if(id==null) "Нет доступного оператора с нужным навыком или свободной ёмкостью." else null)
    }

    suspend fun requestCommerceRefund(session:SupabaseSession,paymentId:String,reason:String="requested_by_customer"):GatewayResult<String> = withContext(Dispatchers.IO) {
        if(!paymentId.matches(Regex("[0-9a-fA-F-]{36}"))||reason !in setOf("requested_by_customer","duplicate","fraudulent","other")) return@withContext GatewayResult(error="Некорректный запрос возврата.")
        val response=request("POST","functions/v1/commerce-refund-request",session,JSONObject().put("payment_id",paymentId).put("reason",reason).put("idempotency_key",java.util.UUID.randomUUID().toString()))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ платёжного сервера.")
        GatewayResult(value=raw.optString("status").ifBlank{"pending"})
    }

    suspend fun listBusinessHours(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessHourUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/business_hours?select=weekday,opens_at,closes_at,is_closed&business_id=eq.${enc(businessId)}&order=weekday.asc",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessHourUi(r.optInt("weekday"),r.optString("opens_at").takeIf{it.isNotBlank()&&it!="null"},r.optString("closes_at").takeIf{it.isNotBlank()&&it!="null"},r.optBoolean("is_closed"))}})
    }

    suspend fun listBusinessQuickReplies(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessQuickReplyUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/business_quick_replies?select=id,shortcut,title,body&business_id=eq.${enc(businessId)}&order=shortcut.asc&limit=200",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessQuickReplyUi(r.optString("id"),r.optString("shortcut"),r.optString("title"),r.optString("body"))}})
    }

    suspend fun createBusinessQuickReply(session: SupabaseSession,businessId:String,shortcut:String,title:String,bodyText:String):GatewayResult<BusinessQuickReplyUi> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !shortcut.matches(Regex("/[a-zA-Z0-9_]{1,32}")) || title.trim().isEmpty() || title.length>80 || bodyText.isBlank() || bodyText.length>4000)
            return@withContext GatewayResult(error="Некорректная быстрая команда или текст ответа.")
        val response=request("POST","rest/v1/business_quick_replies",session,JSONObject().put("business_id",businessId).put("shortcut",shortcut).put("title",title.trim()).put("body",bodyText.trim()).put("created_by",session.userId),"return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val r=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Не удалось сохранить быстрый ответ.")
        GatewayResult(value=BusinessQuickReplyUi(r.optString("id"),r.optString("shortcut"),r.optString("title"),r.optString("body")))
    }

    suspend fun listBusinessLabels(session: SupabaseSession,businessId:String):GatewayResult<List<BusinessLabelUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/business_labels?select=id,name,color&business_id=eq.${enc(businessId)}&order=name.asc&limit=200",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessLabelUi(r.optString("id"),r.optString("name"),r.optString("color"))}})
    }

    suspend fun createBusinessLabel(session:SupabaseSession,businessId:String,name:String,color:String):GatewayResult<BusinessLabelUi> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || name.trim().isEmpty() || name.length>40 || !color.matches(Regex("#[0-9A-Fa-f]{6}"))) return@withContext GatewayResult(error="Проверьте название и цвет метки.")
        val response=request("POST","rest/v1/business_labels",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("color",color),"return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val r=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Не удалось создать метку.")
        GatewayResult(value=BusinessLabelUi(r.optString("id"),r.optString("name"),r.optString("color")))
    }

    suspend fun assignBusinessConversation(session:SupabaseSession,businessId:String,chatId:String,operatorId:String?,status:String,priority:Int):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !chatId.matches(Regex("[0-9a-fA-F-]{36}")) || (operatorId!=null&&!operatorId.matches(Regex("[0-9a-fA-F-]{36}"))) || status !in setOf("open","pending","resolved","closed") || priority !in 1..3)
            return@withContext GatewayResult(error="Некорректные параметры маршрутизации обращения.")
        val body=JSONObject().put("business_id",businessId).put("chat_id",chatId).put("operator_id",operatorId?:JSONObject.NULL).put("status",status).put("priority",priority).put("assigned_by",session.userId)
        val response=request("POST","rest/v1/business_assignments?on_conflict=business_id,chat_id",session,body,"resolution=merge-duplicates,return=minimal")
        if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
    }

    suspend fun listBusinessAssignments(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessAssignmentUi>> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("GET","rest/v1/business_assignments?select=id,chat_id,operator_id,status,priority,updated_at&business_id=eq.${enc(businessId)}&order=updated_at.desc&limit=100",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный список обращений.")
        GatewayResult(value=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
            BusinessAssignmentUi(row.optString("id"),row.optString("chat_id"),row.optString("operator_id").takeIf{it.isNotBlank()&&it!="null"},row.optString("status"),row.optInt("priority",2),row.optString("updated_at").takeIf{it.isNotBlank()&&it!="null"})
        } })
    }

    suspend fun listBusinessTemplates(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessTemplateUi>> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("GET","rest/v1/business_templates?select=id,name,locale,body,category,status&business_id=eq.${enc(businessId)}&order=created_at.desc&limit=100",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessTemplateUi(r.optString("id"),r.optString("name"),r.optString("locale"),r.optString("body"),r.optString("category"),r.optString("status"))}})
    }

    suspend fun createBusinessTemplate(session:SupabaseSession,businessId:String,name:String,locale:String,body:String,category:String):GatewayResult<BusinessTemplateUi> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||name.trim().length !in 1..100||locale.length !in 2..16||body.trim().length !in 1..4000||category !in setOf("utility","marketing","authentication"))
            return@withContext GatewayResult(error="Проверьте название, язык, категорию и текст шаблона.")
        val response=request("POST","rest/v1/business_templates",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("locale",locale).put("body",body.trim()).put("category",category).put("status","draft"),"return=representation")
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ шаблона.")
        GatewayResult(value=BusinessTemplateUi(row.optString("id"),row.optString("name"),row.optString("locale"),row.optString("body"),row.optString("category"),row.optString("status")))
    }


    suspend fun recordPublicBusinessView(session: SupabaseSession, businessId: String, productId: String? = null): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || (productId != null && !productId.matches(Regex("[0-9a-fA-F-]{36}"))))
            return@withContext GatewayResult(error = "Некорректный бизнес или товар.")
        val response = request("POST", "rest/v1/rpc/record_public_business_view", session,
            JSONObject().put("p_business_id", businessId).put("p_product_id", productId ?: JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun loadBusinessAnalytics(session:SupabaseSession,businessId:String,days:Int=30):GatewayResult<BusinessAnalyticsUi> = withContext(Dispatchers.IO) {
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
        val response=request("POST","rest/v1/rpc/get_business_analytics",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ аналитики.")
        val daily=raw.optJSONArray("daily")?:JSONArray()
        val funnelResponse=request("POST","rest/v1/rpc/get_business_conversion_funnel",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
        val funnel=if(funnelResponse.first in 200..299) runCatching{JSONObject(funnelResponse.second)}.getOrNull() else null
        val reconciliationResponse=request("POST","rest/v1/rpc/get_business_commerce_reconciliation",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
        val reconciliation=if(reconciliationResponse.first in 200..299) runCatching{JSONObject(reconciliationResponse.second)}.getOrNull() else null
        val slaResponse=request("POST","rest/v1/rpc/get_business_sla_summary",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
        val sla=if(slaResponse.first in 200..299) runCatching{JSONObject(slaResponse.second)}.getOrNull() else null
        val payoutRows=reconciliation?.optJSONArray("payout_recent")?:JSONArray()
        val payoutRecent=(0 until payoutRows.length()).mapNotNull{payoutRows.optJSONObject(it)?.let{r->BusinessPayoutUi(r.optString("event_type"),r.optString("status"),r.optLong("amount_minor"),r.optString("currency","EUR"),r.optString("occurred_at"))}}
        GatewayResult(value=BusinessAnalyticsUi(raw.optInt("days",days),raw.optString("currency","EUR"),raw.optLong("views"),raw.optLong("conversations"),raw.optLong("resolved"),raw.optLong("orders"),raw.optLong("revenue_minor"),
            (0 until daily.length()).mapNotNull{daily.optJSONObject(it)?.let{r->BusinessAnalyticsDayUi(r.optString("day"),r.optLong("views"),r.optLong("conversations"),r.optLong("resolved"),r.optLong("orders"),r.optLong("revenue_minor"))}},
            funnel?.optLong("paid_payments") ?: 0L,funnel?.optLong("refund_minor") ?: 0L,funnel?.optLong("gross_revenue_minor") ?: raw.optLong("revenue_minor"),
            funnel?.optLong("net_revenue_minor") ?: raw.optLong("revenue_minor"),funnel?.optDouble("view_to_conversation_rate") ?: 0.0,
            funnel?.optDouble("conversation_to_order_rate") ?: 0.0,funnel?.optDouble("order_to_paid_rate") ?: 0.0,funnel?.optLong("disputes") ?: 0L,
            reconciliation?.optLong("refund_count")?:0L,reconciliation?.optLong("refund_pending")?:0L,reconciliation?.optLong("refund_failed")?:0L,
            reconciliation?.optLong("open_disputes")?:0L,reconciliation?.optLong("disputes_won")?:0L,reconciliation?.optLong("disputes_lost")?:0L,
            reconciliation?.optLong("payout_pending")?:0L,reconciliation?.optLong("payout_paid")?:0L,reconciliation?.optLong("payout_failed")?:0L,payoutRecent,
            sla?.optLong("open_assignments")?:0L,sla?.optLong("first_response_breached")?:0L,sla?.optLong("resolution_breached")?:0L,
            sla?.optDouble("average_first_response_minutes")?:0.0,sla?.optDouble("average_resolution_minutes")?:0.0))
    }

    suspend fun listBusinessPayments(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessPaymentUi>> = withContext(Dispatchers.IO) {
        val response=request("GET","rest/v1/commerce_payments?select=id,payment_type,amount_minor,currency,status,description,created_at&business_id=eq.${enc(businessId)}&order=created_at.desc&limit=100",session)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
        GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessPaymentUi(r.optString("id"),r.optString("payment_type"),r.optLong("amount_minor"),r.optString("currency"),r.optString("status"),r.optString("description"),r.optString("created_at"))}})
    }

    suspend fun loadMyCommerceSubscriptions(session: SupabaseSession): GatewayResult<List<CommerceSubscriptionUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/commerce-subscription-manage", session, JSONObject().put("action", "list"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONObject(response.second).optJSONArray("subscriptions") }.getOrNull() ?: JSONArray()
        GatewayResult(value = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { row ->
            CommerceSubscriptionUi(row.optString("id"), row.optString("title", "Подписка Pulse"), row.optString("status"),
                row.optString("current_period_end").takeIf { it.isNotBlank() && it != "null" }, row.optBoolean("cancel_at_period_end"), row.optBoolean("can_manage"))
        } })
    }

    suspend fun setMyCommerceSubscriptionCancellation(session: SupabaseSession, subscriptionId: String, cancel: Boolean): GatewayResult<CommerceSubscriptionUi> = withContext(Dispatchers.IO) {
        if (!subscriptionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректная подписка.")
        val response = request("POST", "functions/v1/commerce-subscription-manage", session,
            JSONObject().put("action", if (cancel) "cancel" else "resume").put("subscription_id", subscriptionId).put("idempotency_key", java.util.UUID.randomUUID().toString()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ платёжного сервера.")
        GatewayResult(value = CommerceSubscriptionUi(subscriptionId, "Подписка Pulse", row.optString("status"),
            row.optString("current_period_end").takeIf { it.isNotBlank() && it != "null" }, row.optBoolean("cancel_at_period_end"), true))
    }

    suspend fun createCommerceCheckout(
        session:SupabaseSession,action:String,productId:String?,recipientId:String?,amountMinor:Long?,currency:String,idempotencyKey:String,creatorTierId:String?=null
    ):GatewayResult<String> = withContext(Dispatchers.IO) {
        if(action !in setOf("purchase","subscription","tip","creator_subscription") || (productId!=null&&!productId.matches(Regex("[0-9a-fA-F-]{36}"))) || (recipientId!=null&&!recipientId.matches(Regex("[0-9a-fA-F-]{36}"))) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}")) || currency !in setOf("EUR","USD","RUB","GBP") || (action=="tip"&&amountMinor !in 100..100_000_000L))
            return@withContext GatewayResult(error="Некорректные параметры оплаты.")
        val body=JSONObject().put("action",action).put("product_id",productId?:JSONObject.NULL).put("recipient_id",recipientId?:JSONObject.NULL)
            .put("amount_minor",amountMinor?:JSONObject.NULL).put("creator_tier_id",creatorTierId?:JSONObject.NULL).put("currency",currency).put("idempotency_key",idempotencyKey)
        val response=request("POST","functions/v1/commerce-checkout",session,body)
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val url=runCatching{JSONObject(response.second).optString("checkout_url")}.getOrNull()?.takeIf{it.startsWith("https://")}
            ?:return@withContext GatewayResult(error="Платёжный сервер не вернул безопасную HTTPS-ссылку.")
        GatewayResult(value=url)
    }

    suspend fun createStripeConnectOnboarding(session: SupabaseSession, countryCode: String, businessId: String? = null): GatewayResult<String> = withContext(Dispatchers.IO) {
        val country = countryCode.trim().uppercase(Locale.ROOT)
        if (country !in java.util.Locale.getISOCountries() || (businessId != null && !businessId.matches(Regex("[0-9a-fA-F-]{36}"))))
            return@withContext GatewayResult(error = "Укажите корректную двухбуквенную страну регистрации.")
        val body = JSONObject().put("action", "start").put("country_code", country).put("business_id", businessId ?: JSONObject.NULL)
        val response = request("POST", "functions/v1/commerce-connect-onboarding", session, body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val link = runCatching { JSONObject(response.second).optString("onboarding_url") }.getOrNull()
            ?.takeIf { it.startsWith("https://connect.stripe.com/") }
            ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку подключения.")
        GatewayResult(value = link)
    }

    suspend fun loadStripeConnectStatus(session: SupabaseSession, businessId: String? = null): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/commerce-connect-onboarding", session,
            JSONObject().put("action", "status").put("business_id", businessId ?: JSONObject.NULL))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный статус Stripe Connect.")
        GatewayResult(value = json)
    }

    suspend fun loadCreatorMonetizationSettings(session: SupabaseSession): GatewayResult<CreatorMonetizationSettingsUi> = withContext(Dispatchers.IO) {
        val response = request("GET", "rest/v1/creator_monetization?select=enabled,min_tip_minor,currency&creator_id=eq.${enc(session.userId)}&limit=1", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        GatewayResult(value = CreatorMonetizationSettingsUi(row?.optBoolean("enabled") ?: false,row?.optLong("min_tip_minor") ?: 500L,row?.optString("currency") ?: "EUR"))
    }

    suspend fun loadPublicCreatorMonetization(session: SupabaseSession, creatorId: String): GatewayResult<CreatorMonetizationSettingsUi> = withContext(Dispatchers.IO) {
        if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
        val response = request("GET", "rest/v1/creator_monetization?select=enabled,min_tip_minor,currency&creator_id=eq.${enc(creatorId)}&enabled=eq.true&limit=1", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(value = CreatorMonetizationSettingsUi(false, 100, "EUR"))
        GatewayResult(value = CreatorMonetizationSettingsUi(row.optBoolean("enabled"), row.optLong("min_tip_minor", 100), row.optString("currency", "EUR")))
    }

    suspend fun updateCreatorMonetization(session: SupabaseSession, enabled: Boolean, minTipMinor: Long, currency: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (minTipMinor !in 100..100_000_000L || currency !in setOf("EUR", "USD", "GBP", "RUB")) return@withContext GatewayResult(error = "Некорректные настройки чаевых.")
        val body = JSONObject().put("creator_id", session.userId).put("enabled", enabled).put("min_tip_minor", minTipMinor).put("currency", currency)
        val response = request("POST", "rest/v1/creator_monetization?on_conflict=creator_id", session, body, "resolution=merge-duplicates,return=minimal")
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = true)
    }

    suspend fun loadCreatorSubscriptionTiers(session: SupabaseSession, creatorId: String): GatewayResult<List<CreatorSubscriptionTierUi>> = withContext(Dispatchers.IO) {
        if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
        val response = request("GET", "rest/v1/creator_subscription_tiers?select=id,creator_id,title,description,amount_minor,currency,billing_interval,is_active&creator_id=eq.${enc(creatorId)}&is_active=eq.true&order=amount_minor.asc", session)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
        GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { CreatorSubscriptionTierUi(it.optString("id"),it.optString("creator_id"),it.optString("title"),it.optString("description"),it.optLong("amount_minor"),it.optString("currency"),it.optString("billing_interval"),it.optBoolean("is_active")) } })
    }

    suspend fun createCreatorSubscriptionTier(session: SupabaseSession, title: String, description: String, amountMinor: Long, currency: String, interval: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (title.trim().length !in 1..80 || description.length > 1000 || amountMinor !in 100..100_000_000L || currency !in setOf("EUR","USD","GBP","RUB") || interval !in setOf("month","year"))
            return@withContext GatewayResult(error = "Проверьте название, сумму, валюту и период подписки.")
        val response = request("POST", "rest/v1/creator_subscription_tiers", session,
            JSONObject().put("creator_id",session.userId).put("title",title.trim()).put("description",description.take(1000)).put("amount_minor",amountMinor).put("currency",currency).put("billing_interval",interval).put("is_active",true),
            "return=representation")
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val id = runCatching { JSONArray(response.second).optJSONObject(0)?.optString("id") }.getOrNull()?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
            ?: return@withContext GatewayResult(error = "Не удалось получить ID тарифного плана.")
        GatewayResult(value = id)
    }

    suspend fun createCreatorSubscriptionCheckout(session: SupabaseSession, tierId: String, currency: String, idempotencyKey: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!tierId.matches(Regex("[0-9a-fA-F-]{36}")) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный тариф.")
        val response = request("POST", "functions/v1/commerce-checkout", session,
            JSONObject().put("action","creator_subscription").put("creator_tier_id",tierId).put("currency",currency).put("idempotency_key",idempotencyKey))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val link = runCatching { JSONObject(response.second).optString("checkout_url") }.getOrNull()?.takeIf { it.startsWith("https://checkout.stripe.com/") }
            ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку оплаты.")
        GatewayResult(value = link)
    }

    suspend fun loadCommunityAnalytics(session: SupabaseSession, communityId: String): GatewayResult<CommunityAnalyticsUi> = withContext(Dispatchers.IO) {
        if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
        val response = request("POST", "rest/v1/rpc/get_community_analytics", session, JSONObject().put("p_community_id", communityId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная аналитика сообщества.")
        GatewayResult(value = CommunityAnalyticsUi(row.optInt("members"),row.optInt("groups"),row.optInt("channels"),row.optInt("group_messages_30d"),row.optInt("channel_posts_30d"),row.optInt("active_members_30d")))
    }

    suspend fun followCreator(session: SupabaseSession, creatorId: String, source: String = "profile"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}")) || source !in setOf("profile","feed","search","shared_link","suggested")) return@withContext GatewayResult(error = "Некорректный автор или источник подписки.")
        val response = request("POST", "rest/v1/rpc/follow_creator", session, JSONObject().put("p_creator_id", creatorId).put("p_source", source))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        GatewayResult(value = response.second.trim().equals("true", true))
    }

    suspend fun createBusinessApiKey(session:SupabaseSession,businessId:String,scopes:List<String>):GatewayResult<CreatedBusinessApiKeyUi> = withContext(Dispatchers.IO) {
        val allowed=setOf("business.read","products.read","messages.send","templates.send","analytics.read")
        val safe=scopes.distinct().filter{it in allowed}.take(5)
        if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||safe.isEmpty()) return@withContext GatewayResult(error="Выберите допустимые права API.")
        val response=request("POST","functions/v1/business-api-key",session,JSONObject().put("action","create").put("business_id",businessId).put("scopes",JSONArray(safe)))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val row=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ API-ключа.")
        val token=row.optString("token").takeIf{it.startsWith("pbiz_")}?:return@withContext GatewayResult(error="Сервер не вернул API-ключ.")
        GatewayResult(value=CreatedBusinessApiKeyUi(row.optString("id"),token,row.optString("key_prefix")))
    }

    suspend fun uploadHistoryImportMedia(
        session:SupabaseSession,jobId:String,index:Int,file:File,fileName:String,mimeType:String,messageSourceId:String
    ):GatewayResult<HistoryStagedMediaUi> = withContext(Dispatchers.IO) {
        if(!jobId.matches(Regex("[0-9a-fA-F-]{36}"))||index !in 0..10000||!file.isFile||file.length() !in 1..(32L*1024*1024)||messageSourceId.length !in 1..420)
            return@withContext GatewayResult(error="Вложение импорта превышает допустимый размер или имеет неверный идентификатор.")
        val digest=MessageDigest.getInstance("SHA-256").digest("$index:$messageSourceId:$fileName".toByteArray()).joinToString(""){"%02x".format(it)}.take(20)
        val safeName=fileName.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"),"_").take(100).ifBlank{"attachment.bin"}
        val sourcePath="${session.userId}/$jobId/$digest-$safeName"
        val encoded=sourcePath.split('/').joinToString("/"){enc(it)}
        val upload=Request.Builder().url(projectUrl.trimEnd('/')+"/storage/v1/object/pulse-history-import-staging/$encoded")
            .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
            .header("Content-Type",mimeType.take(120).ifBlank{"application/octet-stream"}).header("x-upsert","false")
            .post(file.asRequestBody(mimeType.take(120).ifBlank{"application/octet-stream"}.toMediaType())).build()
        try {
            mediaUploadClient.newCall(upload).execute().use{r->
                if(!r.isSuccessful) return@withContext GatewayResult(error="Не удалось загрузить вложение импорта (HTTP ${r.code}): ${r.body?.string().orEmpty().take(300)}",statusCode=r.code)
            }
        } catch(e:Exception){return@withContext GatewayResult(error="Ошибка загрузки вложения: ${e.message}")}
        GatewayResult(value=HistoryStagedMediaUi(sourcePath,sourcePath,messageSourceId,safeName,mimeType.take(120),file.length()))
    }

    suspend fun submitHistoryImport(
        session:SupabaseSession,jobId:String,source:String,chats:JSONArray,media:JSONArray
    ):GatewayResult<HistoryImportResultUi> = withContext(Dispatchers.IO) {
        if(!jobId.matches(Regex("[0-9a-fA-F-]{36}"))||source !in setOf("telegram","whatsapp","vk","json")||chats.length() !in 1..100||chats.toString().length>12*1024*1024||media.length()>1000||media.toString().length>2*1024*1024)
            return@withContext GatewayResult(error="Импорт превышает лимит или имеет неверный формат.")
        val response=request("POST","functions/v1/history-import",session,JSONObject().put("job_id",jobId).put("source",source).put("chats",chats).put("staged_media",media))
        if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
        val row=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Сервер вернул некорректный результат импорта.")
        GatewayResult(value=HistoryImportResultUi(jobId,row.optInt("chats"),row.optInt("messages"),row.optInt("attachments"),row.optInt("missing_media")))
    }

    suspend fun adsCampaignApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/ads-campaign-api", session, body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else runCatching { JSONObject(response.second) }
            .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Сервер вернул некорректный ответ рекламного API.") })
    }

    suspend fun createAdsCheckout(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/ads-checkout", session, body)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        else runCatching { JSONObject(response.second) }
            .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Сервер вернул некорректный ответ оплаты рекламы.") })
    }

    private fun request(
        method: String,
        path: String,
        session: SupabaseSession? = null,
        body: JSONObject? = null,
        prefer: String? = null,
        accessTokenOverride: String? = null
    ): Pair<Int, String> {
        if (!isConfigured) return 0 to "Supabase не настроен. Заполните SUPABASE_URL и SUPABASE_PUBLISHABLE_KEY в secrets.properties."
        val url = projectUrl.trimEnd('/') + "/" + path.trimStart('/')
        val builder = Request.Builder()
            .url(url)
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
        val bearer = accessTokenOverride ?: session?.accessToken
        if (!bearer.isNullOrBlank()) builder.header("Authorization", "Bearer $bearer")
        if (prefer != null) builder.header("Prefer", prefer)
        val requestBody = body?.toString()?.toRequestBody(jsonMediaType)
        when (method.uppercase(Locale.ROOT)) {
            "POST" -> builder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PUT" -> builder.put(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "DELETE" -> builder.delete(requestBody)
            else -> builder.get()
        }
        return try {
            client.newCall(builder.build()).execute().use { response ->
                response.code to (response.body?.string().orEmpty())
            }
        } catch (error: Exception) {
            0 to (error.message ?: "Ошибка сети")
        }
    }

    private fun parseSession(raw: String): SupabaseSession? = runCatching {
        val json = JSONObject(raw)
        val user = json.getJSONObject("user")
        val access = json.getString("access_token")
        val refresh = json.getString("refresh_token")
        val userId = user.getString("id")
        require(refresh.isNotBlank())
        val claims = jwtClaims(access) ?: throw IllegalArgumentException("Supabase access token is not a JWT.")
        val tokenExpiry = claims.optLong("exp", 0L)
        val responseExpiry = json.optLong("expires_at", tokenExpiry)
        val now = System.currentTimeMillis() / 1000L
        require(AuthSessionTokenPolicy.isConsistent(userId, claims.optString("sub"), tokenExpiry, responseExpiry, now))
        SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            email = user.optString("email"),
            expiresAtEpochSeconds = AuthSessionTokenPolicy.effectiveExpiry(tokenExpiry, responseExpiry),
            sessionId = claims.optString("session_id").takeIf { it.isNotBlank() && it != "null" },
            phone = user.optString("phone").takeIf { it.isNotBlank() && it != "null" }
        )
    }.getOrNull()

    private fun parseUserAndTokens(rawUser: String, access: String, refresh: String): SupabaseSession? = runCatching {
        val user = JSONObject(rawUser)
        val userId = user.getString("id")
        require(refresh.isNotBlank())
        val claims = jwtClaims(access) ?: throw IllegalArgumentException("Supabase callback access token is not a JWT.")
        val tokenExpiry = claims.optLong("exp", 0L)
        val now = System.currentTimeMillis() / 1000L
        require(AuthSessionTokenPolicy.isConsistent(userId, claims.optString("sub"), tokenExpiry, tokenExpiry, now))
        SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            email = user.optString("email"),
            expiresAtEpochSeconds = tokenExpiry,
            sessionId = claims.optString("session_id").takeIf { it.isNotBlank() && it != "null" },
            phone = user.optString("phone").takeIf { it.isNotBlank() && it != "null" }
        )
    }.getOrNull()

    private fun jwtClaims(token: String): JSONObject? = runCatching {
        val payload = token.split('.').getOrNull(1) ?: return null
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        JSONObject(String(decoded, Charsets.UTF_8))
    }.getOrNull()

    private fun isValidEmail(email: String): Boolean {
        return AuthInputPolicy.isValidEmail(email)
    }

    private fun errorMessage(raw: String): String = runCatching {
        val json = JSONObject(raw)
        json.optString("msg").ifBlank {
            json.optString("message").ifBlank {
                json.optString("error_description").ifBlank {
                    json.optString("error").ifBlank { raw.take(240) }
                }
            }
        }
    }.getOrDefault(raw.take(240).ifBlank { "Неизвестная ошибка сервера" })

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

}

private fun JSONObject.toCloudUserProfile() = CloudUserProfile(
    id = optString("id"),
    displayName = optString("display_name").ifBlank { "Пользователь" },
    username = optString("username").takeIf { it.isNotBlank() && it != "null" },
    bio = optString("bio").takeIf { it.isNotBlank() && it != "null" },
    avatarUrl = optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }
)

private fun parseCloudEpoch(value: String): Long {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX"
    )
    for (pattern in patterns) {
        val parsed = runCatching {
            SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(value)?.time
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return 0L
}

private fun formatRelativePresence(epoch: Long): String {
    val minutes = ((System.currentTimeMillis() - epoch).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 1 -> "только что"
        minutes < 60 -> "$minutes мин. назад"
        minutes < 1440 -> "${minutes / 60} ч. назад"
        else -> "${minutes / 1440} дн. назад"
    }
}

private fun formatCloudTime(value: String): String = runCatching {
    val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val date = parser.parse(value.substringBefore('.').removeSuffix("Z")) ?: Date()
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
}.getOrDefault("сейчас")

private fun JSONObject.toCloudMessage(currentUserId: String, fallbackId: Long): MessageUi {
    val senderId = optString("sender_id")
    val archivedSenderName = optString("archived_sender_name").takeIf { it.isNotBlank() && it != "null" }
    val body = optString("body").takeUnless { it == "null" }
    val created = optString("created_at")
    val nestedAttachments = optJSONArray("message_attachments")
    val attachments = if (nestedAttachments == null) emptyList() else (0 until nestedAttachments.length()).mapNotNull { index ->
        val row = nestedAttachments.optJSONObject(index) ?: return@mapNotNull null
        AttachmentUi(
            id = row.optString("id"), storagePath = row.optString("storage_path"),
            fileName = row.optString("file_name").ifBlank { "Вложение" },
            mimeType = row.optString("mime_type").ifBlank { "application/octet-stream" },
            sizeBytes = row.optLong("size_bytes")
        )
    }
    val attachment = attachments.firstOrNull()
    val type = optString("message_type").ifBlank { "text" }
    val locationRow = optJSONArray("message_locations")?.optJSONObject(0)
    val isDeleted = !isNull("deleted_at") && optString("deleted_at").isNotBlank()
    val displayText = if (isDeleted) "Сообщение удалено" else body?.takeIf { it.isNotBlank() } ?: when (type) {
        "image" -> "Фотография"
        "video" -> "Видео"
        "voice" -> "Голосовое сообщение"
        "audio" -> "Аудио"
        "file" -> "Файл"
        "album" -> "Альбом"
        "location" -> locationRow?.optString("label")?.takeIf { it.isNotBlank() && it != "null" } ?: "Местоположение"
        "sticker" -> if (body?.startsWith("pulse-sticker:") == true) "Стикер" else body?.takeIf { it.isNotBlank() } ?: "Стикер"
        else -> ""
    }
    val receipts = optJSONArray("message_receipts")
    val recipientReceipts = if (receipts == null) emptyList() else (0 until receipts.length()).mapNotNull { index ->
        receipts.optJSONObject(index)?.takeIf { it.optString("user_id") != senderId }
    }
    val deliveryStatus = when {
        recipientReceipts.isNotEmpty() && recipientReceipts.all { !it.isNull("read_at") } -> DeliveryStatus.READ
        recipientReceipts.isNotEmpty() && recipientReceipts.all { !it.isNull("delivered_at") } -> DeliveryStatus.DELIVERED
        else -> DeliveryStatus.SENT
    }
    val reactionRows = optJSONArray("message_reactions")
    val groupedReactions = linkedMapOf<String, MutableList<String>>()
    if (reactionRows != null) {
        for (index in 0 until reactionRows.length()) {
            val reaction = reactionRows.optJSONObject(index) ?: continue
            val emoji = reaction.optString("reaction")
            val userId = reaction.optString("user_id")
            if (emoji.isNotBlank()) groupedReactions.getOrPut(emoji) { mutableListOf() }.add(userId)
        }
    }
    val reactions = groupedReactions.map { (emoji, users) ->
        MessageReaction(emoji, users.size, currentUserId in users)
    }.toMutableList().apply {
        val archived = optJSONArray("archived_reactions")
        if (archived != null) for (i in 0 until archived.length()) {
            val row = archived.optJSONObject(i) ?: continue
            val emoji = row.optString("emoji")
            if (emoji.isNotBlank() && none { it.emoji == emoji }) add(MessageReaction(emoji, row.optInt("count").coerceAtLeast(0), false))
        }
    }
    val pinned = optJSONArray("pinned_messages")?.length()?.let { it > 0 } ?: false
    val markupRows = optJSONArray("pulse_bot_message_markup")
    val markup = markupRows?.optJSONObject(0)?.optJSONObject("reply_markup")
    val inlineKeyboard = markup?.optJSONArray("inline_keyboard")?.let { rows ->
        (0 until rows.length()).mapNotNull { rowIndex -> rows.optJSONArray(rowIndex)?.let { buttons ->
            (0 until buttons.length()).mapNotNull { buttonIndex -> buttons.optJSONObject(buttonIndex)?.let { button ->
                val text = button.optString("text").take(64)
                val callback = button.optString("callback_data").takeIf { it.isNotBlank() && it.length <= 64 && it != "null" }
                val url = button.optString("url").takeIf { value ->
                    value.length <= 2048 && value.startsWith("https://", true) && runCatching { java.net.URI(value).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)
                }
                if (text.isBlank() || (callback == null) == (url == null)) null else com.pulse.messenger.data.BotInlineButtonUi(text, callback, url)
            } }
        } }.filter { it.isNotEmpty() }
    }.orEmpty()
    return MessageUi(
        id = runCatching { java.util.UUID.fromString(optString("id")).mostSignificantBits }
            .getOrElse { fallbackId },
        text = displayText,
        time = formatCloudTime(created),
        isMine = senderId == currentUserId && archivedSenderName == null,
        read = deliveryStatus == DeliveryStatus.READ,
        deliveryStatus = deliveryStatus,
        messageType = type,
        attachment = if (isDeleted) null else attachment,
        attachments = if (isDeleted) emptyList() else attachments,
        serverId = optString("id").takeIf { it.isNotBlank() },
        clientMessageId = optString("client_message_id").takeIf { it.isNotBlank() && it != "null" },
        topicId = optString("topic_id").takeIf { it.isNotBlank() && it != "null" },
        threadRootId = optString("thread_root_id").takeIf { it.isNotBlank() && it != "null" },
        replyToServerId = optString("reply_to").takeIf { it.isNotBlank() && it != "null" },
        edited = !isNull("edited_at") && optString("edited_at").isNotBlank(),
        deleted = isDeleted,
        pinned = pinned,
        reactions = reactions,
        createdAt = created,
        locationLatitude = locationRow?.takeUnless { it.isNull("latitude") }?.optDouble("latitude"),
        locationLongitude = locationRow?.takeUnless { it.isNull("longitude") }?.optDouble("longitude"),
        locationAccuracyMeters = locationRow?.takeUnless { it.isNull("accuracy_m") }?.optDouble("accuracy_m"),
        locationLabel = locationRow?.optString("label")?.takeUnless { it == "null" },
        stickerId = body?.removePrefix("pulse-sticker:")?.takeIf { type == "sticker" && it != body && runCatching { java.util.UUID.fromString(it) }.isSuccess },
        viewOnce = optBoolean("view_once", false),
        revision = optLong("revision", 1L),
        replyAuthorName = archivedSenderName,
        archivedSenderName = archivedSenderName,
        botInlineKeyboard = inlineKeyboard
    )
}
