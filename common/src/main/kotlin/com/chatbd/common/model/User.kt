package com.chatbd.common.model

import kotlinx.serialization.Serializable

/**
 * Represents a user in the system.
 */
@Serializable
data class User(
    val id: Long,
    val username: String,
    val displayName: String? = null,
    val status: UserStatus = UserStatus.OFFLINE,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * User status for presence tracking.
 */
@Serializable
enum class UserStatus {
    ONLINE,
    AWAY,
    OFFLINE
}

/**
 * Credentials for authentication.
 */
@Serializable
data class Credentials(
    val username: String,
    val password: String
)

/**
 * Session information returned after successful auth.
 */
@Serializable
data class Session(
    val token: String,
    val user: User,
    val expiresAt: Long
)
