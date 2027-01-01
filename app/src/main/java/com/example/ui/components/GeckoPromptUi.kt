package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.security.SavedLoginVault
import com.example.ui.theme.MonoMetricStyle
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

sealed class ActiveGeckoPrompt {
    private val settled = java.util.concurrent.atomic.AtomicBoolean(false)

    internal fun settle(
        targetResult: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>,
        response: GeckoSession.PromptDelegate.PromptResponse
    ) {
        if (settled.compareAndSet(false, true)) {
            runCatching { targetResult.complete(response) }
        }
    }

    abstract fun dismissPending()

    data class LoginSave(
        val prompt: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class LoginSelect(
        val prompt: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class FedCmProvider(
        val prompt: GeckoSession.PromptDelegate.IdentityCredential.ProviderSelectorPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class FedCmAccount(
        val prompt: GeckoSession.PromptDelegate.IdentityCredential.AccountSelectorPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class FedCmPrivacy(
        val prompt: GeckoSession.PromptDelegate.IdentityCredential.PrivacyPolicyPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.confirm(false))
    }

    data class Alert(
        val prompt: GeckoSession.PromptDelegate.AlertPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class ConfirmButton(
        val prompt: GeckoSession.PromptDelegate.ButtonPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() =
            settle(result, prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
    }

    data class TextInput(
        val prompt: GeckoSession.PromptDelegate.TextPrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }

    data class Choice(
        val prompt: GeckoSession.PromptDelegate.ChoicePrompt,
        val result: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>
    ) : ActiveGeckoPrompt() {
        override fun dismissPending() = settle(result, prompt.dismiss())
    }
}

internal fun createSessionFlowPromptDelegate(
    controller: GeckoBrowserController,
    savedLoginVault: SavedLoginVault?,
    onShowPrompt: (ActiveGeckoPrompt) -> Unit
): GeckoSession.PromptDelegate = object : GeckoSession.PromptDelegate {

    override fun onPopupPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.PopupPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val allow = controller.isAllowed(prompt.targetUri)
        return GeckoResult.fromValue(prompt.confirm(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY))
    }

    override fun onLoginSave(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val option = prompt.options.firstOrNull()
        val entry = option?.value
        val origin = entry?.origin?.ifBlank { controller.currentUrl }.orEmpty()
        if (entry == null || entry.password.isBlank() || savedLoginVault?.isNeverSaveHost(origin) == true) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.LoginSave(prompt, res))
        return res
    }

    override fun onLoginSelect(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        if (prompt.options.isEmpty()) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.LoginSelect(prompt, res))
        return res
    }

    override fun onSelectIdentityCredentialProvider(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.IdentityCredential.ProviderSelectorPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        if (prompt.providers.isEmpty()) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        if (prompt.providers.size == 1) {
            return GeckoResult.fromValue(prompt.confirm(0))
        }
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.FedCmProvider(prompt, res))
        return res
    }

    override fun onSelectIdentityCredentialAccount(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.IdentityCredential.AccountSelectorPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        if (prompt.accounts.isEmpty()) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        prompt.accounts.forEach { acc ->
            if (acc.email.isNotBlank()) {
                savedLoginVault?.recordGoogleAccount(acc.email, acc.name)
            }
        }
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.FedCmAccount(prompt, res))
        return res
    }

    override fun onShowPrivacyPolicyIdentityCredential(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.IdentityCredential.PrivacyPolicyPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.FedCmPrivacy(prompt, res))
        return res
    }

    override fun onAlertPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.AlertPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.Alert(prompt, res))
        return res
    }

    override fun onButtonPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.ButtonPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.ConfirmButton(prompt, res))
        return res
    }

    override fun onTextPrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.TextPrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.TextInput(prompt, res))
        return res
    }

    override fun onChoicePrompt(
        session: GeckoSession,
        prompt: GeckoSession.PromptDelegate.ChoicePrompt
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        onShowPrompt(ActiveGeckoPrompt.Choice(prompt, res))
        return res
    }
}

@Composable
internal fun GeckoPromptHostDialogs(
    activePrompt: ActiveGeckoPrompt?,
    savedLoginVault: SavedLoginVault?,
    onDismissed: () -> Unit
) {
    when (activePrompt) {
        null -> Unit
        is ActiveGeckoPrompt.LoginSave -> {
            val option = activePrompt.prompt.options.firstOrNull()
            val entry = option?.value
            val siteHost = SavedLoginVault.extractHost(entry?.origin).orEmpty().ifBlank { "this site" }
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                icon = { Icon(Icons.Outlined.Key, contentDescription = null) },
                title = { Text("Save login for $siteHost?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Username: ${entry?.username?.ifBlank { "(Account)" }.orEmpty()}",
                            style = MonoMetricStyle
                        )
                        Text(
                            "Encrypted locally with Android Keystore AES-256-GCM so future sign-ins autofill in one tap.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (option != null) {
                            activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(option))
                        } else {
                            activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        }
                        onDismissed()
                    }) { Text("Save Login") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            entry?.origin?.let { savedLoginVault?.markNeverSaveHost(it) }
                            activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                            onDismissed()
                        }) { Text("Never") }
                        TextButton(onClick = {
                            activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                            onDismissed()
                        }) { Text("Not now") }
                    }
                }
            )
        }

        is ActiveGeckoPrompt.LoginSelect -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                icon = { Icon(Icons.Outlined.Key, contentDescription = null) },
                title = { Text("Sign in with saved account") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activePrompt.prompt.options.forEach { opt ->
                            val host = SavedLoginVault.extractHost(opt.value.origin).orEmpty()
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(opt))
                                        onDismissed()
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Outlined.AccountCircle, null, modifier = Modifier.size(22.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            opt.value.username.ifBlank { "Saved login" },
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (host.isNotBlank()) {
                                            Text(
                                                "$host · Tap to autofill",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.FedCmProvider -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                icon = { Icon(Icons.Outlined.VerifiedUser, contentDescription = null) },
                title = { Text("Choose sign-in provider") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        activePrompt.prompt.providers.forEachIndexed { idx, provider ->
                            OutlinedButton(
                                onClick = {
                                    activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(idx))
                                    onDismissed()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(provider.name.ifBlank { provider.domain })
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.FedCmAccount -> {
            val providerName = activePrompt.prompt.provider.name.ifBlank { activePrompt.prompt.provider.domain }
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                icon = { Icon(Icons.Outlined.VerifiedUser, contentDescription = null) },
                title = { Text("Sign in with $providerName") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Select an account already signed into the browser:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        activePrompt.prompt.accounts.forEachIndexed { idx, account ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (account.email.isNotBlank()) {
                                            savedLoginVault?.recordGoogleAccount(account.email, account.name)
                                        }
                                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(idx))
                                        onDismissed()
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Outlined.AccountCircle, null, modifier = Modifier.size(24.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        if (account.name.isNotBlank()) {
                                            Text(account.name, style = MaterialTheme.typography.titleSmall)
                                        }
                                        Text(
                                            account.email,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.FedCmPrivacy -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(false))
                    onDismissed()
                },
                title = { Text("Continue with ${activePrompt.prompt.providerDomain}?") },
                text = {
                    Text(
                        "Share your name, email address, and profile photo with ${activePrompt.prompt.host} to finish signing in.",
                        style = MaterialTheme.typography.bodySmall
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(true))
                        onDismissed()
                    }) { Text("Continue") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(false))
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.Alert -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                title = { Text(activePrompt.prompt.title.orEmpty().ifBlank { "Page Notice" }) },
                text = { Text(activePrompt.prompt.message.orEmpty()) },
                confirmButton = {
                    Button(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("OK") }
                }
            )
        }

        is ActiveGeckoPrompt.ConfirmButton -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                    onDismissed()
                },
                title = { Text(activePrompt.prompt.title.orEmpty().ifBlank { "Confirm" }) },
                text = { Text(activePrompt.prompt.message.orEmpty()) },
                confirmButton = {
                    Button(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                        onDismissed()
                    }) { Text("OK") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.TextInput -> {
            var value by remember(activePrompt) { mutableStateOf(activePrompt.prompt.defaultValue.orEmpty()) }
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                title = { Text(activePrompt.prompt.title.orEmpty().ifBlank { "Enter value" }) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!activePrompt.prompt.message.isNullOrBlank()) {
                            Text(activePrompt.prompt.message.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(value))
                        onDismissed()
                    }) { Text("OK") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }

        is ActiveGeckoPrompt.Choice -> {
            AlertDialog(
                onDismissRequest = {
                    activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                    onDismissed()
                },
                title = { Text(activePrompt.prompt.title.orEmpty().ifBlank { "Choose option" }) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        activePrompt.prompt.choices.filter { !it.separator }.forEach { choice ->
                            TextButton(
                                onClick = {
                                    activePrompt.settle(activePrompt.result, activePrompt.prompt.confirm(choice))
                                    onDismissed()
                                },
                                enabled = !choice.disabled,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    choice.label,
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (choice.selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        activePrompt.settle(activePrompt.result, activePrompt.prompt.dismiss())
                        onDismissed()
                    }) { Text("Cancel") }
                }
            )
        }
    }
}
