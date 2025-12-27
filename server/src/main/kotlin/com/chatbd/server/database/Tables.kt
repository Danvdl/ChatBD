package com.chatbd.server.database

import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.kotlin.datetime.timestamp

/**
 * Users table - stores registered users.
 */
object Users : LongIdTable("users") {
    val username = varchar("username", 50).uniqueIndex()
    val passwordHash = varchar("password_hash", 255)
    val displayName = varchar("display_name", 100).nullable()
    val createdAt = timestamp("created_at")
    val lastSeen = timestamp("last_seen").nullable()
}

/**
 * Sessions table - tracks active user sessions.
 */
object Sessions : LongIdTable("sessions") {
    val userId = reference("user_id", Users)
    val token = varchar("token", 255).uniqueIndex()
    val createdAt = timestamp("created_at")
    val expiresAt = timestamp("expires_at")
}

/**
 * Messages table - stores all messages (DMs and room messages).
 */
object Messages : LongIdTable("messages") {
    val senderId = reference("sender_id", Users)
    val content = text("content")
    val timestamp = timestamp("timestamp")
    val messageType = varchar("message_type", 20) // DM, ROOM, SYSTEM, FILE_SHARE
    val recipientId = reference("recipient_id", Users).nullable() // For DMs
    val roomId = reference("room_id", Rooms).nullable() // For room messages
    val clientMessageId = varchar("client_message_id", 50).nullable()
}

/**
 * Rooms table - stores chat rooms.
 */
object Rooms : LongIdTable("rooms") {
    val name = varchar("name", 100)
    val description = text("description").nullable()
    val createdBy = reference("created_by", Users)
    val createdAt = timestamp("created_at")
}

/**
 * RoomMembers table - tracks room membership.
 */
object RoomMembers : LongIdTable("room_members") {
    val roomId = reference("room_id", Rooms)
    val userId = reference("user_id", Users)
    val joinedAt = timestamp("joined_at")
    val role = varchar("role", 20).default("MEMBER") // OWNER, ADMIN, MEMBER
    
    init {
        uniqueIndex(roomId, userId)
    }
}

/**
 * FileOffers table - tracks file transfer offers.
 */
object FileOffers : LongIdTable("file_offers") {
    val offerId = varchar("offer_id", 50).uniqueIndex()
    val senderId = reference("sender_id", Users)
    val recipientId = reference("recipient_id", Users).nullable() // For DM file shares
    val roomId = reference("room_id", Rooms).nullable() // For room file shares
    val filename = varchar("filename", 255)
    val sizeBytes = long("size_bytes")
    val sha256 = varchar("sha256", 64)
    val mimeType = varchar("mime_type", 100).nullable()
    val createdAt = timestamp("created_at")
    val status = varchar("status", 20) // PENDING, ACCEPTED, REJECTED, EXPIRED
}

/**
 * FileTransfers table - tracks active file transfers.
 */
object FileTransfers : LongIdTable("file_transfers") {
    val transferId = varchar("transfer_id", 50).uniqueIndex()
    val offerId = reference("offer_id", FileOffers)
    val senderId = reference("sender_id", Users)
    val receiverId = reference("receiver_id", Users)
    val filename = varchar("filename", 255)
    val totalBytes = long("total_bytes")
    val bytesTransferred = long("bytes_transferred").default(0)
    val sha256 = varchar("sha256", 64)
    val status = varchar("status", 20) // PENDING, UPLOADING, READY, DOWNLOADING, COMPLETED, FAILED, CANCELLED
    val storagePath = varchar("storage_path", 500).nullable()
    val createdAt = timestamp("created_at")
    val completedAt = timestamp("completed_at").nullable()
}
