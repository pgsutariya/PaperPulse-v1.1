package com.example.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.cloud.CloudAuthUser
import com.example.data.cloud.CloudSyncSummary
import com.example.data.cloud.StrategySyncProfileDoc
import com.example.ui.theme.LocalTradingColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
fun CloudSyncSectionCard(
    summary: CloudSyncSummary,
    authBusy: Boolean,
    onSignIn: (Context) -> Unit,
    onSwitchGoogleAccount: (Context) -> Unit,
    onSignOut: () -> Unit,
    onBackupNow: (String) -> Unit,
    onRestoreNow: () -> Unit,
    onActivateProfile: (StrategySyncProfileDoc) -> Unit,
    modifier: Modifier = Modifier,
    onToggleAutoSync: ((Boolean) -> Unit)? = null
) {
    val tradingColors = LocalTradingColors.current
    val context = LocalContext.current
    val user = summary.user

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("cloud_sync_section_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        if (user == null) {
            CloudAuthGateContent(
                authBusy = authBusy || summary.isBusy,
                errorMessage = summary.errorMessage,
                onSignIn = { onSignIn(context) }
            )
        } else {
            key(user.uid) {
                CloudSyncAuthenticatedContent(
                    user = user,
                    summary = summary,
                    authBusy = authBusy,
                    onSwitchGoogleAccount = { onSwitchGoogleAccount(context) },
                    onSignOut = onSignOut,
                    onBackupNow = onBackupNow,
                    onRestoreNow = onRestoreNow,
                    onActivateProfile = onActivateProfile,
                    onToggleAutoSync = onToggleAutoSync
                )
            }
        }
    }
}

@Composable
private fun CloudAuthGateContent(
    authBusy: Boolean,
    errorMessage: String?,
    onSignIn: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AccountCircle,
                contentDescription = "Cloud Backup & Multi-Account Sync",
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "CROSS-DEVICE CLOUD BACKUP & SYNC",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "Sign in with Google to back up trade journals, OTE/EMA strategy presets, and risk guardrails across devices or switch desk accounts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tradingColors.bearishContainer
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = tradingColors.bearish,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
        Button(
            onClick = onSignIn,
            enabled = !authBusy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("google_sign_in_button")
        ) {
            if (authBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("Signing in with Google…")
            } else {
                Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Sign in with Google", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudSyncAuthenticatedContent(
    user: CloudAuthUser,
    summary: CloudSyncSummary,
    authBusy: Boolean,
    onSwitchGoogleAccount: () -> Unit,
    onSignOut: () -> Unit,
    onBackupNow: (String) -> Unit,
    onRestoreNow: () -> Unit,
    onActivateProfile: (StrategySyncProfileDoc) -> Unit,
    onToggleAutoSync: ((Boolean) -> Unit)?
) {
    val tradingColors = LocalTradingColors.current
    var profileInput by remember(user.uid, summary.activeAccountLabel) {
        mutableStateOf(summary.activeAccountLabel.ifBlank { "Primary Desk" })
    }
    val isBusy = authBusy || summary.isBusy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudDone,
                    contentDescription = "Connected to Google Cloud Sync",
                    tint = tradingColors.bullish
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = user.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = user.email.ifBlank { "Signed-in Google Account" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = tradingColors.bullishContainer
            ) {
                Text(
                    text = "${summary.backedUpJournalCount} trades synced",
                    style = MaterialTheme.typography.labelSmall,
                    color = tradingColors.bullish,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        summary.lastSyncedMillis?.let { ts ->
            Text(
                text = "Last cloud snapshot: ${formatCloudIst(ts)} IST • Active desk: ${summary.activeAccountLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (onToggleAutoSync != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Real-Time Auto Cloud Sync",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Status: ${summary.autoSyncStatusLabel} • Pushes new trades & settings automatically",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (summary.autoSyncEnabled) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = summary.autoSyncEnabled,
                        onCheckedChange = onToggleAutoSync,
                        modifier = Modifier.testTag("cloud_auto_sync_switch")
                    )
                }
            }
        }

        OutlinedTextField(
            value = profileInput,
            onValueChange = { profileInput = it.take(40) },
            label = { Text("Desk / Account Profile Name") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cloud_profile_name_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onBackupNow(profileInput) },
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cloud_backup_now_button")
            ) {
                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (summary.isBusy) "Syncing…" else "Backup Now")
            }
            OutlinedButton(
                onClick = onRestoreNow,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cloud_restore_now_button")
            ) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restore")
            }
        }

        if (summary.profiles.isNotEmpty()) {
            HorizontalDivider(color = tradingColors.border)
            Text(
                text = "Synced Desk Profiles (${summary.profiles.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                summary.profiles.forEach { profile ->
                    val selected = profile.profileName.equals(summary.activeAccountLabel, ignoreCase = true)
                    FilterChip(
                        selected = selected,
                        enabled = !isBusy,
                        onClick = { onActivateProfile(profile) },
                        label = { Text(profile.profileName) }
                    )
                }
            }
        }

        summary.statusMessage?.let { msg ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tradingColors.bullishContainer
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = tradingColors.bullish,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        summary.errorMessage?.let { err ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tradingColors.bearishContainer
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = tradingColors.bearish,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onSwitchGoogleAccount,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cloud_switch_account_button")
            ) {
                Icon(Icons.Rounded.SwitchAccount, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Switch Account")
            }
            OutlinedButton(
                onClick = onSignOut,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cloud_sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sign Out")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudSyncBottomSheet(
    summary: CloudSyncSummary,
    authBusy: Boolean,
    onDismiss: () -> Unit,
    onSignIn: (Context) -> Unit,
    onSwitchGoogleAccount: (Context) -> Unit,
    onSignOut: () -> Unit,
    onBackupNow: (String) -> Unit,
    onRestoreNow: () -> Unit,
    onActivateProfile: (StrategySyncProfileDoc) -> Unit,
    onToggleAutoSync: ((Boolean) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CloudSyncSectionCard(
                summary = summary,
                authBusy = authBusy,
                onSignIn = onSignIn,
                onSwitchGoogleAccount = onSwitchGoogleAccount,
                onSignOut = onSignOut,
                onBackupNow = onBackupNow,
                onRestoreNow = onRestoreNow,
                onActivateProfile = onActivateProfile,
                onToggleAutoSync = onToggleAutoSync
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun formatCloudIst(millis: Long): String {
    val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("en-IN")).apply {
        timeZone = TimeZone.getTimeZone("Asia/Kolkata")
    }
    return fmt.format(Date(millis))
}
