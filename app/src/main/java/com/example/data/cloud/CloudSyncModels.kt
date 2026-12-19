package com.example.data.cloud

import androidx.annotation.Keep
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Date
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}

data class CloudAuthUser(
    val uid: String,
    val email: String,
    val displayName: String,
    val photoUrl: String? = null
)

@Keep
@IgnoreExtraProperties
data class UserSyncAccountDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val activeAccountLabel: String = "Primary Desk",
    val backupCount: Int = 0,
    @ServerTimestamp val updatedAt: Date? = null
)

@Keep
@IgnoreExtraProperties
data class JournalBackupDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val entryId: String = "",
    val symbol: String = "",
    val segment: String = "",
    val instrumentType: String = "",
    val side: String = "BUY",
    val productType: String = "INTRADAY",
    val quantity: Int = 1,
    val lotSize: Int = 1,
    val entryPrice: String = "0",
    val exitPrice: String = "0",
    val grossPnl: String = "0",
    val charges: String = "0",
    val netPnl: String = "0",
    val exitReason: String = "MANUAL_EXIT",
    val strategyTagsCsv: String = "",
    val notes: String = "",
    val openedAtMillis: Long = 0L,
    val closedAtMillis: Long = 0L,
    @ServerTimestamp val updatedAt: Date? = null
)

@Keep
@IgnoreExtraProperties
data class StrategySyncProfileDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val profileName: String = "Primary Desk",
    val calibrationJson: String = "{}",
    val riskConfigJson: String = "{}",
    val autoTradeJson: String = "{}",
    @ServerTimestamp val createdAt: Date? = null,
    @ServerTimestamp val updatedAt: Date? = null
)

data class CloudSyncSummary(
    val user: CloudAuthUser? = null,
    val activeAccountLabel: String = "Primary Desk",
    val backedUpJournalCount: Int = 0,
    val lastSyncedMillis: Long? = null,
    val profiles: List<StrategySyncProfileDoc> = emptyList(),
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val autoSyncEnabled: Boolean = false,
    val autoSyncStatusLabel: String = "Off"
)
