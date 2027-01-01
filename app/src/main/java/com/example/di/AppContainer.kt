package com.example.di

import android.content.Context
import com.example.data.local.AuditJsonlStore
import com.example.data.local.BrowserStorage
import com.example.data.local.SessionFlowDatabase
import com.example.data.repository.SessionFlowRepository
import com.example.data.security.KeystoreVault
import com.example.domain.AiGateway
import com.example.domain.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manual dependency container for SessionFlow following clean constructor injection.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val vault = KeystoreVault(appContext)
    val browserStorage = BrowserStorage(appContext)
    val database = SessionFlowDatabase.getInstance(appContext)
    val auditJsonlStore = AuditJsonlStore(appContext)
    val repository = SessionFlowRepository(database, auditJsonlStore)
    val sessionManager = SessionManager(vault)
    val aiGateway = AiGateway(vault)

    init {
        appScope.launch {
            repository.ensureSeeded()
        }
    }
}
