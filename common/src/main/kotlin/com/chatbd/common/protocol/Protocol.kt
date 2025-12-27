package com.chatbd.common.protocol

import com.chatbd.common.model.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Base envelope for all WebSocket messages.
 */
@Serializable
data class WsEnvelope(
    val type: String,
    val requestId: String,
    val payload: String // JSON-encoded payload
)

/**
 * JSON configuration for protocol serialization.
 */
val protocolJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
}

// ============================================
// Authentication Messages
// ============================================

@Serializable
data class AuthLoginPayload(
    val username: String,
    val password: String
)

@Serializable
data class AuthRegisterPayload(
    val username: String,
    val password: String,
    val displayName: String? = null
)

@Serializable
data class AuthOkPayload(
    val token: String,
    val user: User
)

@Serializable
data class AuthErrorPayload(
    val error: String
)

// ============================================
// Presence Messages
// ============================================

@Serializable
data class PresenceSetPayload(
    val status: UserStatus
)

@Serializable
data class PresenceSnapshotPayload(
    val users: List<User>
)

@Serializable
data class PresenceUpdatePayload(
    val userId: Long,
    val username: String,
    val status: UserStatus
)

// ============================================
// Direct Message Messages
// ============================================

@Serializable
data class DmSendPayload(
    val toUserId: Long,
    val text: String,
    val clientMessageId: String
)

@Serializable
data class DmDeliverPayload(
    val message: Message
)

@Serializable
data class DmHistoryRequestPayload(
    val withUserId: Long,
    val beforeId: Long? = null,
    val limit: Int = 50
)

@Serializable
data class DmHistoryPayload(
    val withUserId: Long,
    val messages: List<Message>
)

// ============================================
// Room Messages
// ============================================

@Serializable
data class RoomCreatePayload(
    val name: String,
    val description: String? = null
)

@Serializable
data class RoomCreatedPayload(
    val room: Room
)

@Serializable
data class RoomJoinPayload(
    val roomId: Long
)

@Serializable
data class RoomJoinedPayload(
    val room: Room,
    val members: List<RoomMember>
)

@Serializable
data class RoomLeavePayload(
    val roomId: Long
)

@Serializable
data class RoomListPayload(
    val rooms: List<Room>
)

@Serializable
data class RoomSendPayload(
    val roomId: Long,
    val text: String,
    val clientMessageId: String
)

@Serializable
data class RoomDeliverPayload(
    val message: Message
)

@Serializable
data class RoomHistoryRequestPayload(
    val roomId: Long,
    val beforeId: Long? = null,
    val limit: Int = 50
)

@Serializable
data class RoomHistoryPayload(
    val roomId: Long,
    val messages: List<Message>
)

@Serializable
data class RoomMemberUpdatePayload(
    val roomId: Long,
    val userId: Long,
    val username: String,
    val action: MemberAction
)

@Serializable
enum class MemberAction {
    JOINED,
    LEFT
}

// ============================================
// File Transfer Messages
// ============================================

@Serializable
data class FileOfferPayload(
    val toUserId: Long? = null,
    val roomId: Long? = null,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val mimeType: String? = null
)

@Serializable
data class FileOfferReceivedPayload(
    val offer: FileOffer
)

@Serializable
data class FileAcceptPayload(
    val offerId: String
)

@Serializable
data class FileReadyPayload(
    val transferId: String,
    val offerId: String,
    val uploadUrl: String,
    val downloadUrl: String
)

@Serializable
data class FileProgressPayload(
    val transferId: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val status: TransferStatus
)

@Serializable
data class FileCancelPayload(
    val transferId: String
)

// ============================================
// Error Messages
// ============================================

@Serializable
data class ErrorPayload(
    val code: String,
    val message: String,
    val requestId: String? = null
)
