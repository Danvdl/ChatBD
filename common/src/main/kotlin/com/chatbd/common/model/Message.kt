package com.chatbd.common.model

import kotlinx.serialization.Serializable

/**
 * Represents a chat message (DM or room message).
 */
@Serializable
data class Message(
    val id: Long = 0,
    val senderId: Long,
    val senderUsername: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val type: MessageType = MessageType.TEXT,
    // For DMs
    val recipientId: Long? = null,
    // For room messages
    val roomId: Long? = null,
    // Client-generated ID for deduplication
    val clientMessageId: String? = null
)

/**
 * Type of message content.
 */
@Serializable
enum class MessageType {
    TEXT,
    FILE,
    SYSTEM
}

/**
 * Represents a chat room.
 */
@Serializable
data class Room(
    val id: Long = 0,
    val name: String,
    val description: String? = null,
    val creatorId: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val memberCount: Int = 0
)

/**
 * Room membership information.
 */
@Serializable
data class RoomMember(
    val roomId: Long,
    val userId: Long,
    val username: String,
    val joinedAt: Long = System.currentTimeMillis()
)
