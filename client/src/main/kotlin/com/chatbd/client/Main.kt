package com.chatbd.client

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.dp
import com.chatbd.client.network.ConnectionState
import com.chatbd.client.ui.screens.LoginScreen
import com.chatbd.client.ui.screens.MainScreen
import com.chatbd.client.ui.theme.ChatBDTheme
import com.chatbd.client.viewmodel.ChatViewModel

fun main() = application {
    val windowState = rememberWindowState(width = 1200.dp, height = 800.dp)
    
    Window(
        onCloseRequest = ::exitApplication,
        title = "ChatBD",
        state = windowState
    ) {
        val viewModel = remember { ChatViewModel() }
        
        DisposableEffect(Unit) {
            onDispose {
                viewModel.dispose()
            }
        }
        
        App(viewModel)
    }
}

@Composable
fun App(viewModel: ChatViewModel) {
    val isLoggedIn by viewModel.isLoggedIn.collectAsState()
    val authError by viewModel.authError.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    
    ChatBDTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            if (isLoggedIn) {
                MainScreen(viewModel = viewModel)
            } else {
                LoginScreen(
                    onLogin = { username, password ->
                        viewModel.login(username, password)
                    },
                    onRegister = { username, password, displayName ->
                        viewModel.register(username, password, displayName)
                    },
                    error = authError,
                    isLoading = connectionState == ConnectionState.CONNECTING
                )
            }
        }
    }
}
