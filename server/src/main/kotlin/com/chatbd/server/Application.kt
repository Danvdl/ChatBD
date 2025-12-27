package com.chatbd.server

import com.chatbd.server.database.DatabaseConfig
import com.chatbd.server.database.DatabaseFactory
import com.chatbd.server.routes.fileRoutes
import com.chatbd.server.service.*
import com.chatbd.server.websocket.WsHandler
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.callloging.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import java.time.Duration

private val logger = LoggerFactory.getLogger("ChatBD")

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val host = System.getenv("HOST") ?: "0.0.0.0"
    
    logger.info("Starting ChatBD server on $host:$port")
    
    embeddedServer(Netty, port = port, host = host, module = Application::module)
        .start(wait = true)
}

fun Application.module() {
    // Initialize database
    val dbUrl = System.getenv("DATABASE_URL")
    val dbConfig = if (dbUrl != null && dbUrl.startsWith("postgres")) {
        // Parse PostgreSQL URL
        val regex = Regex("""postgres(?:ql)?://([^:]+):([^@]+)@([^:]+):(\d+)/(.+)""")
        val match = regex.find(dbUrl)
        if (match != null) {
            val (user, password, host, port, database) = match.destructured
            DatabaseConfig.postgres(host, port.toInt(), database, user, password)
        } else {
            DatabaseConfig.sqlite()
        }
    } else {
        DatabaseConfig.sqlite()
    }
    
    DatabaseFactory.init(dbConfig)
    
    // Initialize services
    val authService = AuthService()
    val presenceService = PresenceService()
    val messageService = MessageService(presenceService)
    val fileTransferService = FileTransferService(presenceService)
    val wsHandler = WsHandler(authService, presenceService, messageService, fileTransferService)
    
    // Configure plugins
    install(ContentNegotiation) {
        json(Json {
            prettyPrint = true
            ignoreUnknownKeys = true
        })
    }
    
    install(CORS) {
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Put)
        allowMethod(HttpMethod.Delete)
        allowMethod(HttpMethod.Options)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.ContentRange)
        allowHeader(HttpHeaders.Range)
        exposeHeader(HttpHeaders.ContentRange)
        exposeHeader(HttpHeaders.AcceptRanges)
        anyHost()
    }
    
    install(CallLogging) {
        level = Level.INFO
    }
    
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            logger.error("Unhandled exception", cause)
            call.respond(HttpStatusCode.InternalServerError, mapOf("error" to (cause.message ?: "Unknown error")))
        }
    }
    
    install(WebSockets) {
        pingPeriod = Duration.ofSeconds(30)
        timeout = Duration.ofSeconds(60)
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }
    
    // Configure routes
    routing {
        // Health check
        get("/health") {
            call.respond(mapOf("status" to "ok", "version" to "1.0.0"))
        }
        
        // WebSocket endpoint
        webSocket("/ws") {
            wsHandler.handleSession(this)
        }
        
        // File transfer HTTP endpoints
        fileRoutes(fileTransferService)
    }
    
    logger.info("ChatBD server started successfully")
}
