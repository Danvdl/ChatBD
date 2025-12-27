# ChatBD

A lightweight desktop chat application built with Kotlin, featuring real-time messaging, presence detection, and reliable file transfer.

![Kotlin](https://img.shields.io/badge/Kotlin-1.9.21-blue?logo=kotlin)
![Compose](https://img.shields.io/badge/Compose%20Desktop-1.5.11-green)
![Ktor](https://img.shields.io/badge/Ktor-2.3.7-purple)
![License](https://img.shields.io/badge/License-MIT-yellow)

## Features

- **User Authentication**: Secure registration and login with BCrypt password hashing
- **Real-time Presence**: See who's online, away, or offline with instant updates
- **Direct Messaging**: Private conversations between users
- **Chat Rooms**: Create and join group conversations
- **File Transfer**: Send files with progress tracking and SHA-256 integrity verification
- **Resumable Transfers**: Continue interrupted uploads/downloads using HTTP Range headers

## Screenshots

*Coming soon*

## Architecture

```
┌─────────────────┐         WebSocket          ┌─────────────────┐
│  Compose        │◄────────────────────────────│  Ktor Server    │
│  Desktop Client │         (JSON/WS)          │                 │
│                 │                            │  • Auth         │
│  • UI           │         HTTP               │  • Presence     │
│  • ViewModel    │◄────────────────────────────│  • Messages     │
│  • SQLite Cache │      (file streaming)      │  • File Storage │
└─────────────────┘                            └─────────────────┘
                                                      │
                                               ┌──────▼──────┐
                                               │  PostgreSQL │
                                               │  / SQLite   │
                                               └─────────────┘
```

### Control Plane vs Data Plane

- **Control Plane (WebSocket)**: Real-time events - auth, chat messages, presence updates, file offers/accepts
- **Data Plane (HTTP)**: File upload/download with streaming, chunked transfer, and resume support

## Tech Stack

| Component | Technology |
|-----------|------------|
| Language | Kotlin 1.9.21 |
| Desktop UI | Compose Desktop 1.5.11 |
| Networking | Ktor 2.3.7 (Client & Server) |
| Serialization | kotlinx.serialization 1.6.2 |
| Client DB | SQLDelight 2.0.1 |
| Server ORM | Exposed 0.45.0 |
| Server DB | PostgreSQL / SQLite |
| Password Hashing | BCrypt |
| Build System | Gradle 8.5 (Kotlin DSL) |

## Project Structure

```
ChatBD/
├── common/                     # Shared code between client and server
│   └── src/main/kotlin/
│       └── com/chatbd/common/
│           ├── model/          # Data models (User, Message, Room, FileTransfer)
│           └── protocol/       # WebSocket protocol definitions
├── server/                     # Ktor server application
│   └── src/main/kotlin/
│       └── com/chatbd/server/
│           ├── database/       # Exposed tables & database factory
│           ├── routes/         # HTTP routes (file transfer)
│           ├── service/        # Business logic services
│           ├── websocket/      # WebSocket handler
│           └── Application.kt  # Main entry point
├── client/                     # Compose Desktop application
│   └── src/main/kotlin/
│       └── com/chatbd/client/
│           ├── network/        # WsClient & FileHttpClient
│           ├── ui/             # Compose UI screens & theme
│           ├── viewmodel/      # MVVM ViewModel
│           └── Main.kt         # Entry point
├── build.gradle.kts            # Root build configuration
├── settings.gradle.kts         # Module settings
└── README.md
```

## Getting Started

### Prerequisites

- **JDK 17+** (required)
- **Gradle 8.5+** (bundled via wrapper)
- **PostgreSQL** (optional - SQLite used by default for development)

### Quick Start

1. **Clone the repository**
   ```bash
   git clone https://github.com/yourusername/ChatBD.git
   cd ChatBD
   ```

2. **Start the server**
   ```bash
   ./gradlew :server:run
   ```
   Server starts at `ws://localhost:8080/ws` (WebSocket) and `http://localhost:8080` (HTTP)

3. **Start the client** (in a new terminal)
   ```bash
   ./gradlew :client:run
   ```

4. **Register and start chatting!**

### Configuration

#### Server Environment Variables

| Variable | Default | Description |
|----------|---------|-------------|
| `PORT` | 8080 | Server HTTP port |
| `HOST` | 0.0.0.0 | Bind address |
| `DATABASE_URL` | (SQLite) | PostgreSQL URL: `postgres://user:pass@host:port/db` |

#### Using PostgreSQL

```bash
DATABASE_URL="postgres://chatbd:chatbd@localhost:5432/chatbd" ./gradlew :server:run
```

### Build Distribution

```bash
# Build native installers
./gradlew :client:packageMsi     # Windows
./gradlew :client:packageDmg     # macOS
./gradlew :client:packageDeb     # Linux
```

## Protocol Overview

All WebSocket messages follow the envelope pattern:
```json
{
  "type": "MESSAGE_TYPE",
  "requestId": "uuid-v4",
  "payload": { ... }
}
```

### Message Types

| Category | Client → Server | Server → Client |
|----------|-----------------|-----------------|
| Auth | `AUTH_LOGIN`, `AUTH_REGISTER` | `AUTH_OK`, `AUTH_ERROR` |
| Presence | `PRESENCE_SET` | `PRESENCE_UPDATE`, `PRESENCE_SNAPSHOT` |
| DMs | `DM_SEND`, `DM_HISTORY` | `DM_DELIVER`, `DM_HISTORY` |
| Rooms | `ROOM_CREATE`, `ROOM_JOIN`, `ROOM_SEND` | `ROOM_DELIVER`, `ROOM_JOINED` |
| Files | `FILE_OFFER`, `FILE_ACCEPT` | `FILE_READY`, `FILE_PROGRESS` |

### File Transfer Flow

```
1. Sender:  FILE_OFFER      →  Server
2. Server:  FILE_OFFER_RECEIVED  →  Receiver
3. Receiver: FILE_ACCEPT    →  Server
4. Server:  FILE_READY (with URLs)  →  Both parties
5. Sender:  HTTP POST /files/{id}/upload
6. Receiver: HTTP GET /files/{id}/download
7. Server:  FILE_PROGRESS   →  Both parties (during transfer)
```

## Development

### Running Tests

```bash
./gradlew test
```

### Code Style

The project follows standard Kotlin coding conventions. Use IntelliJ IDEA's built-in formatter.

## License

MIT License - see [LICENSE](LICENSE) for details.

## Acknowledgments

Built with inspiration from various university network programming projects, combined and modernized into a cohesive application.


## Demo Scenarios

1. **Login Flow**: Two users register and see each other online
2. **DM Flow**: Users exchange messages in real-time
3. **Room Flow**: Users create/join rooms and chat
4. **File Transfer**: Send a file with progress and verification

## License

MIT License
