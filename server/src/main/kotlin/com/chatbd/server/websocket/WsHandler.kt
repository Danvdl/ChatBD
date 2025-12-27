package com.chatbd.server.websocket

import com.chatbd.common.model.User
import com.chatbd.common.model.UserStatus
import com.chatbd.common.protocol.*
import com.chatbd.server.service.*
import io.ktor.websocket.*
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory
import java.util.*

/**
 * Handles WebSocket message routing and processing.
 */
class WsHandler(
    private val authService: AuthService,
    private val presenceService: PresenceService,
    private val messageService: MessageService,
    private val fileTransferService: FileTransferService
) {
    private val logger = LoggerFactory.getLogger(WsHandler::class.java)
    
    // Map session to authenticated user
    private val sessionUsers = mutableMapOf<WebSocketSession, User>()
    
    init {
        // Setup presence broadcast callback
        presenceService.onPresenceUpdate = { update ->
            broadcastPresenceUpdate(update)
        }
    }
    
    /**
     * Handle incoming WebSocket session.
     */
    suspend fun handleSession(session: WebSocketSession) {
        try {
            for (frame in session.incoming) {
                when (frame) {
                    is Frame.Text -> {
                        val text = frame.readText()
                        handleMessage(session, text)
                    }
                    is Frame.Close -> break
                    else -> {}
                }
            }
        } catch (e: ClosedReceiveChannelException) {
            logger.info("WebSocket closed: ${e.message}")
        } catch (e: Exception) {
            logger.error("WebSocket error", e)
        } finally {
            handleDisconnect(session)
        }
    }
    
    private suspend fun handleMessage(session: WebSocketSession, text: String) {
        try {
            val envelope = protocolJson.decodeFromString<WsEnvelope>(text)
            
            when (envelope.type) {
                // Auth
                "AUTH_LOGIN" -> handleAuthLogin(session, envelope)
                "AUTH_REGISTER" -> handleAuthRegister(session, envelope)
                "AUTH_LOGOUT" -> handleAuthLogout(session, envelope)
                
                // Presence
                "PRESENCE_SET" -> handlePresenceSet(session, envelope)
                "PRESENCE_SNAPSHOT" -> handlePresenceSnapshot(session, envelope)
                
                // DM
                "DM_SEND" -> handleDmSend(session, envelope)
                "DM_HISTORY" -> handleDmHistory(session, envelope)
                
                // Room
                "ROOM_CREATE" -> handleRoomCreate(session, envelope)
                "ROOM_JOIN" -> handleRoomJoin(session, envelope)
                "ROOM_LEAVE" -> handleRoomLeave(session, envelope)
                "ROOM_LIST" -> handleRoomList(session, envelope)
                "ROOM_SEND" -> handleRoomSend(session, envelope)
                "ROOM_HISTORY" -> handleRoomHistory(session, envelope)
                
                // File Transfer
                "FILE_OFFER" -> handleFileOffer(session, envelope)
                "FILE_ACCEPT" -> handleFileAccept(session, envelope)
                "FILE_CANCEL" -> handleFileCancel(session, envelope)
                
                else -> {
                    sendError(session, envelope.requestId, "UNKNOWN_TYPE", "Unknown message type: ${envelope.type}")
                }
            }
        } catch (e: Exception) {
            logger.error("Error handling message: $text", e)
            sendError(session, "", "PARSE_ERROR", "Failed to parse message: ${e.message}")
        }
    }
    
    private suspend fun handleDisconnect(session: WebSocketSession) {
        val user = sessionUsers.remove(session)
        if (user != null) {
            presenceService.disconnect(user.id, session)
            logger.info("User ${user.username} disconnected")
        }
    }
    
    // ============================================
    // Auth Handlers
    // ============================================
    
    private suspend fun handleAuthLogin(session: WebSocketSession, envelope: WsEnvelope) {
        val payload = protocolJson.decodeFromString<AuthLoginPayload>(envelope.payload)
        val result = authService.login(payload.username, payload.password)
        
        if (result.success && result.user != null && result.token != null) {
            sessionUsers[session] = result.user
            presenceService.connect(result.user.id, session)
            
            sendResponse(session, envelope.requestId, "AUTH_OK", AuthOkPayload(result.token, result.user))
            logger.info("User ${result.user.username} logged in")
        } else {
            sendResponse(session, envelope.requestId, "AUTH_ERROR", AuthErrorPayload(result.error ?: "Login failed"))
        }
    }
    
    private suspend fun handleAuthRegister(session: WebSocketSession, envelope: WsEnvelope) {
        val payload = protocolJson.decodeFromString<AuthRegisterPayload>(envelope.payload)
        val result = authService.register(payload.username, payload.password, payload.displayName)
        
        if (result.success && result.user != null && result.token != null) {
            sessionUsers[session] = result.user
            presenceService.connect(result.user.id, session)
            
            sendResponse(session, envelope.requestId, "AUTH_OK", AuthOkPayload(result.token, result.user))
            logger.info("User ${result.user.username} registered")
        } else {
            sendResponse(session, envelope.requestId, "AUTH_ERROR", AuthErrorPayload(result.error ?: "Registration failed"))
        }
    }
    
    private suspend fun handleAuthLogout(session: WebSocketSession, envelope: WsEnvelope) {
        val user = sessionUsers[session] ?: return
        sessionUsers.remove(session)
        presenceService.disconnect(user.id, session)
        sendResponse(session, envelope.requestId, "AUTH_OK", mapOf("success" to true))
    }
    
    // ============================================
    // Presence Handlers
    // ============================================
    
    private suspend fun handlePresenceSet(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<PresenceSetPayload>(envelope.payload)
        presenceService.setStatus(user.id, payload.status)
        sendResponse(session, envelope.requestId, "PRESENCE_OK", mapOf("status" to payload.status))
    }
    
    private suspend fun handlePresenceSnapshot(session: WebSocketSession, envelope: WsEnvelope) {
        requireAuth(session, envelope) ?: return
        val snapshot = presenceService.getPresenceSnapshot()
        sendResponse(session, envelope.requestId, "PRESENCE_SNAPSHOT", PresenceSnapshotPayload(snapshot))
    }
    
    private suspend fun broadcastPresenceUpdate(update: PresenceUpdatePayload) {
        val message = createEnvelope("PRESENCE_UPDATE", UUID.randomUUID().toString(), update)
        presenceService.broadcast(message)
    }
    
    // ============================================
    // DM Handlers
    // ============================================
    
    private suspend fun handleDmSend(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<DmSendPayload>(envelope.payload)
        
        val message = messageService.sendDirectMessage(
            senderId = user.id,
            recipientId = payload.toUserId,
            text = payload.text,
            clientMessageId = payload.clientMessageId
        )
        
        if (message != null) {
            // Send to sender (confirmation)
            sendResponse(session, envelope.requestId, "DM_DELIVER", DmDeliverPayload(message))
            
            // Send to recipient if online
            val deliverMsg = createEnvelope("DM_DELIVER", UUID.randomUUID().toString(), DmDeliverPayload(message))
            presenceService.sendToUser(payload.toUserId, deliverMsg)
        } else {
            sendError(session, envelope.requestId, "DM_FAILED", "Failed to send message")
        }
    }
    
    private suspend fun handleDmHistory(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<DmHistoryRequestPayload>(envelope.payload)
        
        val messages = messageService.getDmHistory(
            userId = user.id,
            withUserId = payload.withUserId,
            beforeId = payload.beforeId,
            limit = payload.limit
        )
        
        sendResponse(session, envelope.requestId, "DM_HISTORY", DmHistoryPayload(payload.withUserId, messages))
    }
    
    // ============================================
    // Room Handlers
    // ============================================
    
    private suspend fun handleRoomCreate(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<RoomCreatePayload>(envelope.payload)
        
        val room = messageService.createRoom(payload.name, payload.description, user.id)
        if (room != null) {
            sendResponse(session, envelope.requestId, "ROOM_CREATED", RoomCreatedPayload(room))
        } else {
            sendError(session, envelope.requestId, "ROOM_CREATE_FAILED", "Failed to create room")
        }
    }
    
    private suspend fun handleRoomJoin(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<RoomJoinPayload>(envelope.payload)
        
        val success = messageService.joinRoom(payload.roomId, user.id)
        if (success) {
            val room = messageService.getRoom(payload.roomId)
            val members = messageService.getRoomMembers(payload.roomId)
            
            if (room != null) {
                sendResponse(session, envelope.requestId, "ROOM_JOINED", RoomJoinedPayload(room, members))
                
                // Notify other room members
                val update = RoomMemberUpdatePayload(payload.roomId, user.id, user.username, MemberAction.JOINED)
                broadcastToRoom(payload.roomId, "ROOM_MEMBER_UPDATE", update, excludeUserId = user.id)
            }
        } else {
            sendError(session, envelope.requestId, "ROOM_JOIN_FAILED", "Failed to join room")
        }
    }
    
    private suspend fun handleRoomLeave(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<RoomLeavePayload>(envelope.payload)
        
        val success = messageService.leaveRoom(payload.roomId, user.id)
        if (success) {
            sendResponse(session, envelope.requestId, "ROOM_LEFT", mapOf("roomId" to payload.roomId))
            
            // Notify other room members
            val update = RoomMemberUpdatePayload(payload.roomId, user.id, user.username, MemberAction.LEFT)
            broadcastToRoom(payload.roomId, "ROOM_MEMBER_UPDATE", update)
        }
    }
    
    private suspend fun handleRoomList(session: WebSocketSession, envelope: WsEnvelope) {
        requireAuth(session, envelope) ?: return
        val rooms = messageService.listAllRooms()
        sendResponse(session, envelope.requestId, "ROOM_LIST", RoomListPayload(rooms))
    }
    
    private suspend fun handleRoomSend(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<RoomSendPayload>(envelope.payload)
        
        val message = messageService.sendRoomMessage(
            senderId = user.id,
            roomId = payload.roomId,
            text = payload.text,
            clientMessageId = payload.clientMessageId
        )
        
        if (message != null) {
            // Broadcast to all room members
            broadcastToRoom(payload.roomId, "ROOM_DELIVER", RoomDeliverPayload(message))
        } else {
            sendError(session, envelope.requestId, "ROOM_SEND_FAILED", "Failed to send message")
        }
    }
    
    private suspend fun handleRoomHistory(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<RoomHistoryRequestPayload>(envelope.payload)
        
        // Verify user is a member
        if (!messageService.isRoomMember(payload.roomId, user.id)) {
            sendError(session, envelope.requestId, "NOT_MEMBER", "You are not a member of this room")
            return
        }
        
        val messages = messageService.getRoomHistory(payload.roomId, payload.beforeId, payload.limit)
        sendResponse(session, envelope.requestId, "ROOM_HISTORY", RoomHistoryPayload(payload.roomId, messages))
    }
    
    private suspend inline fun <reified T> broadcastToRoom(roomId: Long, type: String, payload: T, excludeUserId: Long? = null) {
        val memberIds = messageService.getRoomMemberIds(roomId)
        val message = createEnvelope(type, UUID.randomUUID().toString(), payload)
        
        memberIds.filter { it != excludeUserId }.forEach { memberId ->
            presenceService.sendToUser(memberId, message)
        }
    }
    
    // ============================================
    // File Transfer Handlers
    // ============================================
    
    private suspend fun handleFileOffer(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<FileOfferPayload>(envelope.payload)
        
        val offer = fileTransferService.createOffer(
            senderId = user.id,
            recipientId = payload.toUserId,
            roomId = payload.roomId,
            filename = payload.filename,
            sizeBytes = payload.sizeBytes,
            sha256 = payload.sha256,
            mimeType = payload.mimeType
        )
        
        // Send offer to recipient(s)
        val offerReceived = FileOfferReceivedPayload(offer)
        val offerMessage = createEnvelope("FILE_OFFER_RECEIVED", UUID.randomUUID().toString(), offerReceived)
        
        if (payload.toUserId != null) {
            // DM file offer
            presenceService.sendToUser(payload.toUserId, offerMessage)
        } else if (payload.roomId != null) {
            // Room file offer - send to all room members except sender
            val memberIds = messageService.getRoomMemberIds(payload.roomId)
            memberIds.filter { it != user.id }.forEach { memberId ->
                presenceService.sendToUser(memberId, offerMessage)
            }
        }
        
        sendResponse(session, envelope.requestId, "FILE_OFFER_SENT", mapOf("offerId" to offer.offerId))
    }
    
    private suspend fun handleFileAccept(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<FileAcceptPayload>(envelope.payload)
        
        val transfer = fileTransferService.acceptOffer(payload.offerId, user.id)
        if (transfer != null) {
            val ready = FileReadyPayload(
                transferId = transfer.transferId,
                offerId = transfer.offerId,
                uploadUrl = "/files/${transfer.transferId}/upload",
                downloadUrl = "/files/${transfer.transferId}/download"
            )
            
            // Notify both sender and receiver
            val readyMessage = createEnvelope("FILE_READY", UUID.randomUUID().toString(), ready)
            presenceService.sendToUser(transfer.senderId, readyMessage)
            session.send(Frame.Text(readyMessage))
        } else {
            sendError(session, envelope.requestId, "FILE_ACCEPT_FAILED", "Failed to accept file offer")
        }
    }
    
    private suspend fun handleFileCancel(session: WebSocketSession, envelope: WsEnvelope) {
        val user = requireAuth(session, envelope) ?: return
        val payload = protocolJson.decodeFromString<FileCancelPayload>(envelope.payload)
        
        val success = fileTransferService.cancelTransfer(payload.transferId, user.id)
        if (success) {
            sendResponse(session, envelope.requestId, "FILE_CANCELLED", mapOf("transferId" to payload.transferId))
            
            // Notify the other party
            val transfer = fileTransferService.getTransfer(payload.transferId)
            if (transfer != null) {
                val otherId = if (transfer.senderId == user.id) transfer.receiverId else transfer.senderId
                val cancelMessage = createEnvelope("FILE_CANCELLED", UUID.randomUUID().toString(), 
                    mapOf("transferId" to payload.transferId))
                presenceService.sendToUser(otherId, cancelMessage)
            }
        }
    }
    
    // ============================================
    // Helpers
    // ============================================
    
    private suspend fun requireAuth(session: WebSocketSession, envelope: WsEnvelope): User? {
        val user = sessionUsers[session]
        if (user == null) {
            sendError(session, envelope.requestId, "NOT_AUTHENTICATED", "Please login first")
        }
        return user
    }
    
    private suspend inline fun <reified T> sendResponse(session: WebSocketSession, requestId: String, type: String, payload: T) {
        val message = createEnvelope(type, requestId, payload)
        session.send(Frame.Text(message))
    }
    
    private suspend fun sendError(session: WebSocketSession, requestId: String, code: String, message: String) {
        val payload = ErrorPayload(code, message, requestId)
        val envelope = createEnvelope("ERROR", requestId, payload)
        session.send(Frame.Text(envelope))
    }
    
    private inline fun <reified T> createEnvelope(type: String, requestId: String, payload: T): String {
        val payloadJson = protocolJson.encodeToString(payload)
        val envelope = WsEnvelope(type, requestId, payloadJson)
        return protocolJson.encodeToString(envelope)
    }
}
