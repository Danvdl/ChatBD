package com.chatbd.client.viewmodel

import com.chatbd.common.model.*
import com.chatbd.common.protocol.*
import com.chatbd.client.network.ConnectionState
import com.chatbd.client.network.FileHttpClient
import com.chatbd.client.network.WsClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Main ViewModel for the chat application.
 * Manages all state and business logic.
 */
class ChatViewModel(
    private val wsClient: WsClient = WsClient(),
    private val fileClient: FileHttpClient = FileHttpClient()
) {
    private val logger = LoggerFactory.getLogger(ChatViewModel::class.java)
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    
    // ============================================
    // Auth State
    // ============================================
    
    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()
    
    private val _authToken = MutableStateFlow<String?>(null)
    val authToken: StateFlow<String?> = _authToken.asStateFlow()
    
    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()
    
    val isLoggedIn: StateFlow<Boolean> = _currentUser.map { it != null }.stateIn(
        scope, SharingStarted.Eagerly, false
    )
    
    // ============================================
    // Connection State
    // ============================================
    
    val connectionState: StateFlow<ConnectionState> = wsClient.connectionState
    
    // ============================================
    // Users & Presence
    // ============================================
    
    private val _users = MutableStateFlow<Map<Long, User>>(emptyMap())
    val users: StateFlow<Map<Long, User>> = _users.asStateFlow()
    
    val onlineUsers: StateFlow<List<User>> = _users.map { users ->
        users.values.filter { it.status != UserStatus.OFFLINE }.sortedBy { it.username }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    
    // ============================================
    // Conversations
    // ============================================
    
    sealed class Conversation {
        data class DirectMessage(val user: User) : Conversation()
        data class RoomChat(val room: Room) : Conversation()
    }
    
    private val _selectedConversation = MutableStateFlow<Conversation?>(null)
    val selectedConversation: StateFlow<Conversation?> = _selectedConversation.asStateFlow()
    
    private val _rooms = MutableStateFlow<List<Room>>(emptyList())
    val rooms: StateFlow<List<Room>> = _rooms.asStateFlow()
    
    // ============================================
    // Messages
    // ============================================
    
    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()
    
    private val _isLoadingMessages = MutableStateFlow(false)
    val isLoadingMessages: StateFlow<Boolean> = _isLoadingMessages.asStateFlow()
    
    // ============================================
    // File Transfers
    // ============================================
    
    data class FileTransferState(
        val transferId: String,
        val filename: String,
        val totalBytes: Long,
        val bytesTransferred: Long,
        val status: TransferStatus,
        val isOutgoing: Boolean
    ) {
        val progressPercent: Float
            get() = if (totalBytes > 0) (bytesTransferred.toFloat() / totalBytes * 100) else 0f
    }
    
    private val _fileTransfers = MutableStateFlow<List<FileTransferState>>(emptyList())
    val fileTransfers: StateFlow<List<FileTransferState>> = _fileTransfers.asStateFlow()
    
    private val _pendingOffers = MutableStateFlow<List<FileOffer>>(emptyList())
    val pendingOffers: StateFlow<List<FileOffer>> = _pendingOffers.asStateFlow()
    
    // ============================================
    // Initialization
    // ============================================
    
    init {
        observeEvents()
    }
    
    private fun observeEvents() {
        // Presence updates
        scope.launch {
            wsClient.presenceUpdates.collect { update ->
                _users.update { users ->
                    val existing = users[update.userId]
                    if (existing != null) {
                        users + (update.userId to existing.copy(status = update.status))
                    } else {
                        users + (update.userId to User(
                            id = update.userId,
                            username = update.username,
                            displayName = update.username,
                            status = update.status,
                            createdAt = kotlinx.datetime.Clock.System.now()
                        ))
                    }
                }
            }
        }
        
        // DM messages
        scope.launch {
            wsClient.dmMessages.collect { message ->
                val conv = _selectedConversation.value
                if (conv is Conversation.DirectMessage) {
                    val otherUserId = conv.user.id
                    if (message.senderId == otherUserId || message.recipientId == otherUserId) {
                        _messages.update { it + message }
                    }
                }
            }
        }
        
        // Room messages
        scope.launch {
            wsClient.roomMessages.collect { message ->
                val conv = _selectedConversation.value
                if (conv is Conversation.RoomChat && message.roomId == conv.room.id) {
                    _messages.update { it + message }
                }
            }
        }
        
        // File offers
        scope.launch {
            wsClient.fileOffers.collect { offer ->
                _pendingOffers.update { it + offer }
            }
        }
        
        // File ready
        scope.launch {
            wsClient.fileReady.collect { ready ->
                logger.info("File ready: ${ready.transferId}")
                // Could trigger automatic download here
            }
        }
        
        // Errors
        scope.launch {
            wsClient.errors.collect { error ->
                logger.warn("Server error: ${error.code} - ${error.message}")
            }
        }
    }
    
    // ============================================
    // Auth Actions
    // ============================================
    
    fun login(username: String, password: String) {
        scope.launch {
            _authError.value = null
            
            wsClient.connect()
            
            // Wait for connection
            wsClient.connectionState.first { it == ConnectionState.CONNECTED }
            
            val result = wsClient.login(username, password)
            if (result != null) {
                _authToken.value = result.token
                _currentUser.value = result.user
                loadInitialData()
            } else {
                _authError.value = "Login failed. Please check your credentials."
            }
        }
    }
    
    fun register(username: String, password: String, displayName: String?) {
        scope.launch {
            _authError.value = null
            
            wsClient.connect()
            wsClient.connectionState.first { it == ConnectionState.CONNECTED }
            
            val result = wsClient.register(username, password, displayName)
            if (result != null) {
                _authToken.value = result.token
                _currentUser.value = result.user
                loadInitialData()
            } else {
                _authError.value = "Registration failed. Username may already exist."
            }
        }
    }
    
    fun logout() {
        scope.launch {
            wsClient.logout()
            wsClient.disconnect()
            _currentUser.value = null
            _authToken.value = null
            _users.value = emptyMap()
            _rooms.value = emptyList()
            _messages.value = emptyList()
            _selectedConversation.value = null
        }
    }
    
    private suspend fun loadInitialData() {
        // Load presence snapshot
        val snapshot = wsClient.getPresenceSnapshot()
        if (snapshot != null) {
            _users.update { users ->
                users + snapshot.users.associateBy { it.id }
            }
        }
        
        // Load rooms
        _rooms.value = wsClient.listRooms()
    }
    
    // ============================================
    // Presence Actions
    // ============================================
    
    fun setStatus(status: UserStatus) {
        scope.launch {
            wsClient.setPresence(status)
            _currentUser.update { it?.copy(status = status) }
        }
    }
    
    // ============================================
    // Conversation Actions
    // ============================================
    
    fun selectDmConversation(user: User) {
        _selectedConversation.value = Conversation.DirectMessage(user)
        loadDmHistory(user.id)
    }
    
    fun selectRoomConversation(room: Room) {
        _selectedConversation.value = Conversation.RoomChat(room)
        loadRoomHistory(room.id)
    }
    
    fun clearConversation() {
        _selectedConversation.value = null
        _messages.value = emptyList()
    }
    
    private fun loadDmHistory(withUserId: Long) {
        scope.launch {
            _isLoadingMessages.value = true
            _messages.value = wsClient.getDmHistory(withUserId)
            _isLoadingMessages.value = false
        }
    }
    
    private fun loadRoomHistory(roomId: Long) {
        scope.launch {
            _isLoadingMessages.value = true
            _messages.value = wsClient.getRoomHistory(roomId)
            _isLoadingMessages.value = false
        }
    }
    
    // ============================================
    // Messaging Actions
    // ============================================
    
    fun sendMessage(text: String) {
        if (text.isBlank()) return
        
        scope.launch {
            when (val conv = _selectedConversation.value) {
                is Conversation.DirectMessage -> {
                    wsClient.sendDm(conv.user.id, text)
                }
                is Conversation.RoomChat -> {
                    wsClient.sendRoomMessage(conv.room.id, text)
                }
                null -> {}
            }
        }
    }
    
    // ============================================
    // Room Actions
    // ============================================
    
    fun createRoom(name: String, description: String? = null) {
        scope.launch {
            val room = wsClient.createRoom(name, description)
            if (room != null) {
                _rooms.update { it + room }
            }
        }
    }
    
    fun joinRoom(roomId: Long) {
        scope.launch {
            val result = wsClient.joinRoom(roomId)
            if (result != null) {
                _rooms.update { rooms ->
                    rooms.map { if (it.id == roomId) result.room else it }
                }
            }
        }
    }
    
    fun leaveRoom(roomId: Long) {
        scope.launch {
            wsClient.leaveRoom(roomId)
            if ((_selectedConversation.value as? Conversation.RoomChat)?.room?.id == roomId) {
                clearConversation()
            }
        }
    }
    
    fun refreshRooms() {
        scope.launch {
            _rooms.value = wsClient.listRooms()
        }
    }
    
    // ============================================
    // File Transfer Actions
    // ============================================
    
    fun sendFile(file: File) {
        scope.launch {
            val conv = _selectedConversation.value ?: return@launch
            
            val hash = fileClient.computeFileHash(file)
            val toUserId = (conv as? Conversation.DirectMessage)?.user?.id
            val roomId = (conv as? Conversation.RoomChat)?.room?.id
            
            val offerId = wsClient.offerFile(
                toUserId = toUserId,
                roomId = roomId,
                filename = file.name,
                sizeBytes = file.length(),
                sha256 = hash
            )
            
            if (offerId != null) {
                logger.info("File offer created: $offerId")
                // Wait for FILE_READY event to start upload
            }
        }
    }
    
    fun acceptFileOffer(offer: FileOffer, saveDirectory: File) {
        scope.launch {
            wsClient.acceptFileOffer(offer.offerId)
            _pendingOffers.update { it.filter { o -> o.offerId != offer.offerId } }
            
            // Transfer will be created by server, wait for FILE_READY
        }
    }
    
    fun cancelFileTransfer(transferId: String) {
        scope.launch {
            wsClient.cancelFileTransfer(transferId)
            _fileTransfers.update { it.filter { t -> t.transferId != transferId } }
        }
    }
    
    // ============================================
    // Cleanup
    // ============================================
    
    fun dispose() {
        scope.cancel()
        fileClient.close()
    }
}
