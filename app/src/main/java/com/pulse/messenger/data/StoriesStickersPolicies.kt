package com.pulse.messenger.data

/** Pure policies shared by stories/stickers UI validation and deterministic tests. */
object StoryMediaPolicy {
    const val MAX_MEDIA_BYTES = 50L * 1024L * 1024L
    const val MAX_CAPTION_LENGTH = 1000
    const val MAX_OVERLAY_BYTES = 12_000
    const val MAX_STORY_LIFETIME_HOURS = 24L

    val supportedMimeTypes = setOf(
        "image/jpeg", "image/png", "image/webp", "image/gif",
        "video/mp4", "video/webm",
        "audio/mp4", "audio/aac", "audio/mpeg", "audio/ogg", "audio/wav", "audio/3gpp"
    )
    val audiences = setOf("public", "friends", "close_friends", "selected")

    fun validate(
        mimeType: String,
        byteCount: Long,
        audience: String,
        selectedUserCount: Int,
        captionLength: Int,
        overlayBytes: Int
    ): String? = when {
        mimeType !in supportedMimeTypes -> "Неподдерживаемый тип истории."
        byteCount <= 0L || byteCount > MAX_MEDIA_BYTES -> "Файл истории должен быть не более 50 МБ."
        audience !in audiences -> "Выберите корректную аудиторию."
        audience == "selected" && selectedUserCount <= 0 -> "Выберите хотя бы одного получателя."
        captionLength !in 0..MAX_CAPTION_LENGTH -> "Подпись слишком длинная."
        overlayBytes !in 0..MAX_OVERLAY_BYTES -> "Оформление истории слишком большое."
        else -> null
    }

    fun canView(
        audience: String,
        isAuthor: Boolean,
        isBlockedEitherWay: Boolean,
        isFriend: Boolean,
        isCloseFriend: Boolean,
        isSelectedRecipient: Boolean,
        isExcluded: Boolean
    ): Boolean {
        if (isAuthor) return true
        if (isBlockedEitherWay || isExcluded) return false
        return when (audience) {
            "public" -> true
            "friends" -> isFriend
            "close_friends" -> isCloseFriend
            "selected" -> isSelectedRecipient
            else -> false
        }
    }
}

object StickerAssetPolicy {
    const val MAX_FILE_BYTES = 5L * 1024L * 1024L
    const val MAX_DIMENSION = 2048
    const val MAX_STICKERS_PER_PACK = 120
    const val MAX_USER_PACKS = 30

    val supportedMimeTypes = setOf("image/webp", "image/png", "image/jpeg", "image/gif", "image/webm", "video/webm", "video/mp4")

    fun validate(mimeType: String, byteCount: Long, width: Int, height: Int, currentPackSize: Int): String? = when {
        mimeType !in supportedMimeTypes -> "Стикеры поддерживают PNG, WebP, GIF, WebM и MP4."
        byteCount <= 0L || byteCount > MAX_FILE_BYTES -> "Размер стикера не должен превышать 5 МБ."
        width !in 1..MAX_DIMENSION || height !in 1..MAX_DIMENSION -> "Размеры стикера должны быть от 1 до 2048 px."
        currentPackSize !in 0 until MAX_STICKERS_PER_PACK -> "В одном паке может быть не более 120 стикеров."
        else -> null
    }

    fun canSend(isPublic: Boolean, isApproved: Boolean): Boolean = isPublic && isApproved
}
