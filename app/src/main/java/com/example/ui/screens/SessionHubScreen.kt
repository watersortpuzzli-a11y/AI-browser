package com.example.ui.screens

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.PlatformOriginEntity
import com.example.data.model.SessionHealthState
import com.example.data.security.SavedGoogleAccount
import com.example.data.security.SavedLoginVault
import com.example.domain.OriginValidator
import com.example.domain.SessionUiState
import com.example.domain.UpdateCandidate
import com.example.ui.components.BrowserAgentPanel
import com.example.ui.components.BrowserEngineType
import com.example.ui.components.CautionBanner
import com.example.ui.components.DualEngineBrowserController
import com.example.ui.components.GeckoViewHost
import com.example.ui.components.LiveAgentPointerOverlay
import com.example.ui.components.LiveAgentStatusCapsule
import com.example.ui.components.SafeWebViewHost
import com.example.ui.components.TabsAndLibrarySheet
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.BrowserAgentUiState
import com.example.ui.viewmodel.BrowserAgentViewModel
import kotlinx.coroutines.launch

@Composable
fun SessionHubScreen(
    sessionState: SessionUiState,
    agentState: BrowserAgentUiState,
    agentViewModel: BrowserAgentViewModel,
    origins: List<PlatformOriginEntity>,
    pendingQueueCount: Int,
    hasConfiguredAiKey: Boolean,
    activeProviderName: String,
    browserController: DualEngineBrowserController,
    onSelectPlatform: (PlatformOriginEntity) -> Unit,
    onAddCustomOrigin: (label: String, url: String, onError: (String) -> Unit, onSuccess: (normalizedUrl: String) -> Unit) -> Unit,
    onPauseAutomation: () -> Unit,
    onClearSession: () -> Unit,
    onMarkVerified: (String) -> Unit,
    onResolveChallenge: () -> Unit,
    onExtractHandles: (String) -> Unit,
    onPageChanged: (String, String?) -> Unit,
    onHttpError: (Int, String) -> Unit,
    onBlockedNavigation: (String) -> Unit,
    onOpenAiTab: () -> Unit,
    onOpenQueueTab: () -> Unit,
    onOpenSettings: () -> Unit,
    installedVersionName: String = "1.0",
    installedVersionCode: Int = 1,
    isCheckingUpdates: Boolean = false,
    winningUpdate: UpdateCandidate? = null,
    onCheckUpdatesQuick: () -> Unit = {},
    onReviewWinningUpdate: () -> Unit = {},
    savedLoginVault: SavedLoginVault? = null,
    savedGoogleAccounts: List<SavedGoogleAccount> = emptyList(),
    savedLoginsCount: Int = 0,
    onGoogleAccountDetected: (email: String, displayName: String) -> Unit = { _, _ -> },
    onRemoveGoogleAccount: (email: String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val activeTab = agentState.activeTab
    val showBrowser = !activeTab.isHome

    var searchInput by remember { mutableStateOf("") }
    var isEditingBrowserUrl by remember(activeTab.id) { mutableStateOf(false) }
    var browserUrlDraft by remember(activeTab.id, activeTab.url) { mutableStateOf(activeTab.url) }
    var showFindBar by remember(activeTab.id) { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findResultText by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var showAddOriginDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showVerifyDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAgentPanel by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }

    val activeOrigin = origins.firstOrNull { it.platformKey == sessionState.platformKey } ?: origins.firstOrNull()
    val allowedHosts = remember(activeOrigin) {
        val baseHosts = activeOrigin?.let { OriginValidator.parseAllowedHosts(it.allowedHostsCsv) }
            ?: setOf("tiktok.com", "www.tiktok.com")
        OriginValidator.effectiveAllowedHosts(baseHosts)
    }
    browserController.activeEngine = agentState.browserEngine
    browserController.allowAnyPublicHttps = agentState.openWebExperimentEnabled
    browserController.adShieldEnabled = agentState.adShieldEnabled

    val isBookmarked = agentState.bookmarks.any { it.url == sessionState.currentUrl }

    LaunchedEffect(showBrowser, activeTab.id, agentState.browserEngine) {
        progress = 0
    }

    LaunchedEffect(showBrowser, activeTab.id, activeTab.url, agentState.readerModeEnabled, agentState.forceDarkEnabled) {
        if (showBrowser && browserController.isAttached && (agentState.readerModeEnabled || agentState.forceDarkEnabled)) {
            browserController.setPageVisualMode(agentState.readerModeEnabled, agentState.forceDarkEnabled)
        }
    }

    BackHandler(enabled = showBrowser) {
        when {
            isEditingBrowserUrl -> isEditingBrowserUrl = false
            showFindBar -> showFindBar = false
            !browserController.goBack() -> agentViewModel.setActiveTabBrowserState(isHome = true)
        }
    }

    fun openUrlInActiveTab(targetUrl: String, title: String? = null) {
        agentViewModel.setActiveTabBrowserState(isHome = false, url = targetUrl, title = title)
        onPageChanged(targetUrl, title)
        browserController.loadAllowedUrl(targetUrl)
    }

    fun submitOmnibox(rawQuery: String) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return

        if (trimmed.startsWith("@ai ", ignoreCase = true) || trimmed.startsWith("ai:", ignoreCase = true)) {
            val aiGoal = trimmed.drop(3).trim()
            if (aiGoal.isNotEmpty()) {
                agentViewModel.runAgentGoal(
                    browserController = browserController,
                    ensureBrowserVisible = { targetUrl ->
                        agentViewModel.setActiveTabBrowserState(isHome = false, url = targetUrl)
                    },
                    overrideGoal = aiGoal
                )
                searchInput = ""
                isEditingBrowserUrl = false
                return
            }
        }

        val looksLikeUrl = trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            (trimmed.contains('.') && !trimmed.contains(' '))

        if (looksLikeUrl) {
            val normalized = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                trimmed
            } else "https://$trimmed"
            val allowed = if (agentState.openWebExperimentEnabled) {
                OriginValidator.isPublicHttpsUrl(normalized)
            } else {
                OriginValidator.isUrlAllowed(normalized, allowedHosts)
            }
            if (allowed) openUrlInActiveTab(normalized) else onBlockedNavigation(normalized)
        } else {
            val searchUrl = "https://www.google.com/search?q=${Uri.encode(trimmed)}"
            openUrlInActiveTab(searchUrl, trimmed)
        }
        searchInput = ""
        isEditingBrowserUrl = false
    }

    val sem = LocalSemanticColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (!showBrowser) {
            // === Chrome-inspired Home / Launcher Screen ===
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { agentViewModel.setActiveTabBrowserState(isHome = true) }) {
                        Icon(
                            imageVector = Icons.Outlined.Home,
                            contentDescription = "SessionFlow Home",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val initial = sessionState.accountHint
                            .removePrefix("@")
                            .firstOrNull()
                            ?.uppercaseChar()
                            ?.toString() ?: "S"
                        val isVerified = sessionState.health == SessionHealthState.ACTIVE
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { showVerifyDialog = true }
                                .testTag("home_avatar_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(30.dp),
                                shape = CircleShape,
                                color = if (isVerified) sem.healthy else MaterialTheme.colorScheme.primary
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(text = initial, style = MaterialTheme.typography.labelLarge, color = Color.White)
                                }
                            }
                        }

                        // Live Multi-Tab Counter [N] -> opens Tabs, Bookmarks & History
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { showTabsSheet = true }
                                .testTag("home_tabs_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(24.dp),
                                shape = RoundedCornerShape(6.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.8.dp, MaterialTheme.colorScheme.onBackground)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = agentState.tabs.size.coerceAtMost(99).toString(),
                                        style = MonoMetricStyle.copy(fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier.testTag("home_overflow_button")
                            ) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "More actions")
                            }
                            DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("New Tab") },
                                    leadingIcon = { Icon(Icons.Outlined.Add, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        agentViewModel.openNewTab()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("AI Browser Agent") },
                                    leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showAgentPanel = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Verify Session") },
                                    leadingIcon = { Icon(Icons.Outlined.VerifiedUser, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showVerifyDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear Session & Cache") },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteSweep, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showClearConfirm = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Check for Updates") },
                                    leadingIcon = { Icon(Icons.Outlined.SystemUpdate, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onCheckUpdatesQuick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings & Updates") },
                                    leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onOpenSettings()
                                    }
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.widthIn(max = 520.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(34.dp))

                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontSize = 38.sp,
                            lineHeight = 44.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.0).sp
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Live Version & Quick Update Check Pill
                    val pillAccent = if (winningUpdate != null) sem.healthy else MaterialTheme.colorScheme.primary
                    Surface(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .clickable {
                                if (winningUpdate != null) onReviewWinningUpdate()
                                else onCheckUpdatesQuick()
                            }
                            .testTag("home_version_update_pill"),
                        shape = RoundedCornerShape(24.dp),
                        color = if (winningUpdate != null) sem.healthy.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = "Check for updates",
                                tint = pillAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when {
                                    winningUpdate != null -> "Update ready: v${winningUpdate.versionName} (#${winningUpdate.versionCode})"
                                    isCheckingUpdates -> "Checking updates…"
                                    else -> "v$installedVersionName · #$installedVersionCode · Check Updates"
                                },
                                style = MonoMetricStyle.copy(fontSize = 12.sp),
                                color = if (winningUpdate != null) sem.healthy else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (winningUpdate != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        CautionBanner(
                            title = "Update from ${winningUpdate.source.fullName}",
                            body = "v${winningUpdate.versionName} (code ${winningUpdate.versionCode}) is ready to verify & install.",
                            action = {
                                Button(
                                    onClick = onReviewWinningUpdate,
                                    modifier = Modifier.testTag("home_review_update_button")
                                ) {
                                    Text("Review & Install")
                                }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Pill Omnibox
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                        shape = RoundedCornerShape(32.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { showAddOriginDialog = true },
                                modifier = Modifier.testTag("add_custom_origin_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.cd_add_origin), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (searchInput.isEmpty()) {
                                    Text(
                                        text = "Search, URL, or @ai <task>",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchInput,
                                    onValueChange = { searchInput = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = { submitOmnibox(searchInput) }),
                                    modifier = Modifier.fillMaxWidth().testTag("home_omnibox_input")
                                )
                            }
                            if (searchInput.isNotBlank()) {
                                IconButton(
                                    onClick = { submitOmnibox(searchInput) },
                                    modifier = Modifier.testTag("home_omnibox_go_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Open URL or search", tint = MaterialTheme.colorScheme.primary)
                                }
                            } else {
                                IconButton(
                                    onClick = { showAgentPanel = true },
                                    modifier = Modifier.testTag("home_agent_quick_button")
                                ) {
                                    Icon(Icons.Outlined.AutoAwesome, contentDescription = "Open AI Browser Agent", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Two equal pills: AI Agent | Isolated
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable { showAgentPanel = true }
                                .testTag("home_ai_mode_pill"),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("AI Agent", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable { showClearConfirm = true }
                                .testTag("clear_session_button"),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Shield, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Isolated", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Rounded shortcut card grid
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        val shortcutItems = origins + listOf(null)
                        val rows = shortcutItems.chunked(4)
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            rows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    rowItems.forEach { origin ->
                                        if (origin != null) {
                                            ShortcutTile(
                                                label = origin.displayName,
                                                badgeLetter = origin.displayName.take(1).uppercase(),
                                                accentColor = platformAccentColor(origin.platformKey),
                                                isSelected = origin.platformKey == sessionState.platformKey,
                                                onClick = {
                                                    onSelectPlatform(origin)
                                                    agentViewModel.setActiveTabBrowserState(
                                                        isHome = false,
                                                        url = origin.baseUrl,
                                                        title = origin.displayName,
                                                        platformKey = origin.platformKey
                                                    )
                                                },
                                                modifier = Modifier.weight(1f).testTag("platform_chip_${origin.platformKey}")
                                            )
                                        } else {
                                            ShortcutTile(
                                                label = "Add",
                                                badgeLetter = "+",
                                                accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                isSelected = false,
                                                onClick = { showAddOriginDialog = true },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(22.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onOpenQueueTab() }
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val modeText = "${agentState.browserEngine.shortName} · " +
                            if (agentState.openWebExperimentEnabled) "Open Web HTTPS" else "Strict Allowlist"
                        Text(text = modeText, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (pendingQueueCount > 0) "$pendingQueueCount queued" else "AI Ready",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        } else {
            // === Full Embedded Browser Mode (Supports Top or Bottom Smart Omnibox) ===
            val renderToolbar: @Composable () -> Unit = {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                isEditingBrowserUrl = false
                                agentViewModel.setActiveTabBrowserState(isHome = true)
                            },
                            modifier = Modifier.testTag("browser_home_button")
                        ) {
                            Icon(Icons.Outlined.Home, contentDescription = "Back to SessionFlow Home", modifier = Modifier.size(20.dp))
                        }

                        if (isEditingBrowserUrl) {
                            Surface(
                                modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                shape = RoundedCornerShape(100.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BasicTextField(
                                        value = browserUrlDraft,
                                        onValueChange = { browserUrlDraft = it },
                                        singleLine = true,
                                        textStyle = MonoBodyStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                        keyboardActions = KeyboardActions(onGo = { submitOmnibox(browserUrlDraft) }),
                                        modifier = Modifier.weight(1f).testTag("browser_omnibox_input")
                                    )
                                }
                            }
                            IconButton(
                                onClick = { submitOmnibox(browserUrlDraft) },
                                modifier = Modifier.testTag("browser_omnibox_go")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Go", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { isEditingBrowserUrl = false }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Cancel URL edit")
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        browserUrlDraft = activeTab.url
                                        isEditingBrowserUrl = true
                                    }
                                    .testTag("browser_url_pill"),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(100.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (activeTab.isPrivate) Icons.Outlined.Shield else Icons.Outlined.Lock,
                                            contentDescription = if (activeTab.isPrivate) "Private tab" else "HTTPS locked",
                                            tint = if (activeTab.isPrivate) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = activeTab.url,
                                            style = MonoBodyStyle,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (agentState.adShieldEnabled && agentState.blockedTrackersCount > 0) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "${agentState.blockedTrackersCount}⚡",
                                                style = MonoMetricStyle.copy(fontSize = 10.sp),
                                                color = sem.healthy
                                            )
                                        }
                                    }
                                }
                            }

                            IconButton(
                                onClick = { showAgentPanel = true },
                                modifier = Modifier.testTag("browser_agent_button")
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = "Open AI Browser Agent",
                                    tint = if (agentState.isRunning) sem.healthy else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { showTabsSheet = true }
                                    .testTag("browser_tabs_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.size(22.dp),
                                    shape = RoundedCornerShape(5.dp),
                                    color = Color.Transparent,
                                    border = BorderStroke(1.6.dp, MaterialTheme.colorScheme.onSurface)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = agentState.tabs.size.coerceAtMost(99).toString(),
                                            style = MonoMetricStyle.copy(fontSize = 10.sp),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.testTag("browser_overflow_button")
                                ) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "Browser actions", modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Reload") },
                                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                        onClick = { showOverflowMenu = false; browserController.reload() }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Back") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            if (!browserController.goBack()) agentViewModel.setActiveTabBrowserState(isHome = true)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Find in Page") },
                                        leadingIcon = { Icon(Icons.Outlined.FindInPage, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showFindBar = !showFindBar
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (agentState.readerModeEnabled) "Exit Reader Mode" else "Reader Mode") },
                                        leadingIcon = { Icon(Icons.Outlined.MenuBook, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val nextReader = !agentState.readerModeEnabled
                                            agentViewModel.setVisualModes(nextReader, agentState.forceDarkEnabled)
                                            coroutineScope.launch {
                                                browserController.setPageVisualMode(nextReader, agentState.forceDarkEnabled)
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (agentState.forceDarkEnabled) "Disable Force Dark" else "Force Dark Page") },
                                        leadingIcon = { Icon(Icons.Outlined.DarkMode, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val nextDark = !agentState.forceDarkEnabled
                                            agentViewModel.setVisualModes(agentState.readerModeEnabled, nextDark)
                                            coroutineScope.launch {
                                                browserController.setPageVisualMode(agentState.readerModeEnabled, nextDark)
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (agentState.bottomOmniboxEnabled) "Move Address Bar Top" else "Move Address Bar Bottom") },
                                        leadingIcon = {
                                            Icon(
                                                if (agentState.bottomOmniboxEnabled) Icons.Outlined.VerticalAlignTop else Icons.Outlined.VerticalAlignBottom,
                                                null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            agentViewModel.setBottomOmniboxEnabled(!agentState.bottomOmniboxEnabled)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (agentState.adShieldEnabled) {
                                                    "Ad Shield ON (${agentState.blockedTrackersCount})"
                                                } else {
                                                    "Ad Shield OFF"
                                                }
                                            )
                                        },
                                        leadingIcon = { Icon(Icons.Outlined.Shield, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            agentViewModel.setAdShieldEnabled(!agentState.adShieldEnabled)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isBookmarked) "Remove Bookmark" else "Bookmark Page") },
                                        leadingIcon = { Icon(if (isBookmarked) Icons.Outlined.Star else Icons.Outlined.BookmarkBorder, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            agentViewModel.toggleBookmark(activeTab.url, activeTab.title)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share Page") },
                                        leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                                                putExtra(Intent.EXTRA_TEXT, activeTab.url)
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(shareIntent, "Share page"))
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (agentState.desktopModeEnabled) "Mobile Site" else "Desktop Site") },
                                        leadingIcon = { Icon(Icons.Outlined.Computer, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val next = !agentState.desktopModeEnabled
                                            agentViewModel.setDesktopMode(next)
                                            browserController.applyDesktopMode(next)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            val nextEngine = if (agentState.browserEngine == BrowserEngineType.GECKOVIEW) {
                                                BrowserEngineType.SYSTEM_WEBVIEW
                                            } else {
                                                BrowserEngineType.GECKOVIEW
                                            }
                                            Text("Switch to ${nextEngine.shortName}")
                                        },
                                        leadingIcon = { Icon(Icons.Outlined.Shield, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val nextEngine = if (agentState.browserEngine == BrowserEngineType.GECKOVIEW) {
                                                BrowserEngineType.SYSTEM_WEBVIEW
                                            } else {
                                                BrowserEngineType.GECKOVIEW
                                            }
                                            browserController.activeEngine = nextEngine
                                            agentViewModel.setBrowserEngine(nextEngine)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Import Visible Handles") },
                                        leadingIcon = { Icon(Icons.Outlined.PersonSearch, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            browserController.extractVisibleHandles(onExtractHandles)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Verify Session") },
                                        leadingIcon = { Icon(Icons.Outlined.VerifiedUser, null) },
                                        onClick = { showOverflowMenu = false; showVerifyDialog = true }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Pause Automation") },
                                        leadingIcon = { Icon(Icons.Outlined.Pause, null) },
                                        onClick = { showOverflowMenu = false; onPauseAutomation() }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Clear Session & Cache") },
                                        leadingIcon = { Icon(Icons.Outlined.DeleteSweep, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { showOverflowMenu = false; showClearConfirm = true }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Settings (BYOK AI)") },
                                        leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                                        onClick = { showOverflowMenu = false; onOpenSettings() }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!agentState.bottomOmniboxEnabled) {
                renderToolbar()
            }

            AnimatedVisibility(visible = showFindBar) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BasicTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                coroutineScope.launch { findResultText = browserController.findInPage(findQuery) }
                            }),
                            decorationBox = { inner ->
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    if (findQuery.isEmpty()) {
                                        Text(
                                            "Find text in page...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("find_in_page_input")
                        )
                        if (findResultText.isNotBlank()) {
                            Text(
                                text = findResultText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                        IconButton(onClick = {
                            coroutineScope.launch { findResultText = browserController.findInPage(findQuery) }
                        }) {
                            Icon(Icons.Outlined.FindInPage, contentDescription = "Find next match")
                        }
                        IconButton(onClick = {
                            showFindBar = false
                            findResultText = ""
                        }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close find bar")
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = sessionState.health == SessionHealthState.RATE_LIMITED ||
                    (sessionState.health == SessionHealthState.CHALLENGE &&
                        (sessionState.lastHttpStatus == 403 || sessionState.lastHttpStatus == 401))
            ) {
                CautionBanner(
                    title = if (sessionState.health == SessionHealthState.RATE_LIMITED) {
                        "Rate Limit Pause (HTTP ${sessionState.lastHttpStatus ?: 429})"
                    } else {
                        "Manual Challenge Required"
                    },
                    body = sessionState.lastEventMessage,
                    isDanger = sessionState.health == SessionHealthState.CHALLENGE,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onResolveChallenge) {
                                Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Mark Resolved")
                            }
                            OutlinedButton(onClick = { browserController.reload() }) { Text("Reload") }
                        }
                    }
                )
            }

            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val targetUrl = activeTab.url.ifBlank { activeOrigin?.baseUrl ?: "https://www.tiktok.com/" }
                key(activeTab.id) {
                    when (agentState.browserEngine) {
                        BrowserEngineType.GECKOVIEW -> GeckoViewHost(
                            controller = browserController.geckoController,
                            initialUrl = targetUrl,
                            allowedHosts = allowedHosts,
                            allowAnyPublicHttps = agentState.openWebExperimentEnabled,
                            desktopMode = agentState.desktopModeEnabled,
                            adShieldEnabled = agentState.adShieldEnabled,
                            onPageChanged = onPageChanged,
                            onProgressChanged = { progress = it },
                            onHttpError = onHttpError,
                            onBlockedNavigation = onBlockedNavigation,
                            onTrackerBlocked = { agentViewModel.incrementTrackerBlocked() },
                            onDownloadRequested = { req -> agentViewModel.requestDownload(req) },
                            onSwitchToWebView = {
                                browserController.activeEngine = BrowserEngineType.SYSTEM_WEBVIEW
                                agentViewModel.setBrowserEngine(BrowserEngineType.SYSTEM_WEBVIEW)
                            },
                            savedLoginVault = savedLoginVault,
                            onGoogleAccountDetected = onGoogleAccountDetected,
                            modifier = Modifier.fillMaxSize()
                        )

                        BrowserEngineType.SYSTEM_WEBVIEW -> SafeWebViewHost(
                            controller = browserController.webViewController,
                            initialUrl = targetUrl,
                            allowedHosts = allowedHosts,
                            allowAnyPublicHttps = agentState.openWebExperimentEnabled,
                            desktopMode = agentState.desktopModeEnabled,
                            adShieldEnabled = agentState.adShieldEnabled,
                            onPageChanged = onPageChanged,
                            onProgressChanged = { progress = it },
                            onHttpError = onHttpError,
                            onBlockedNavigation = onBlockedNavigation,
                            onTrackerBlocked = { agentViewModel.incrementTrackerBlocked() },
                            onDownloadRequested = { req -> agentViewModel.requestDownload(req) },
                            onSwitchToGeckoView = {
                                browserController.activeEngine = BrowserEngineType.GECKOVIEW
                                agentViewModel.setBrowserEngine(BrowserEngineType.GECKOVIEW)
                            },
                            onGoogleAccountDetected = onGoogleAccountDetected,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                LiveAgentPointerOverlay(pointer = agentState.livePointer)

                LiveAgentStatusCapsule(
                    state = agentState,
                    onPause = { agentViewModel.pauseAgent() },
                    onResume = agentViewModel::resumeAgent,
                    onStop = agentViewModel::stopAgent,
                    onApproveStep = agentViewModel::approvePendingDecision,
                    onSkipStep = agentViewModel::skipPendingDecision,
                    onOpenAgentSheet = { showAgentPanel = true },
                    onDismissResult = agentViewModel::dismissFinalSummaryCard,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }

            if (agentState.bottomOmniboxEnabled) {
                renderToolbar()
            }
        }
    }

    // === AI Browser Agent Lab Panel ===
    if (showAgentPanel) {
        BrowserAgentPanel(
            state = agentState,
            hasConfiguredKey = hasConfiguredAiKey,
            activeProviderName = activeProviderName,
            onDismiss = { showAgentPanel = false },
            onUpdateGoal = agentViewModel::updateGoal,
            onRunGoal = { override ->
                agentViewModel.runAgentGoal(
                    browserController = browserController,
                    ensureBrowserVisible = { targetUrl ->
                        agentViewModel.setActiveTabBrowserState(isHome = false, url = targetUrl)
                    },
                    overrideGoal = override
                )
            },
            onPause = { agentViewModel.pauseAgent() },
            onResume = agentViewModel::resumeAgent,
            onStop = agentViewModel::stopAgent,
            onSetConfirmEach = agentViewModel::setConfirmEachAction,
            onSetOpenWeb = agentViewModel::setOpenWebExperiment,
            onSetAdShield = agentViewModel::setAdShieldEnabled,
            onSetVisionMode = agentViewModel::setVisionMode,
            onSetMaxSteps = agentViewModel::setMaxSteps,
            onSetBrowserEngine = { engine ->
                browserController.activeEngine = engine
                agentViewModel.setBrowserEngine(engine)
            },
            onApproveStep = agentViewModel::approvePendingDecision,
            onSkipStep = agentViewModel::skipPendingDecision,
            onOpenSettings = {
                showAgentPanel = false
                onOpenSettings()
            }
        )
    }

    // === Tabs / Bookmarks / History Sheet ===
    if (showTabsSheet) {
        TabsAndLibrarySheet(
            tabs = agentState.tabs,
            activeTabId = agentState.activeTabId,
            recentlyClosedTab = agentState.recentlyClosedTab,
            bookmarks = agentState.bookmarks,
            history = agentState.history,
            onDismiss = { showTabsSheet = false },
            onNewTab = { isPriv -> agentViewModel.openNewTab(isPrivate = isPriv) },
            onSelectTab = { id ->
                agentViewModel.switchTab(id)
            },
            onTogglePinTab = agentViewModel::togglePinTab,
            onCloseTab = agentViewModel::closeTab,
            onRestoreLastClosedTab = agentViewModel::restoreLastClosedTab,
            onOpenUrl = { url, title -> openUrlInActiveTab(url, title) },
            onClearHistory = agentViewModel::clearHistory
        )
    }

    // === Download Approval Dialog ===
    agentState.pendingDownload?.let { req ->
        AlertDialog(
            onDismissRequest = agentViewModel::dismissDownload,
            title = { Text("Confirm File Download") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Source: ${if (req.source == "ai_agent") "AI Browser Agent" else "Browser"}", style = MaterialTheme.typography.bodySmall)
                    Text("File: ${req.filename}", style = MonoMetricStyle)
                    Text(req.url, style = MonoBodyStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            },
            confirmButton = {
                Button(onClick = {
                    enqueueSystemDownload(context, req.url, req.filename, req.mimeType)
                    agentViewModel.dismissDownload()
                }) {
                    Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = agentViewModel::dismissDownload) { Text("Cancel") }
            }
        )
    }

    if (showAddOriginDialog) {
        AddOriginDialog(
            onDismiss = { showAddOriginDialog = false },
            onConfirm = { label, url, setError ->
                onAddCustomOrigin(label, url, { setError(it) }) { normalizedUrl ->
                    showAddOriginDialog = false
                    agentViewModel.setActiveTabBrowserState(
                        isHome = false,
                        url = normalizedUrl,
                        title = label.trim().ifEmpty { OriginValidator.extractHttpsHost(normalizedUrl) ?: normalizedUrl }
                    )
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear Session & Cache?") },
            text = { Text("This removes isolated GeckoView and WebView cookies, local web storage, cached files, and encrypted session metadata.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        onClearSession()
                        agentViewModel.setActiveTabBrowserState(isHome = true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Clear All") }
            },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") } }
        )
    }

    if (showVerifyDialog) {
        var handleText by remember { mutableStateOf(sessionState.accountHint.takeIf { it != "Not verified" }.orEmpty()) }
        val activeLoginUrl = when (activeOrigin?.platformKey) {
            "tiktok" -> "https://www.tiktok.com/login"
            "instagram" -> "https://www.instagram.com/accounts/login/"
            "x" -> "https://x.com/i/flow/login"
            "linkedin" -> "https://www.linkedin.com/login"
            else -> activeOrigin?.baseUrl ?: "https://www.tiktok.com/login"
        }
        AlertDialog(
            onDismissRequest = { showVerifyDialog = false },
            title = { Text("Account & Browser Sign-In") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Engine: ${agentState.browserEngine.displayName} · Sign in once inside the browser to stay logged in and autofill across sites.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (savedGoogleAccounts.isNotEmpty()) {
                        Text(
                            "Signed-In Google Accounts (${savedGoogleAccounts.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        savedGoogleAccounts.forEach { acc ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        onMarkVerified(acc.email)
                                        showVerifyDialog = false
                                        openUrlInActiveTab("https://myaccount.google.com/", "Google Account")
                                    },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        if (acc.displayName.isNotBlank()) {
                                            Text(acc.displayName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(acc.email, style = MonoMetricStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { onRemoveGoogleAccount(acc.email) }) {
                                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Remove saved account", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            showVerifyDialog = false
                            val googleUrl = if (savedGoogleAccounts.isNotEmpty()) {
                                "https://accounts.google.com/AddSession"
                            } else {
                                "https://accounts.google.com/"
                            }
                            openUrlInActiveTab(googleUrl, "Google Sign-In")
                        },
                        modifier = Modifier.fillMaxWidth().testTag("account_google_signin_button")
                    ) {
                        Icon(Icons.Outlined.VerifiedUser, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (savedGoogleAccounts.isNotEmpty()) "Add Google Account" else "Sign in with Google")
                    }
                    OutlinedButton(
                        onClick = {
                            showVerifyDialog = false
                            openUrlInActiveTab(activeLoginUrl, "${activeOrigin?.displayName ?: "Site"} Sign-In")
                        },
                        modifier = Modifier.fillMaxWidth().testTag("account_platform_signin_button")
                    ) {
                        Text("Sign in to ${activeOrigin?.displayName ?: "TikTok"}")
                    }
                    TextButton(
                        onClick = {
                            showVerifyDialog = false
                            onOpenSettings()
                        },
                        modifier = Modifier.fillMaxWidth().testTag("account_manage_passwords_button")
                    ) {
                        Text("Manage Saved Passwords ($savedLoginsCount)")
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    OutlinedTextField(
                        value = handleText,
                        onValueChange = { handleText = it },
                        label = { Text("Account label (e.g., @mybrand)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onMarkVerified(handleText.ifBlank { "@verified" })
                    showVerifyDialog = false
                }) { Text("Save Label") }
            },
            dismissButton = {
                Row {
                    if (sessionState.accountHint != "Not verified") {
                        TextButton(onClick = {
                            showVerifyDialog = false
                            showClearConfirm = true
                        }) { Text("Sign Out", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { showVerifyDialog = false }) { Text("Close") }
                }
            }
        )
    }
}

private fun enqueueSystemDownload(context: Context, url: String, filename: String, mimeType: String) {
    if (!OriginValidator.isPublicHttpsUrl(url)) return
    runCatching {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(filename)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
        if (mimeType.isNotBlank()) request.setMimeType(mimeType)
        dm.enqueue(request)
    }
}

@Composable
private fun ShortcutTile(
    label: String,
    badgeLetter: String,
    accentColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.size(52.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = badgeLetter,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = accentColor
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun platformAccentColor(platformKey: String): Color = when (platformKey) {
    "tiktok" -> MaterialTheme.colorScheme.primary
    "instagram" -> Color(0xFFE1306C)
    "x" -> MaterialTheme.colorScheme.onSurface
    "bluesky" -> Color(0xFF0085FF)
    "linkedin" -> Color(0xFF0A66C2)
    else -> MaterialTheme.colorScheme.secondary
}

@Composable
private fun AddOriginDialog(
    onDismiss: () -> Unit,
    onConfirm: (label: String, url: String, onError: (String) -> Unit) -> Unit
) {
    var label by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Custom HTTPS Origin") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Only public HTTPS domains are accepted. Localhost, private IPs, and HTTP links are blocked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display Name (e.g., Threads)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = "" },
                    label = { Text("HTTPS URL (e.g., https://www.threads.net)") },
                    singleLine = true,
                    isError = error.isNotEmpty(),
                    supportingText = if (error.isNotEmpty()) { { Text(error) } } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(label, url) { error = it } }) { Text("Add Origin") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
