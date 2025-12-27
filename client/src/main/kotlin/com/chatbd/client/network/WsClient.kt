package com.chatbd.client.network

import com.chatbd.common.model.*
import com.chatbd.common.protocol.*
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.slf4j.LoggerFactory
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * WebSocket client for real-time communication with the server.
 */
class WsClient(
    private val serverUrl: String = "ws://localhost:8080/ws"
) {
    private val logger = LoggerFactory.getLogger(WsClient::class.java)
    
    private val client = HttpClient(CIO) {
        install(WebSockets)
    }
    
    private var session: WebSocketSession? = null
    private var connectionJob: Job? = null
    
    // Response callbacks by requestId
    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<WsEnvelope>>()
    
    // Event flows for different message types
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()
    
    private val _presenceUpdates = MutableSharedFlow<PresenceUpdatePayload>()
    val presenceUpdates: SharedFlow<PresenceUpdatePayload> = _presenceUpdates.asSharedFlow()
    
    private val _dmMessages = MutableSharedFlow<Message>()
    val dmMessages: SharedFlow<Message> = _dmMessages.asSharedFlow()
    
    private val _roomMessages = MutableSharedFlow<Message>()
    val roomMessages: SharedFlow<Message> = _roomMessages.asSharedFlow()
    
    private val _roomMemberUpdates = MutableSharedFlow<RoomMemberUpdatePayload>()
    val roomMemberUpdates: SharedFlow<RoomMemberUpdatePayload> = _roomMemberUpdates.asSharedFlow()
    
    private val _fileOffers = MutableSharedFlow<FileOffer>()
    val fileOffers: SharedFlow<FileOffer> = _fileOffers.asSharedFlow()
    
    private val _fileReady = MutableSharedFlow<FileReadyPayload>()
    val fileReady: SharedFlow<FileReadyPayload> = _fileReady.asSharedFlow()
    
    private val _fileProgress = MutableSharedFlow<FileProgressPayload>()
    val fileProgress: SharedFlow<FileProgressPayload> = _fileProgress.asSharedFlow()
    
    private val _errors = MutableSharedFlow<ErrorPayload>()
    val errors: SharedFlow<ErrorPayload> = _errors.asSharedFlow()
    
    /**
     * Connect to the WebSocket server.
     */
    suspend fun connect() {
        if (_connectionState.value == ConnectionState.CONNECTED) return
        
        _connectionState.value = ConnectionState.CONNECTING
        
        connectionJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                client.webSocket(serverUrl) {
                    session = this
                    _connectionState.value = ConnectionState.CONNECTED
                    logger.info("Connected to $serverUrl")
                    
                    // Process incoming messages
                    for (frame in incoming) {
                        when (frame) {
                            is Frame.Text -> handleMessage(frame.readText())
                            is Frame.Close -> {
                                logger.info("Server closed connection")
                                break
                            }
                            else -> {}
                        }
                    }
                }
            } catch (e: Exception) {
                logger.error("WebSocket error", e)
            } finally {
                session = null
                _connectionState.value = ConnectionState.DISCONNECTED
                logger.info("Disconnected from server")
            }
        }
    }
    
    /**
     * Disconnect from the server.
     */
    suspend fun disconnect() {
        session?.close()
        connectionJob?.cancel()
        session = null
        _connectionState.value = ConnectionState.DISCONNECTED
    }
    
    private suspend fun handleMessage(text: String) {
        try {
            val envelope = protocolJson.decodeFromString<WsEnvelope>(text)
            
            // Check if this is a response to a pending request
            val pending = pendingRequests.remove(envelope.requestId)
            if (pending != null) {
                pending.complete(envelope)
                return
            }
            
            // Handle server-initiated events
            when (envelope.type) {
                "PRESENCE_UPDATE" -> {
                    val payload = protocolJson.decodeFromString<PresenceUpdatePayload>(envelope.payload)
                    _presenceUpdates.emit(payload)
                }
                "DM_DELIVER" -> {
                    val payload = protocolJson.decodeFromString<DmDeliverPayload>(envelope.payload)
                    _dmMessages.emit(payload.message)
                }
                "ROOM_DELIVER" -> {
                    val payload = protocolJson.decodeFromString<RoomDeliverPayload>(envelope.payload)
                    _roomMessages.emit(payload.message)
                }
                "ROOM_MEMBER_UPDATE" -> {
                    val payload = protocolJson.decodeFromString<RoomMemberUpdatePayload>(envelope.payload)
                    _roomMemberUpdates.emit(payload)
                }
                "FILE_OFFER_RECEIVED" -> {
                    val payload = protocolJson.decodeFromString<FileOfferReceivedPayload>(envelope.payload)
                    _fileOffers.emit(payload.offer)
                }
                "FILE_READY" -> {
                    val payload = protocolJson.decodeFromString<FileReadyPayload>(envelope.payload)
                    _fileReady.emit(payload)
                }
                "FILE_PROGRESS" -> {
                    val payload = protocolJson.decodeFromString<FileProgressPayload>(envelope.payload)
                    _fileProgress.emit(payload)
                }
                "ERROR" -> {
                    val payload = protocolJson.decodeFromString<ErrorPayload>(envelope.payload)
                    _errors.emit(payload)
                }
            }
        } catch (e: Exception) {
            logger.error("Error handling message: $text", e)
        }
    }
    
    /**
     * Send a request and wait for response.
     */
    private suspend inline fun <reified T, reified R> request(type: String, payload: T): R? {
        val requestId = UUID.randomUUID().toString()
        val payloadJson = protocolJson.encodeToString(payload)
        val envelope = WsEnvelope(type, requestId, payloadJson)
        val envelopeJson = protocolJson.encodeToString(envelope)
        
        val deferred = CompletableDeferred<WsEnvelope>()
        pendingRequests[requestId] = deferred
        
        try {
            session?.send(Frame.Text(envelopeJson))
            val response = withTimeout(30_000) { deferred.await() }
            
            if (response.type == "ERROR") {
                val error = protocolJson.decodeFromString<ErrorPayload>(response.payload)
                logger.warn("Request error: ${error.code} - ${error.message}")
                return null
            }
            
            return protocolJson.decodeFromString<R>(response.payload)
        } catch (e: Exception) {
            logger.error("Request failed", e)
            pendingRequests.remove(requestId)
            return null
        }
    }
    
    // ============================================
    // Auth API
    // ============================================
    
    suspend fun login(username: String, password: String): AuthOkPayload? {
        return request("AUTH_LOGIN", AuthLoginPayload(username, password))
    }
    
    suspend fun register(username: String, password: String, displayName: String?): AuthOkPayload? {
        return request("AUTH_REGISTER", AuthRegisterPayload(username, password, displayName))
    }
    
    suspend fun logout() {
        request<Map<String, String>, Map<String, Boolean>>("AUTH_LOGOUT", emptyMap())
    }
    
    // ============================================
    // Presence API
    // ============================================
    
    suspend fun setPresence(status: UserStatus) {
        request<PresenceSetPayload, Map<String, String>>("PRESENCE_SET", PresenceSetPayload(status))
    }
    
    suspend fun getPresenceSnapshot(): PresenceSnapshotPayload? {
        return request("PRESENCE_SNAPSHOT", emptyMap<String, String>())
    }
    
    // ============================================
    // DM API
    // ============================================
    
    suspend fun sendDm(toUserId: Long, text: String): Message? {
        val clientMessageId = UUID.randomUUID().toString()
        val response = request<DmSendPayload, DmDeliverPayload>(
            "DM_SEND",
            DmSendPayload(toUserId, text, clientMessageId)
        )
        return response?.message
    }
    
    suspend fun getDmHistory(withUserId: Long, beforeId: Long? = null, limit: Int = 50): List<Message> {
        val response = request<DmHistoryRequestPayload, DmHistoryPayload>(
            "DM_HISTORY",
            DmHistoryRequestPayload(withUserId, beforeId, limit)
        )
        return response?.messages ?: emptyList()
    }
    
    // ============================================
    // Room API
    // ============================================
    
    suspend fun createRoom(name: String, description: String? = null): Room? {
        val response = request<RoomCreatePayload, RoomCreatedPayload>(
            "ROOM_CREATE",
            RoomCreatePayload(name, description)
        )
        return response?.room
    }
    
    suspend fun joinRoom(roomId: Long): RoomJoinedPayload? {
        return request("ROOM_JOIN", RoomJoinPayload(roomId))
    }
    
    suspend fun leaveRoom(roomId: Long) {
        request<RoomLeavePayload, Map<String, Long>>("ROOM_LEAVE", RoomLeavePayload(roomId))
    }
    
    suspend fun listRooms(): List<Room> {
        val response = request<Map<String, String>, RoomListPayload>("ROOM_LIST", emptyMap())
        return response?.rooms ?: emptyList()
    }
    
    suspend fun sendRoomMessage(roomId: Long, text: String): Message? {
        val clientMessageId = UUID.randomUUID().toString()
        val response = request<RoomSendPayload, RoomDeliverPayload>(
            "ROOM_SEND",
            RoomSendPayload(roomId, text, clientMessageId)
        )
        return response?.message
    }
    
    suspend fun getRoomHistory(roomId: Long, beforeId: Long? = null, limit: Int = 50): List<Message> {
        val response = request<RoomHistoryRequestPayload, RoomHistoryPayload>(
            "ROOM_HISTORY",
            RoomHistoryRequestPayload(roomId, beforeId, limit)
        )
        return response?.messages ?: emptyList()
    }
    
    // ============================================
    // File Transfer API
    // ============================================
    
    suspend fun offerFile(
        toUserId: Long? = null,
        roomId: Long? = null,
        filename: String,
        sizeBytes: Long,
        sha256: String,
        mimeType: String? = null
    ): String? {
        val response = request<FileOfferPayload, Map<String, String>>(
            "FILE_OFFER",
            FileOfferPayload(toUserId, roomId, filename, sizeBytes, sha256, mimeType)
        )
        return response?.get("offerId")
    }
    
    suspend fun acceptFileOffer(offerId: String) {
        request<FileAcceptPayload, Map<String, String>>("FILE_ACCEPT", FileAcceptPayload(offerId))
    }
    
    suspend fun cancelFileTransfer(transferId: String) {
        request<FileCancelPayload, Map<String, String>>("FILE_CANCEL", FileCancelPayload(transferId))
    }
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}
