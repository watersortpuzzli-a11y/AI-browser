package com.example.di

import android.content.Context
import com.example.data.local.AuditJsonlStore
import com.example.data.local.BrowserStorage
import com.example.data.local.SessionFlowDatabase
import com.example.data.local.UpdateSourceStore
import com.example.data.repository.SessionFlowRepository
import com.example.data.security.KeystoreVault
import com.example.data.security.SavedLoginVault
import com.example.domain.AiGateway
import com.example.domain.ApkInstaller
import com.example.domain.SessionManager
import com.example.domain.UpdateEngine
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
    val savedLoginVault = SavedLoginVault(vault)
    val browserStorage = BrowserStorage(appContext)
    val database = SessionFlowDatabase.getInstance(appContext)
    val updateSourceStore = UpdateSourceStore(appContext, database.updateRepositoryDao())
    val auditJsonlStore = AuditJsonlStore(appContext)
    val repository = SessionFlowRepository(database, auditJsonlStore)
    val sessionManager = SessionManager(vault)
    val aiGateway = AiGateway(vault)
    val updateEngine = UpdateEngine(vault)
    val apkInstaller = ApkInstaller(appContext, vault)

    init {
        appScope.launch {
            repository.ensureSeeded()
            updateSourceStore.ensureSeeded()
        }
    }
}
