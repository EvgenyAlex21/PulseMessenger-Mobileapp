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



/** Parsed advanced-search operators shared by the gateway and search API extension. */
internal data class ParsedSearchOperators(
    val terms: String,
    val author: String? = null,
    val afterDate: String? = null,
    val beforeDate: String? = null,
    val messageType: String? = null,
    val chat: String? = null
)

/** Subscription snapshot returned by the commerce subscription-management endpoint. */
data class CommerceSubscriptionUi(
    val id: String,
    val title: String,
    val status: String,
    val currentPeriodEnd: String?,
    val cancelAtPeriodEnd: Boolean,
    val canManage: Boolean
)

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
