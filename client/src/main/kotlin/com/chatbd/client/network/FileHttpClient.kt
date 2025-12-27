package com.chatbd.client.network

import com.chatbd.common.model.TransferStatus
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * HTTP client for file uploads and downloads with resume support.
 */
class FileHttpClient(
    private val baseUrl: String = "http://localhost:8080"
) {
    private val logger = LoggerFactory.getLogger(FileHttpClient::class.java)
    
    private val client = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeout.INFINITE_TIMEOUT_MS
            socketTimeoutMillis = 60_000
        }
    }
    
    data class TransferProgress(
        val bytesTransferred: Long,
        val totalBytes: Long,
        val status: TransferStatus
    ) {
        val progressPercent: Float
            get() = if (totalBytes > 0) (bytesTransferred.toFloat() / totalBytes * 100) else 0f
    }
    
    /**
     * Upload a file with resume support.
     * 
     * @param transferId The transfer ID from the server
     * @param file The file to upload
     * @param onProgress Callback for progress updates
     * @return true if upload completed successfully
     */
    suspend fun uploadFile(
        transferId: String,
        file: File,
        onProgress: suspend (TransferProgress) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        
        if (!file.exists()) {
            logger.error("File not found: ${file.absolutePath}")
            return@withContext false
        }
        
        val totalBytes = file.length()
        var startByte = 0L
        
        // Check current progress on server
        try {
            val statusResponse = client.get("$baseUrl/files/$transferId/status")
            if (statusResponse.status == HttpStatusCode.OK) {
                val status = statusResponse.bodyAsText()
                // Parse bytesTransferred from response
                val match = Regex(""""bytesTransferred"\s*:\s*(\d+)""").find(status)
                if (match != null) {
                    startByte = match.groupValues[1].toLong()
                    logger.info("Resuming upload from byte $startByte")
                }
            }
        } catch (e: Exception) {
            logger.warn("Could not check upload status, starting from beginning")
        }
        
        onProgress(TransferProgress(startByte, totalBytes, TransferStatus.UPLOADING))
        
        try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(startByte)
                
                val response = client.post("$baseUrl/files/$transferId/upload") {
                    if (startByte > 0) {
                        header(HttpHeaders.ContentRange, "bytes $startByte-${totalBytes - 1}/$totalBytes")
                    }
                    header(HttpHeaders.ContentType, ContentType.Application.OctetStream)
                    
                    setBody(object : OutgoingContent.WriteChannelContent() {
                        override val contentLength: Long = totalBytes - startByte
                        
                        override suspend fun writeTo(channel: ByteWriteChannel) {
                            val buffer = ByteArray(8192)
                            var transferred = startByte
                            
                            while (transferred < totalBytes) {
                                val read = raf.read(buffer)
                                if (read <= 0) break
                                
                                channel.writeFully(buffer, 0, read)
                                transferred += read
                                
                                // Report progress every 100KB
                                if (transferred % (100 * 1024) < read) {
                                    onProgress(TransferProgress(transferred, totalBytes, TransferStatus.UPLOADING))
                                }
                            }
                        }
                    })
                }
                
                if (response.status == HttpStatusCode.OK) {
                    onProgress(TransferProgress(totalBytes, totalBytes, TransferStatus.COMPLETED))
                    logger.info("Upload completed for transfer $transferId")
                    return@withContext true
                } else {
                    logger.error("Upload failed: ${response.status}")
                    onProgress(TransferProgress(0, totalBytes, TransferStatus.FAILED))
                    return@withContext false
                }
            }
        } catch (e: Exception) {
            logger.error("Upload error", e)
            onProgress(TransferProgress(startByte, totalBytes, TransferStatus.FAILED))
            return@withContext false
        }
    }
    
    /**
     * Download a file with resume support.
     * 
     * @param transferId The transfer ID from the server
     * @param targetFile The file to save to
     * @param expectedHash Expected SHA-256 hash for verification
     * @param onProgress Callback for progress updates
     * @return true if download completed and verified successfully
     */
    suspend fun downloadFile(
        transferId: String,
        targetFile: File,
        expectedHash: String,
        totalBytes: Long,
        onProgress: suspend (TransferProgress) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        
        targetFile.parentFile?.mkdirs()
        
        // Check for partial download
        var startByte = 0L
        if (targetFile.exists()) {
            startByte = targetFile.length()
            logger.info("Resuming download from byte $startByte")
        }
        
        onProgress(TransferProgress(startByte, totalBytes, TransferStatus.DOWNLOADING))
        
        try {
            val response = client.get("$baseUrl/files/$transferId/download") {
                if (startByte > 0) {
                    header(HttpHeaders.Range, "bytes=$startByte-")
                }
            }
            
            if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.PartialContent) {
                logger.error("Download failed: ${response.status}")
                onProgress(TransferProgress(startByte, totalBytes, TransferStatus.FAILED))
                return@withContext false
            }
            
            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.seek(startByte)
                
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(8192)
                var transferred = startByte
                
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer)
                    if (read > 0) {
                        raf.write(buffer, 0, read)
                        transferred += read
                        
                        if (transferred % (100 * 1024) < read) {
                            onProgress(TransferProgress(transferred, totalBytes, TransferStatus.DOWNLOADING))
                        }
                    }
                }
                
                // Verify hash
                raf.seek(0)
                val digest = MessageDigest.getInstance("SHA-256")
                val verifyBuffer = ByteArray(8192)
                var read: Int
                while (raf.read(verifyBuffer).also { read = it } != -1) {
                    digest.update(verifyBuffer, 0, read)
                }
                
                val computedHash = digest.digest().joinToString("") { "%02x".format(it) }
                
                if (computedHash.equals(expectedHash, ignoreCase = true)) {
                    onProgress(TransferProgress(totalBytes, totalBytes, TransferStatus.COMPLETED))
                    logger.info("Download completed and verified for transfer $transferId")
                    return@withContext true
                } else {
                    logger.error("Hash mismatch: expected $expectedHash, got $computedHash")
                    onProgress(TransferProgress(transferred, totalBytes, TransferStatus.FAILED))
                    return@withContext false
                }
            }
        } catch (e: Exception) {
            logger.error("Download error", e)
            val currentSize = if (targetFile.exists()) targetFile.length() else 0L
            onProgress(TransferProgress(currentSize, totalBytes, TransferStatus.FAILED))
            return@withContext false
        }
    }
    
    /**
     * Compute SHA-256 hash of a file.
     */
    suspend fun computeFileHash(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    
    fun close() {
        client.close()
    }
}
