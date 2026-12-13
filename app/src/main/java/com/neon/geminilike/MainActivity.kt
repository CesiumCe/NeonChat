package com.neon.geminilike

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.neon.geminilike.ui.screens.ChatRootScreen
import com.neon.geminilike.ui.theme.NeonChatTheme
import com.neon.geminilike.viewmodel.ChatViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: ChatViewModel = viewModel()
            val state by vm.uiState.collectAsState()
            NeonChatTheme(darkTheme = state.settings.darkTheme) {
                ChatRootScreen(viewModel = vm)
            }
        }
    }
}
