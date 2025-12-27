package com.chatbd.common.model

import kotlinx.serialization.Serializable

/**
 * Represents a file transfer offer.
 */
@Serializable
data class FileOffer(
    val offerId: String,
    val senderId: Long,
    val senderUsername: String,
    val recipientId: Long? = null,
    val roomId: Long? = null,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val mimeType: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Represents an active file transfer.
 */
@Serializable
data class FileTransfer(
    val transferId: String,
    val offerId: String,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val status: TransferStatus = TransferStatus.PENDING,
    val bytesTransferred: Long = 0,
    val uploadUrl: String? = null,
    val downloadUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Status of a file transfer.
 */
@Serializable
enum class TransferStatus {
    PENDING,
    ACCEPTED,
    UPLOADING,
    READY,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED
}

/**
 * Progress update for file transfers.
 */
@Serializable
data class TransferProgress(
    val transferId: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val status: TransferStatus
) {
    val progressPercent: Float
        get() = if (totalBytes > 0) (bytesTransferred.toFloat() / totalBytes) * 100 else 0f
}
