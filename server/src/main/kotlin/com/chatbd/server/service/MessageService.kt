package com.chatbd.server.service

import com.chatbd.common.model.*
import com.chatbd.server.database.Messages
import com.chatbd.server.database.RoomMembers
import com.chatbd.server.database.Rooms
import com.chatbd.server.database.Users
import kotlinx.datetime.Clock
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.slf4j.LoggerFactory

class MessageService(private val presenceService: PresenceService) {
    private val logger = LoggerFactory.getLogger(MessageService::class.java)
    
    // ============================================
    // Direct Messages
    // ============================================
    
    fun sendDirectMessage(senderId: Long, recipientId: Long, text: String, clientMessageId: String?): Message? {
        return transaction {
            val now = Clock.System.now()
            
            // Verify both users exist
            val senderExists = Users.select { Users.id eq senderId }.count() > 0
            val recipientExists = Users.select { Users.id eq recipientId }.count() > 0
            
            if (!senderExists || !recipientExists) {
                logger.warn("DM failed: sender=$senderId exists=$senderExists, recipient=$recipientId exists=$recipientExists")
                return@transaction null
            }
            
            val messageId = Messages.insertAndGetId {
                it[Messages.senderId] = senderId
                it[Messages.content] = text
                it[Messages.timestamp] = now
                it[Messages.messageType] = MessageType.DM.name
                it[Messages.recipientId] = recipientId
                it[Messages.clientMessageId] = clientMessageId
            }
            
            Message(
                id = messageId.value,
                senderId = senderId,
                content = text,
                timestamp = now,
                type = MessageType.DM,
                recipientId = recipientId,
                roomId = null
            )
        }
    }
    
    fun getDmHistory(userId: Long, withUserId: Long, beforeId: Long?, limit: Int): List<Message> {
        return transaction {
            val query = Messages.select {
                (Messages.messageType eq MessageType.DM.name) and
                (((Messages.senderId eq userId) and (Messages.recipientId eq withUserId)) or
                 ((Messages.senderId eq withUserId) and (Messages.recipientId eq userId)))
            }
            
            if (beforeId != null) {
                query.andWhere { Messages.id less beforeId }
            }
            
            query.orderBy(Messages.timestamp, SortOrder.DESC)
                .limit(limit)
                .map { row ->
                    Message(
                        id = row[Messages.id].value,
                        senderId = row[Messages.senderId].value,
                        content = row[Messages.content],
                        timestamp = row[Messages.timestamp],
                        type = MessageType.valueOf(row[Messages.messageType]),
                        recipientId = row[Messages.recipientId]?.value,
                        roomId = null
                    )
                }
                .reversed() // Return in chronological order
        }
    }
    
    // ============================================
    // Room Messages
    // ============================================
    
    fun createRoom(name: String, description: String?, creatorId: Long): Room? {
        return transaction {
            val now = Clock.System.now()
            
            val roomId = Rooms.insertAndGetId {
                it[Rooms.name] = name
                it[Rooms.description] = description
                it[Rooms.createdBy] = creatorId
                it[Rooms.createdAt] = now
            }
            
            // Add creator as owner
            RoomMembers.insert {
                it[RoomMembers.roomId] = roomId
                it[RoomMembers.userId] = creatorId
                it[RoomMembers.joinedAt] = now
                it[RoomMembers.role] = "OWNER"
            }
            
            Room(
                id = roomId.value,
                name = name,
                description = description,
                createdBy = creatorId,
                createdAt = now,
                memberCount = 1
            )
        }
    }
    
    fun joinRoom(roomId: Long, userId: Long): Boolean {
        return transaction {
            // Check if room exists
            val roomExists = Rooms.select { Rooms.id eq roomId }.count() > 0
            if (!roomExists) return@transaction false
            
            // Check if already a member
            val alreadyMember = RoomMembers.select { 
                (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq userId) 
            }.count() > 0
            
            if (alreadyMember) return@transaction true
            
            RoomMembers.insert {
                it[RoomMembers.roomId] = roomId
                it[RoomMembers.userId] = userId
                it[RoomMembers.joinedAt] = Clock.System.now()
                it[RoomMembers.role] = "MEMBER"
            }
            true
        }
    }
    
    fun leaveRoom(roomId: Long, userId: Long): Boolean {
        return transaction {
            val deleted = RoomMembers.deleteWhere {
                (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq userId)
            }
            deleted > 0
        }
    }
    
    fun isRoomMember(roomId: Long, userId: Long): Boolean {
        return transaction {
            RoomMembers.select {
                (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq userId)
            }.count() > 0
        }
    }
    
    fun sendRoomMessage(senderId: Long, roomId: Long, text: String, clientMessageId: String?): Message? {
        return transaction {
            // Verify sender is a member
            if (!isRoomMember(roomId, senderId)) {
                logger.warn("Room message failed: user $senderId is not a member of room $roomId")
                return@transaction null
            }
            
            val now = Clock.System.now()
            
            val messageId = Messages.insertAndGetId {
                it[Messages.senderId] = senderId
                it[Messages.content] = text
                it[Messages.timestamp] = now
                it[Messages.messageType] = MessageType.ROOM.name
                it[Messages.roomId] = roomId
                it[Messages.clientMessageId] = clientMessageId
            }
            
            Message(
                id = messageId.value,
                senderId = senderId,
                content = text,
                timestamp = now,
                type = MessageType.ROOM,
                recipientId = null,
                roomId = roomId
            )
        }
    }
    
    fun getRoomHistory(roomId: Long, beforeId: Long?, limit: Int): List<Message> {
        return transaction {
            val query = Messages.select {
                (Messages.roomId eq roomId) and (Messages.messageType eq MessageType.ROOM.name)
            }
            
            if (beforeId != null) {
                query.andWhere { Messages.id less beforeId }
            }
            
            query.orderBy(Messages.timestamp, SortOrder.DESC)
                .limit(limit)
                .map { row ->
                    Message(
                        id = row[Messages.id].value,
                        senderId = row[Messages.senderId].value,
                        content = row[Messages.content],
                        timestamp = row[Messages.timestamp],
                        type = MessageType.ROOM,
                        recipientId = null,
                        roomId = row[Messages.roomId]?.value
                    )
                }
                .reversed()
        }
    }
    
    fun getRoom(roomId: Long): Room? {
        return transaction {
            Rooms.select { Rooms.id eq roomId }
                .singleOrNull()
                ?.let { row ->
                    val memberCount = RoomMembers.select { RoomMembers.roomId eq roomId }.count()
                    Room(
                        id = row[Rooms.id].value,
                        name = row[Rooms.name],
                        description = row[Rooms.description],
                        createdBy = row[Rooms.createdBy].value,
                        createdAt = row[Rooms.createdAt],
                        memberCount = memberCount.toInt()
                    )
                }
        }
    }
    
    fun getRoomMembers(roomId: Long): List<RoomMember> {
        return transaction {
            (RoomMembers innerJoin Users)
                .select { RoomMembers.roomId eq roomId }
                .map { row ->
                    RoomMember(
                        roomId = roomId,
                        userId = row[RoomMembers.userId].value,
                        username = row[Users.username],
                        joinedAt = row[RoomMembers.joinedAt],
                        role = row[RoomMembers.role]
                    )
                }
        }
    }
    
    fun getUserRooms(userId: Long): List<Room> {
        return transaction {
            (RoomMembers innerJoin Rooms)
                .select { RoomMembers.userId eq userId }
                .map { row ->
                    val roomId = row[Rooms.id].value
                    val memberCount = RoomMembers.select { RoomMembers.roomId eq roomId }.count()
                    Room(
                        id = roomId,
                        name = row[Rooms.name],
                        description = row[Rooms.description],
                        createdBy = row[Rooms.createdBy].value,
                        createdAt = row[Rooms.createdAt],
                        memberCount = memberCount.toInt()
                    )
                }
        }
    }
    
    fun listAllRooms(): List<Room> {
        return transaction {
            Rooms.selectAll()
                .map { row ->
                    val roomId = row[Rooms.id].value
                    val memberCount = RoomMembers.select { RoomMembers.roomId eq roomId }.count()
                    Room(
                        id = roomId,
                        name = row[Rooms.name],
                        description = row[Rooms.description],
                        createdBy = row[Rooms.createdBy].value,
                        createdAt = row[Rooms.createdAt],
                        memberCount = memberCount.toInt()
                    )
                }
        }
    }
    
    /**
     * Get all member user IDs for a room (for broadcasting messages).
     */
    fun getRoomMemberIds(roomId: Long): List<Long> {
        return transaction {
            RoomMembers.select { RoomMembers.roomId eq roomId }
                .map { it[RoomMembers.userId].value }
        }
    }
}
