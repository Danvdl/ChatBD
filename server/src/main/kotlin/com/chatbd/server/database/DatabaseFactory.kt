package com.chatbd.server.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.slf4j.LoggerFactory

object DatabaseFactory {
    private val logger = LoggerFactory.getLogger(DatabaseFactory::class.java)
    
    fun init(config: DatabaseConfig) {
        val dataSource = createDataSource(config)
        Database.connect(dataSource)
        
        logger.info("Connected to database: ${config.url}")
        
        transaction {
            SchemaUtils.createMissingTablesAndColumns(
                Users,
                Sessions,
                Messages,
                Rooms,
                RoomMembers,
                FileOffers,
                FileTransfers
            )
            logger.info("Database schema initialized")
        }
    }
    
    private fun createDataSource(config: DatabaseConfig): HikariDataSource {
        val hikariConfig = HikariConfig().apply {
            jdbcUrl = config.url
            driverClassName = config.driver
            username = config.user
            password = config.password
            maximumPoolSize = config.maxPoolSize
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            validate()
        }
        return HikariDataSource(hikariConfig)
    }
}

data class DatabaseConfig(
    val url: String,
    val driver: String,
    val user: String = "",
    val password: String = "",
    val maxPoolSize: Int = 10
) {
    companion object {
        fun sqlite(path: String = "chatbd.db") = DatabaseConfig(
            url = "jdbc:sqlite:$path",
            driver = "org.sqlite.JDBC",
            maxPoolSize = 1 // SQLite doesn't support multiple connections well
        )
        
        fun postgres(
            host: String = "localhost",
            port: Int = 5432,
            database: String = "chatbd",
            user: String = "chatbd",
            password: String = "chatbd"
        ) = DatabaseConfig(
            url = "jdbc:postgresql://$host:$port/$database",
            driver = "org.postgresql.Driver",
            user = user,
            password = password,
            maxPoolSize = 10
        )
    }
}
