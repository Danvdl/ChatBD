package com.chatbd.server.service

import com.chatbd.common.model.User
import com.chatbd.common.model.UserStatus
import com.chatbd.common.protocol.*
import com.chatbd.server.database.Users
import io.ktor.websocket.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages user presence (online/away/offline) and WebSocket connections.
 */
class PresenceService {
    private val logger = LoggerFactory.getLogger(PresenceService::class.java)
    
    // Active WebSocket sessions by userId
    private val sessions = ConcurrentHashMap<Long, MutableList<WebSocketSession>>()
    
    // Current user status cache
    private val userStatus = ConcurrentHashMap<Long, UserStatus>()
    
    // Lock for session list modifications
    private val sessionLock = Mutex()
    
    // Callback for broadcasting presence updates
    var onPresenceUpdate: (suspend (PresenceUpdatePayload) -> Unit)? = null
    
    /**
     * Register a user's WebSocket session.
     */
    suspend fun connect(userId: Long, session: WebSocketSession) {
        sessionLock.withLock {
            sessions.getOrPut(userId) { mutableListOf() }.add(session)
        }
        
        // Set online if first session
        if (sessions[userId]?.size == 1) {
            setStatus(userId, UserStatus.ONLINE)
        }
        
        logger.info("User $userId connected. Active sessions: ${sessions[userId]?.size}")
    }
    
    /**
     * Remove a user's WebSocket session.
     */
    suspend fun disconnect(userId: Long, session: WebSocketSession) {
        sessionLock.withLock {
            sessions[userId]?.remove(session)
            if (sessions[userId]?.isEmpty() == true) {
                sessions.remove(userId)
            }
        }
        
        // Set offline if no sessions remain
        if (!sessions.containsKey(userId)) {
            setStatus(userId, UserStatus.OFFLINE)
            userStatus.remove(userId)
            
            // Update last seen in database
            transaction {
                Users.update({ Users.id eq userId }) {
                    it[lastSeen] = Clock.System.now()
                }
            }
        }
        
        logger.info("User $userId disconnected. Remaining sessions: ${sessions[userId]?.size ?: 0}")
    }
    
    /**
     * Set a user's presence status.
     */
    suspend fun setStatus(userId: Long, status: UserStatus) {
        val previousStatus = userStatus[userId]
        if (previousStatus == status) return
        
        userStatus[userId] = status
        
        // Get username for the broadcast
        val username = transaction {
            Users.select { Users.id eq userId }
                .singleOrNull()
                ?.get(Users.username)
        } ?: return
        
        // Broadcast presence update to all connected users
        val update = PresenceUpdatePayload(
            userId = userId,
            username = username,
            status = status
        )
        
        onPresenceUpdate?.invoke(update)
        logger.info("User $userId ($username) status changed: $previousStatus -> $status")
    }
    
    /**
     * Get all sessions for a user.
     */
    fun getSessions(userId: Long): List<WebSocketSession> {
        return sessions[userId]?.toList() ?: emptyList()
    }
    
    /**
     * Check if user is online.
     */
    fun isOnline(userId: Long): Boolean {
        return sessions.containsKey(userId)
    }
    
    /**
     * Get current status of a user.
     */
    fun getStatus(userId: Long): UserStatus {
        return userStatus[userId] ?: UserStatus.OFFLINE
    }
    
    /**
     * Get snapshot of all online users with their status.
     */
    fun getPresenceSnapshot(): List<User> {
        return transaction {
            val onlineUserIds = userStatus.keys.toList()
            if (onlineUserIds.isEmpty()) return@transaction emptyList()
            
            Users.select { Users.id inList onlineUserIds }
                .map { row ->
                    User(
                        id = row[Users.id].value,
                        username = row[Users.username],
                        displayName = row[Users.displayName] ?: row[Users.username],
                        status = userStatus[row[Users.id].value] ?: UserStatus.OFFLINE,
                        createdAt = row[Users.createdAt]
                    )
                }
        }
    }
    
    /**
     * Get all connected user IDs.
     */
    fun getConnectedUserIds(): Set<Long> {
        return sessions.keys.toSet()
    }
    
    /**
     * Send a message to all sessions of a specific user.
     */
    suspend fun sendToUser(userId: Long, message: String) {
        sessions[userId]?.forEach { session ->
            try {
                session.send(Frame.Text(message))
            } catch (e: Exception) {
                logger.warn("Failed to send message to user $userId: ${e.message}")
            }
        }
    }
    
    /**
     * Broadcast a message to all connected users.
     */
    suspend fun broadcast(message: String, excludeUserId: Long? = null) {
        sessions.forEach { (userId, sessionList) ->
            if (userId != excludeUserId) {
                sessionList.forEach { session ->
                    try {
                        session.send(Frame.Text(message))
                    } catch (e: Exception) {
                        logger.warn("Failed to broadcast to user $userId: ${e.message}")
                    }
                }
            }
        }
    }
}
