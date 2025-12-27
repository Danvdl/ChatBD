package com.chatbd.server.service

import com.chatbd.common.model.User
import com.chatbd.common.model.UserStatus
import com.chatbd.server.database.Sessions
import com.chatbd.server.database.Users
import kotlinx.datetime.Clock
import kotlinx.datetime.toJavaInstant
import kotlinx.datetime.toKotlinInstant
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.kotlin.datetime.timestamp
import org.jetbrains.exposed.sql.transactions.transaction
import org.mindrot.jbcrypt.BCrypt
import java.time.Instant
import java.util.*
import kotlin.time.Duration.Companion.days

class AuthService {
    
    private val tokenExpiration = 30.days
    
    data class AuthResult(
        val success: Boolean,
        val token: String? = null,
        val user: User? = null,
        val error: String? = null
    )
    
    fun register(username: String, password: String, displayName: String?): AuthResult {
        return transaction {
            // Check if username exists
            val existing = Users.select { Users.username eq username }.singleOrNull()
            if (existing != null) {
                return@transaction AuthResult(false, error = "Username already taken")
            }
            
            // Validate inputs
            if (username.length < 3 || username.length > 50) {
                return@transaction AuthResult(false, error = "Username must be 3-50 characters")
            }
            if (password.length < 6) {
                return@transaction AuthResult(false, error = "Password must be at least 6 characters")
            }
            
            val now = Clock.System.now()
            val passwordHash = BCrypt.hashpw(password, BCrypt.gensalt())
            
            val userId = Users.insertAndGetId {
                it[Users.username] = username
                it[Users.passwordHash] = passwordHash
                it[Users.displayName] = displayName ?: username
                it[Users.createdAt] = now
            }
            
            val token = generateToken()
            val expiresAt = now + tokenExpiration
            
            Sessions.insert {
                it[Sessions.userId] = userId
                it[Sessions.token] = token
                it[Sessions.createdAt] = now
                it[Sessions.expiresAt] = expiresAt
            }
            
            val user = User(
                id = userId.value,
                username = username,
                displayName = displayName ?: username,
                status = UserStatus.ONLINE,
                createdAt = now
            )
            
            AuthResult(true, token = token, user = user)
        }
    }
    
    fun login(username: String, password: String): AuthResult {
        return transaction {
            val userRow = Users.select { Users.username eq username }.singleOrNull()
                ?: return@transaction AuthResult(false, error = "Invalid credentials")
            
            val passwordHash = userRow[Users.passwordHash]
            if (!BCrypt.checkpw(password, passwordHash)) {
                return@transaction AuthResult(false, error = "Invalid credentials")
            }
            
            val now = Clock.System.now()
            val token = generateToken()
            val expiresAt = now + tokenExpiration
            
            val userId = userRow[Users.id]
            
            // Delete old sessions for this user
            Sessions.deleteWhere { Sessions.userId eq userId }
            
            // Create new session
            Sessions.insert {
                it[Sessions.userId] = userId
                it[Sessions.token] = token
                it[Sessions.createdAt] = now
                it[Sessions.expiresAt] = expiresAt
            }
            
            // Update last seen
            Users.update({ Users.id eq userId }) {
                it[lastSeen] = now
            }
            
            val user = User(
                id = userId.value,
                username = userRow[Users.username],
                displayName = userRow[Users.displayName] ?: userRow[Users.username],
                status = UserStatus.ONLINE,
                createdAt = userRow[Users.createdAt]
            )
            
            AuthResult(true, token = token, user = user)
        }
    }
    
    fun validateToken(token: String): User? {
        return transaction {
            val sessionRow = Sessions.select { Sessions.token eq token }.singleOrNull()
                ?: return@transaction null
            
            val now = Clock.System.now()
            if (sessionRow[Sessions.expiresAt] < now) {
                Sessions.deleteWhere { Sessions.token eq token }
                return@transaction null
            }
            
            val userId = sessionRow[Sessions.userId]
            val userRow = Users.select { Users.id eq userId }.singleOrNull()
                ?: return@transaction null
            
            User(
                id = userRow[Users.id].value,
                username = userRow[Users.username],
                displayName = userRow[Users.displayName] ?: userRow[Users.username],
                status = UserStatus.ONLINE,
                createdAt = userRow[Users.createdAt]
            )
        }
    }
    
    fun logout(token: String) {
        transaction {
            Sessions.deleteWhere { Sessions.token eq token }
        }
    }
    
    private fun generateToken(): String {
        return UUID.randomUUID().toString() + "-" + UUID.randomUUID().toString()
    }
}
