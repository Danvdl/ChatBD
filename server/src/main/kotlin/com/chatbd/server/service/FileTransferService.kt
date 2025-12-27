package com.chatbd.server.service

import com.chatbd.common.model.*
import com.chatbd.server.database.FileOffers
import com.chatbd.server.database.FileTransfers
import kotlinx.datetime.Clock
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.slf4j.LoggerFactory
import java.io.File
import java.security.MessageDigest
import java.util.*

class FileTransferService(
    private val presenceService: PresenceService,
    private val storageDir: String = "uploads"
) {
    private val logger = LoggerFactory.getLogger(FileTransferService::class.java)
    
    init {
        File(storageDir).mkdirs()
    }
    
    /**
     * Create a file offer from a sender to a recipient (DM) or room.
     */
    fun createOffer(
        senderId: Long,
        recipientId: Long?,
        roomId: Long?,
        filename: String,
        sizeBytes: Long,
        sha256: String,
        mimeType: String?
    ): FileOffer {
        val offerId = UUID.randomUUID().toString()
        
        transaction {
            FileOffers.insert {
                it[FileOffers.offerId] = offerId
                it[FileOffers.senderId] = senderId
                it[FileOffers.recipientId] = recipientId
                it[FileOffers.roomId] = roomId
                it[FileOffers.filename] = filename
                it[FileOffers.sizeBytes] = sizeBytes
                it[FileOffers.sha256] = sha256
                it[FileOffers.mimeType] = mimeType
                it[FileOffers.createdAt] = Clock.System.now()
                it[FileOffers.status] = "PENDING"
            }
        }
        
        logger.info("Created file offer $offerId: $filename ($sizeBytes bytes) from user $senderId")
        
        return FileOffer(
            offerId = offerId,
            senderId = senderId,
            recipientId = recipientId,
            roomId = roomId,
            filename = filename,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            mimeType = mimeType
        )
    }
    
    /**
     * Accept a file offer and create a transfer.
     */
    fun acceptOffer(offerId: String, receiverId: Long): FileTransfer? {
        return transaction {
            val offerRow = FileOffers.select { FileOffers.offerId eq offerId }.singleOrNull()
                ?: return@transaction null
            
            // Verify receiver is the intended recipient
            val intendedRecipient = offerRow[FileOffers.recipientId]?.value
            if (intendedRecipient != null && intendedRecipient != receiverId) {
                logger.warn("User $receiverId tried to accept offer $offerId intended for $intendedRecipient")
                return@transaction null
            }
            
            // Update offer status
            FileOffers.update({ FileOffers.offerId eq offerId }) {
                it[status] = "ACCEPTED"
            }
            
            // Create transfer
            val transferId = UUID.randomUUID().toString()
            val storagePath = "$storageDir/$transferId"
            
            FileTransfers.insert {
                it[FileTransfers.transferId] = transferId
                it[FileTransfers.offerId] = offerRow[FileOffers.id]
                it[FileTransfers.senderId] = offerRow[FileOffers.senderId]
                it[FileTransfers.receiverId] = receiverId
                it[FileTransfers.filename] = offerRow[FileOffers.filename]
                it[FileTransfers.totalBytes] = offerRow[FileOffers.sizeBytes]
                it[FileTransfers.bytesTransferred] = 0
                it[FileTransfers.sha256] = offerRow[FileOffers.sha256]
                it[FileTransfers.status] = TransferStatus.PENDING.name
                it[FileTransfers.storagePath] = storagePath
                it[FileTransfers.createdAt] = Clock.System.now()
            }
            
            logger.info("Created transfer $transferId for offer $offerId")
            
            FileTransfer(
                transferId = transferId,
                offerId = offerId,
                senderId = offerRow[FileOffers.senderId].value,
                receiverId = receiverId,
                filename = offerRow[FileOffers.filename],
                totalBytes = offerRow[FileOffers.sizeBytes],
                bytesTransferred = 0,
                sha256 = offerRow[FileOffers.sha256],
                status = TransferStatus.PENDING
            )
        }
    }
    
    /**
     * Update transfer progress.
     */
    fun updateProgress(transferId: String, bytesTransferred: Long, status: TransferStatus): TransferProgress? {
        return transaction {
            val transferRow = FileTransfers.select { FileTransfers.transferId eq transferId }.singleOrNull()
                ?: return@transaction null
            
            FileTransfers.update({ FileTransfers.transferId eq transferId }) {
                it[FileTransfers.bytesTransferred] = bytesTransferred
                it[FileTransfers.status] = status.name
                if (status == TransferStatus.COMPLETED || status == TransferStatus.FAILED) {
                    it[completedAt] = Clock.System.now()
                }
            }
            
            TransferProgress(
                transferId = transferId,
                bytesTransferred = bytesTransferred,
                totalBytes = transferRow[FileTransfers.totalBytes],
                status = status
            )
        }
    }
    
    /**
     * Get transfer by ID.
     */
    fun getTransfer(transferId: String): FileTransfer? {
        return transaction {
            FileTransfers.select { FileTransfers.transferId eq transferId }
                .singleOrNull()
                ?.let { row ->
                    FileTransfer(
                        transferId = row[FileTransfers.transferId],
                        offerId = getOfferIdByPk(row[FileTransfers.offerId].value),
                        senderId = row[FileTransfers.senderId].value,
                        receiverId = row[FileTransfers.receiverId].value,
                        filename = row[FileTransfers.filename],
                        totalBytes = row[FileTransfers.totalBytes],
                        bytesTransferred = row[FileTransfers.bytesTransferred],
                        sha256 = row[FileTransfers.sha256],
                        status = TransferStatus.valueOf(row[FileTransfers.status])
                    )
                }
        }
    }
    
    private fun getOfferIdByPk(pk: Long): String {
        return transaction {
            FileOffers.select { FileOffers.id eq pk }
                .single()[FileOffers.offerId]
        }
    }
    
    /**
     * Get storage path for a transfer.
     */
    fun getStoragePath(transferId: String): String? {
        return transaction {
            FileTransfers.select { FileTransfers.transferId eq transferId }
                .singleOrNull()
                ?.get(FileTransfers.storagePath)
        }
    }
    
    /**
     * Cancel a transfer.
     */
    fun cancelTransfer(transferId: String, userId: Long): Boolean {
        return transaction {
            val transferRow = FileTransfers.select { FileTransfers.transferId eq transferId }.singleOrNull()
                ?: return@transaction false
            
            // Verify user is sender or receiver
            val senderId = transferRow[FileTransfers.senderId].value
            val receiverId = transferRow[FileTransfers.receiverId].value
            if (userId != senderId && userId != receiverId) {
                return@transaction false
            }
            
            FileTransfers.update({ FileTransfers.transferId eq transferId }) {
                it[status] = TransferStatus.CANCELLED.name
                it[completedAt] = Clock.System.now()
            }
            
            // Optionally delete the partial file
            val storagePath = transferRow[FileTransfers.storagePath]
            if (storagePath != null) {
                File(storagePath).delete()
            }
            
            true
        }
    }
    
    /**
     * Verify SHA-256 hash of a completed upload.
     */
    fun verifyHash(transferId: String): Boolean {
        val transfer = getTransfer(transferId) ?: return false
        val storagePath = getStoragePath(transferId) ?: return false
        val file = File(storagePath)
        
        if (!file.exists()) return false
        
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        
        val computedHash = digest.digest().joinToString("") { "%02x".format(it) }
        val matches = computedHash.equals(transfer.sha256, ignoreCase = true)
        
        if (!matches) {
            logger.warn("Hash mismatch for transfer $transferId: expected ${transfer.sha256}, got $computedHash")
        }
        
        return matches
    }
}
