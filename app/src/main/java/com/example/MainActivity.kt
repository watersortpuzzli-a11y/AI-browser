package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.SessionFlowRoot
import com.example.ui.theme.SessionFlowTheme
import com.example.ui.viewmodel.AiStudioViewModel
import com.example.ui.viewmodel.BrowserAgentViewModel
import com.example.ui.viewmodel.SessionFlowViewModel
import com.example.ui.viewmodel.UpdateViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SessionFlowApp).container

        setContent {
            val mainViewModel: SessionFlowViewModel = viewModel(
                factory = SessionFlowViewModel.Factory(
                    repository = container.repository,
                    vault = container.vault,
                    sessionManager = container.sessionManager
                )
            )
            val aiViewModel: AiStudioViewModel = viewModel(
                factory = AiStudioViewModel.Factory(
                    repository = container.repository,
                    aiGateway = container.aiGateway,
                    sessionManager = container.sessionManager
                )
            )
            val browserAgentViewModel: BrowserAgentViewModel = viewModel(
                factory = BrowserAgentViewModel.Factory(
                    aiGateway = container.aiGateway,
                    storage = container.browserStorage,
                    repository = container.repository
                )
            )
            val updateViewModel: UpdateViewModel = viewModel(
                factory = UpdateViewModel.Factory(
                    context = applicationContext,
                    sourceStore = container.updateSourceStore,
                    vault = container.vault,
                    updateEngine = container.updateEngine,
                    apkInstaller = container.apkInstaller
                )
            )
            val settings by mainViewModel.settingsState.collectAsStateWithLifecycle()

            SessionFlowTheme(themeMode = settings.themeMode) {
                SessionFlowRoot(
                    mainViewModel = mainViewModel,
                    aiViewModel = aiViewModel,
                    browserAgentViewModel = browserAgentViewModel,
                    updateViewModel = updateViewModel,
                    savedLoginVault = container.savedLoginVault
                )
            }
        }
    }
}
