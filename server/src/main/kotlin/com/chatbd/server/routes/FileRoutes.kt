package com.chatbd.server.routes

import com.chatbd.common.model.TransferStatus
import com.chatbd.server.service.FileTransferService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.File
import java.io.RandomAccessFile

private val logger = LoggerFactory.getLogger("FileRoutes")

fun Route.fileRoutes(fileTransferService: FileTransferService) {
    
    route("/files/{transferId}") {
        
        /**
         * Upload file with resume support.
         * Supports Content-Range header for partial uploads.
         */
        post("/upload") {
            val transferId = call.parameters["transferId"]
                ?: return@post call.respond(HttpStatusCode.BadRequest, "Missing transferId")
            
            val transfer = fileTransferService.getTransfer(transferId)
                ?: return@post call.respond(HttpStatusCode.NotFound, "Transfer not found")
            
            val storagePath = fileTransferService.getStoragePath(transferId)
                ?: return@post call.respond(HttpStatusCode.InternalServerError, "Storage path not configured")
            
            val file = File(storagePath)
            file.parentFile?.mkdirs()
            
            // Parse Content-Range header if present (for resume)
            val contentRange = call.request.header(HttpHeaders.ContentRange)
            var startByte = 0L
            
            if (contentRange != null) {
                // Format: bytes start-end/total
                val match = Regex("""bytes (\d+)-(\d+)/(\d+)""").find(contentRange)
                if (match != null) {
                    startByte = match.groupValues[1].toLong()
                }
            }
            
            // Update status to uploading
            fileTransferService.updateProgress(transferId, startByte, TransferStatus.UPLOADING)
            
            try {
                withContext(Dispatchers.IO) {
                    RandomAccessFile(file, "rw").use { raf ->
                        raf.seek(startByte)
                        
                        val channel = call.receiveChannel()
                        val buffer = ByteArray(8192)
                        var totalWritten = startByte
                        
                        while (!channel.isClosedForRead) {
                            val read = channel.readAvailable(buffer)
                            if (read > 0) {
                                raf.write(buffer, 0, read)
                                totalWritten += read
                                
                                // Update progress periodically (every 100KB)
                                if (totalWritten % (100 * 1024) < read) {
                                    fileTransferService.updateProgress(transferId, totalWritten, TransferStatus.UPLOADING)
                                }
                            }
                        }
                        
                        // Final progress update
                        if (totalWritten >= transfer.totalBytes) {
                            // Verify hash
                            if (fileTransferService.verifyHash(transferId)) {
                                fileTransferService.updateProgress(transferId, totalWritten, TransferStatus.READY)
                                logger.info("Upload completed and verified for transfer $transferId")
                            } else {
                                fileTransferService.updateProgress(transferId, totalWritten, TransferStatus.FAILED)
                                logger.error("Hash verification failed for transfer $transferId")
                            }
                        } else {
                            fileTransferService.updateProgress(transferId, totalWritten, TransferStatus.UPLOADING)
                        }
                    }
                }
                
                call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
            } catch (e: Exception) {
                logger.error("Upload failed for transfer $transferId", e)
                fileTransferService.updateProgress(transferId, file.length(), TransferStatus.FAILED)
                call.respond(HttpStatusCode.InternalServerError, "Upload failed: ${e.message}")
            }
        }
        
        /**
         * Download file with resume support.
         * Supports Range header for partial downloads.
         */
        get("/download") {
            val transferId = call.parameters["transferId"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, "Missing transferId")
            
            val transfer = fileTransferService.getTransfer(transferId)
                ?: return@get call.respond(HttpStatusCode.NotFound, "Transfer not found")
            
            if (transfer.status != TransferStatus.READY && transfer.status != TransferStatus.DOWNLOADING) {
                return@get call.respond(HttpStatusCode.PreconditionFailed, "File not ready for download")
            }
            
            val storagePath = fileTransferService.getStoragePath(transferId)
                ?: return@get call.respond(HttpStatusCode.InternalServerError, "Storage path not configured")
            
            val file = File(storagePath)
            if (!file.exists()) {
                return@get call.respond(HttpStatusCode.NotFound, "File not found")
            }
            
            val fileLength = file.length()
            
            // Parse Range header if present
            val rangeHeader = call.request.header(HttpHeaders.Range)
            var startByte = 0L
            var endByte = fileLength - 1
            
            if (rangeHeader != null) {
                // Format: bytes=start-end or bytes=start-
                val match = Regex("""bytes=(\d+)-(\d*)""").find(rangeHeader)
                if (match != null) {
                    startByte = match.groupValues[1].toLong()
                    if (match.groupValues[2].isNotEmpty()) {
                        endByte = match.groupValues[2].toLong()
                    }
                }
            }
            
            val contentLength = endByte - startByte + 1
            
            // Update status
            fileTransferService.updateProgress(transferId, 0, TransferStatus.DOWNLOADING)
            
            try {
                call.response.header(HttpHeaders.AcceptRanges, "bytes")
                call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"${transfer.filename}\"")
                
                if (startByte > 0 || endByte < fileLength - 1) {
                    call.response.status(HttpStatusCode.PartialContent)
                    call.response.header(HttpHeaders.ContentRange, "bytes $startByte-$endByte/$fileLength")
                }
                
                call.respondOutputStream(
                    contentType = ContentType.Application.OctetStream,
                    contentLength = contentLength
                ) {
                    withContext(Dispatchers.IO) {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(startByte)
                            
                            val buffer = ByteArray(8192)
                            var remaining = contentLength
                            var totalRead = startByte
                            
                            while (remaining > 0) {
                                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                                val read = raf.read(buffer, 0, toRead)
                                if (read <= 0) break
                                
                                write(buffer, 0, read)
                                remaining -= read
                                totalRead += read
                                
                                // Update progress periodically
                                if (totalRead % (100 * 1024) < read) {
                                    fileTransferService.updateProgress(transferId, totalRead, TransferStatus.DOWNLOADING)
                                }
                            }
                        }
                    }
                }
                
                // Mark as completed
                fileTransferService.updateProgress(transferId, fileLength, TransferStatus.COMPLETED)
                logger.info("Download completed for transfer $transferId")
                
            } catch (e: Exception) {
                logger.error("Download failed for transfer $transferId", e)
                // Don't mark as failed - client might resume
            }
        }
        
        /**
         * Get transfer status/progress.
         */
        get("/status") {
            val transferId = call.parameters["transferId"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, "Missing transferId")
            
            val transfer = fileTransferService.getTransfer(transferId)
                ?: return@get call.respond(HttpStatusCode.NotFound, "Transfer not found")
            
            call.respond(mapOf(
                "transferId" to transfer.transferId,
                "status" to transfer.status.name,
                "bytesTransferred" to transfer.bytesTransferred,
                "totalBytes" to transfer.totalBytes,
                "filename" to transfer.filename
            ))
        }
    }
}
