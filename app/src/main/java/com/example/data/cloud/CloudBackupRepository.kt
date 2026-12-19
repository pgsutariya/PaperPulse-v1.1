package com.example.data.cloud

import android.util.Log
import com.example.data.local.TradeJournalDao
import com.example.data.local.TradeJournalEntity
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.signal.SignalRepository
import com.example.domain.analysis.AiRenkoConfig
import com.example.domain.analysis.OteFibConfig
import com.example.domain.analysis.PullbackSniperConfig
import com.example.domain.analysis.RenkoPriceSource
import com.example.domain.analysis.StrategyCalibrationConfig
import com.example.domain.model.ExitReason
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.domain.strategy.RiskGuardrailConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

data class CloudRestoreResult(
    val restoredJournalEntries: Int,
    val appliedProfileName: String?
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Singleton
class CloudBackupRepository @Inject constructor(
    private val firebaseAuth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val tradeJournalDao: TradeJournalDao,
    private val prefsRepository: TradingPreferencesRepository,
    private val signalRepository: SignalRepository,
    private val appScope: CoroutineScope
) {
    companion object {
        private const val TAG = "CloudBackupRepository"
        private const val MAX_BATCH_WRITES = 350
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val currentUserFlow: StateFlow<CloudAuthUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            trySend(auth.currentUser?.toCloudAuthUser())
        }
        firebaseAuth.addAuthStateListener(listener)
        trySend(firebaseAuth.currentUser?.toCloudAuthUser())
        awaitClose { firebaseAuth.removeAuthStateListener(listener) }
    }.stateIn(
        scope = appScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = firebaseAuth.currentUser?.toCloudAuthUser()
    )

    private val _busy = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _autoSyncStatusLabel = MutableStateFlow("Off")

    init {
        appScope.launch {
            prefsRepository.autoCloudSyncEnabledFlow.collectLatest { enabled ->
                if (!enabled) {
                    _autoSyncStatusLabel.value = "Off"
                    return@collectLatest
                }
                _autoSyncStatusLabel.value = if (currentUserFlow.value != null) "Live Synced" else "Sign in needed"
                combine(
                    tradeJournalDao.observeAll().map { it.size to (it.firstOrNull()?.closedAtMillis ?: 0L) },
                    prefsRepository.riskGuardrailConfigFlow,
                    prefsRepository.autoPaperTradeConfigFlow,
                    signalRepository.calibrationConfig
                ) { journalSig, risk, auto, cal ->
                    listOf(journalSig, risk, auto, cal).hashCode()
                }
                    .drop(1)
                    .debounce(3_500L)
                    .collect {
                        if (firebaseAuth.currentUser != null) {
                            pushRealtimeAutoSnapshot()
                        } else {
                            _autoSyncStatusLabel.value = "Sign in needed"
                        }
                    }
            }
        }
    }

    private val userAccountDocFlow: Flow<UserSyncAccountDoc?> = currentUserFlow.flatMapLatest { user ->
        if (user == null) {
            flowOf(null)
        } else {
            callbackFlow {
                val reg = firestore.collection("users")
                    .document(user.uid)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            Log.w(TAG, "User sync profile listener error: ${err.code}", err)
                            trySend(null)
                            return@addSnapshotListener
                        }
                        trySend(snap?.toObject(UserSyncAccountDoc::class.java))
                    }
                awaitClose { reg.remove() }
            }
        }
    }

    private val strategyProfilesFlow: Flow<List<StrategySyncProfileDoc>> = currentUserFlow.flatMapLatest { user ->
        if (user == null) {
            flowOf(emptyList())
        } else {
            callbackFlow {
                val reg = firestore.collection("users")
                    .document(user.uid)
                    .collection("strategy_profiles")
                    .orderBy("updatedAt", Query.Direction.DESCENDING)
                    .limit(12)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            Log.w(TAG, "Strategy profiles listener error: ${err.code}", err)
                            trySend(emptyList())
                            return@addSnapshotListener
                        }
                        val list = snap?.documents
                            ?.mapNotNull { it.toObject(StrategySyncProfileDoc::class.java) }
                            ?: emptyList()
                        trySend(list)
                    }
                awaitClose { reg.remove() }
            }
        }
    }

    private val syncFlagsFlow = combine(
        _busy,
        _statusMessage,
        _errorMessage,
        prefsRepository.autoCloudSyncEnabledFlow,
        _autoSyncStatusLabel
    ) { busy, statusMsg, errorMsg, autoEnabled, autoLabel ->
        SyncFlags(busy, statusMsg, errorMsg, autoEnabled, autoLabel)
    }

    val syncSummary: StateFlow<CloudSyncSummary> = combine(
        currentUserFlow,
        userAccountDocFlow,
        strategyProfilesFlow,
        syncFlagsFlow
    ) { user, doc, profiles, flags ->
        CloudSyncSummary(
            user = user,
            activeAccountLabel = doc?.activeAccountLabel ?: "Primary Desk",
            backedUpJournalCount = doc?.backupCount ?: 0,
            lastSyncedMillis = doc?.updatedAt?.time,
            profiles = profiles,
            isBusy = flags.busy,
            statusMessage = flags.statusMessage,
            errorMessage = flags.errorMessage,
            autoSyncEnabled = flags.autoSyncEnabled,
            autoSyncStatusLabel = if (flags.autoSyncEnabled) flags.autoSyncStatusLabel else "Off"
        )
    }.stateIn(
        scope = appScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = CloudSyncSummary(user = firebaseAuth.currentUser?.toCloudAuthUser())
    )

    suspend fun setAutoSyncEnabled(enabled: Boolean) {
        prefsRepository.updateAutoCloudSyncEnabled(enabled)
        if (enabled && firebaseAuth.currentUser != null) {
            pushRealtimeAutoSnapshot()
        } else if (!enabled) {
            _autoSyncStatusLabel.value = "Off"
        }
    }

    private suspend fun pushRealtimeAutoSnapshot() {
        val activeLabel = syncSummary.value.activeAccountLabel.ifBlank { "Primary Desk" }
        _autoSyncStatusLabel.value = "Syncing..."
        val result = backupAllLocalData(profileName = activeLabel, silent = true)
        _autoSyncStatusLabel.value = if (result.isSuccess) "Live Synced" else "Retry Pending"
    }

    fun clearFeedback() {
        _statusMessage.value = null
        _errorMessage.value = null
    }

    fun reportError(message: String) {
        _errorMessage.value = message
    }

    suspend fun syncUserProfile(): Result<Unit> {
        val user = firebaseAuth.currentUser?.toCloudAuthUser()
            ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            val userRef = firestore.collection("users").document(user.uid)
            val existing = runCatching { userRef.get().awaitTask() }.getOrNull()
            val currentLabel = existing?.getString("activeAccountLabel")?.takeIf { it.isNotBlank() } ?: "Primary Desk"
            val currentCount = existing?.getLong("backupCount")?.toInt() ?: 0
            userRef.set(
                mapOf(
                    "uid" to user.uid,
                    "email" to user.email.take(200),
                    "displayName" to user.displayName.take(120),
                    "activeAccountLabel" to currentLabel,
                    "backupCount" to currentCount,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitTask()
            _statusMessage.value = "Signed in as ${user.email.ifBlank { user.displayName }}"
            Result.success(Unit)
        } catch (err: Throwable) {
            val friendly = mapFirestoreFailure(err)
            _errorMessage.value = friendly
            Result.failure(IllegalStateException(friendly, err))
        }
    }

    suspend fun backupAllLocalData(
        profileName: String = "Primary Desk",
        silent: Boolean = false
    ): Result<Int> {
        val user = firebaseAuth.currentUser?.toCloudAuthUser()
            ?: return Result.failure(IllegalStateException("Sign in with Google before backing up to cloud."))

        val cleanProfileName = profileName.trim().ifBlank { "Primary Desk" }.take(80)
        val profileDocId = cleanProfileName
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "primary_desk" }

        if (!silent) {
            _busy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
        }
        return try {
            val entries = withContext(Dispatchers.IO) { tradeJournalDao.getAllOnce() }
            val riskCfg = prefsRepository.getRiskGuardrailConfig()
            val autoCfg = prefsRepository.getAutoPaperTradeConfig()
            val calCfg = signalRepository.calibrationConfig.value

            val userRef = firestore.collection("users").document(user.uid)
            val userPayload = mapOf(
                "uid" to user.uid,
                "email" to user.email.take(200),
                "displayName" to user.displayName.take(120),
                "activeAccountLabel" to cleanProfileName,
                "backupCount" to entries.size,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            userRef.set(userPayload).awaitTask()

            // Sync journal backups in batches respecting Firestore 500-op batch ceiling
            val limitedEntries = entries.take(600)
            limitedEntries.chunked(MAX_BATCH_WRITES).forEach { chunk ->
                val batch = firestore.batch()
                chunk.forEach { entity ->
                    val entryRef = userRef.collection("journal_backups").document(entity.id)
                    val payload = mapOf(
                        "uid" to user.uid,
                        "entryId" to entity.id,
                        "symbol" to entity.symbol.take(40),
                        "segment" to entity.segment.name.take(30),
                        "instrumentType" to entity.instrumentType.name,
                        "side" to entity.side.name,
                        "productType" to entity.productType.name,
                        "quantity" to entity.quantity.coerceAtLeast(1),
                        "lotSize" to entity.lotSize.coerceAtLeast(1),
                        "entryPrice" to entity.entryPrice.toPlainString().take(40),
                        "exitPrice" to entity.exitPrice.toPlainString().take(40),
                        "grossPnl" to entity.grossPnl.toPlainString().take(40),
                        "charges" to entity.charges.toPlainString().take(40),
                        "netPnl" to entity.netPnl.toPlainString().take(40),
                        "exitReason" to entity.exitReason.name.take(40),
                        "strategyTagsCsv" to entity.tagsCsv.take(290),
                        "notes" to entity.notes.take(1950),
                        "openedAtMillis" to entity.openedAtMillis,
                        "closedAtMillis" to entity.closedAtMillis.coerceAtLeast(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    batch.set(entryRef, payload)
                }
                batch.commit().awaitTask()
            }

            // Upsert strategy & risk profile preserving createdAt on updates
            val profileRef = userRef.collection("strategy_profiles").document(profileDocId)
            val existingProfile = profileRef.get().awaitTask()
            val calJson = encodeCalibrationJson(calCfg).take(3950)
            val riskJson = json.encodeToString(RiskGuardrailConfig.serializer(), riskCfg).take(3950)
            val autoJson = json.encodeToString(AutoPaperTradeConfig.serializer(), autoCfg).take(3950)

            if (existingProfile.exists()) {
                profileRef.update(
                    mapOf(
                        "uid" to user.uid,
                        "profileName" to cleanProfileName,
                        "calibrationJson" to calJson,
                        "riskConfigJson" to riskJson,
                        "autoTradeJson" to autoJson,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            } else {
                profileRef.set(
                    mapOf(
                        "uid" to user.uid,
                        "profileName" to cleanProfileName,
                        "calibrationJson" to calJson,
                        "riskConfigJson" to riskJson,
                        "autoTradeJson" to autoJson,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            }

            if (!silent) {
                _statusMessage.value = "Synced ${limitedEntries.size} journal trades & \"$cleanProfileName\" profile to Cloud."
            }
            Result.success(limitedEntries.size)
        } catch (err: Throwable) {
            val friendly = mapFirestoreFailure(err)
            if (!silent) _errorMessage.value = friendly
            Result.failure(IllegalStateException(friendly, err))
        } finally {
            if (!silent) _busy.value = false
        }
    }

    suspend fun restoreFromCloud(
        targetProfileId: String? = null
    ): Result<CloudRestoreResult> {
        val user = firebaseAuth.currentUser?.toCloudAuthUser()
            ?: return Result.failure(IllegalStateException("Sign in with Google before restoring cloud backups."))

        _busy.value = true
        _errorMessage.value = null
        _statusMessage.value = null
        return try {
            val userRef = firestore.collection("users").document(user.uid)
            val journalSnap = userRef.collection("journal_backups")
                .orderBy("closedAtMillis", Query.Direction.DESCENDING)
                .limit(400)
                .get()
                .awaitTask()

            val docs = journalSnap.documents.mapNotNull { it.toObject(JournalBackupDoc::class.java) }
            val restoredEntities = docs.map { it.toLocalEntity() }
            withContext(Dispatchers.IO) {
                restoredEntities.forEach { entity ->
                    tradeJournalDao.insert(entity)
                }
            }

            val profilesSnap = userRef.collection("strategy_profiles")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(12)
                .get()
                .awaitTask()
            val profiles = profilesSnap.documents.mapNotNull { it.toObject(StrategySyncProfileDoc::class.java) }
            val chosenProfile = targetProfileId?.let { id -> profiles.firstOrNull { it.id == id } }
                ?: profiles.firstOrNull()

            if (chosenProfile != null) {
                applyStrategyProfileLocally(chosenProfile)
                userRef.update(
                    mapOf(
                        "activeAccountLabel" to chosenProfile.profileName.take(80),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            }

            val msg = buildString {
                append("Restored ${restoredEntities.size} journal trades")
                if (chosenProfile != null) {
                    append(" and applied profile \"${chosenProfile.profileName}\"")
                }
                append(".")
            }
            _statusMessage.value = msg
            Result.success(CloudRestoreResult(restoredEntities.size, chosenProfile?.profileName))
        } catch (err: Throwable) {
            val friendly = mapFirestoreFailure(err)
            _errorMessage.value = friendly
            Result.failure(IllegalStateException(friendly, err))
        } finally {
            _busy.value = false
        }
    }

    suspend fun activateCloudProfile(profile: StrategySyncProfileDoc): Result<Unit> {
        val user = firebaseAuth.currentUser?.toCloudAuthUser()
            ?: return Result.failure(IllegalStateException("Sign in first."))
        _busy.value = true
        _errorMessage.value = null
        return try {
            applyStrategyProfileLocally(profile)
            firestore.collection("users").document(user.uid).set(
                mapOf(
                    "uid" to user.uid,
                    "email" to user.email.take(200),
                    "displayName" to user.displayName.take(120),
                    "activeAccountLabel" to profile.profileName.take(80),
                    "backupCount" to syncSummary.value.backedUpJournalCount,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitTask()
            _statusMessage.value = "Switched desk profile to \"${profile.profileName}\"."
            Result.success(Unit)
        } catch (err: Throwable) {
            val friendly = mapFirestoreFailure(err)
            _errorMessage.value = friendly
            Result.failure(IllegalStateException(friendly, err))
        } finally {
            _busy.value = false
        }
    }

    private suspend fun applyStrategyProfileLocally(profile: StrategySyncProfileDoc) {
        runCatching {
            decodeCalibrationJson(profile.calibrationJson)
        }.getOrNull()?.let { cal ->
            signalRepository.updateCalibrationConfig(cal)
        }
        runCatching {
            json.decodeFromString(RiskGuardrailConfig.serializer(), profile.riskConfigJson)
        }.getOrNull()?.let { risk ->
            prefsRepository.updateRiskGuardrailConfig(risk)
        }
        runCatching {
            json.decodeFromString(AutoPaperTradeConfig.serializer(), profile.autoTradeJson)
        }.getOrNull()?.let { auto ->
            prefsRepository.updateAutoPaperTradeConfig(auto)
        }
    }

    private fun mapFirestoreFailure(err: Throwable): String {
        val ffe = err as? FirebaseFirestoreException
        return when (ffe?.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Cloud permission denied. Please sign in with the matching Google account."
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Cloud Firestore is temporarily unreachable. Check network connection and retry."
            else -> err.message ?: "Cloud sync operation failed."
        }
    }

    internal fun encodeCalibrationJson(cfg: StrategyCalibrationConfig): String {
        val obj = JSONObject()
        val renko = JSONObject().apply {
            put("brickSizeMultiplier", cfg.renkoConfig.brickSizeMultiplier)
            put("atrSensitivity", cfg.renkoConfig.atrSensitivity)
            put("atrPeriod", cfg.renkoConfig.atrPeriod)
            put("adaptiveMode", cfg.renkoConfig.adaptiveMode)
            put("priceSource", cfg.renkoConfig.priceSource.name)
            put("ignoreFormingLastBar", cfg.renkoConfig.ignoreFormingLastBar)
        }
        val sniper = JSONObject().apply {
            put("minConfidenceScore", cfg.sniperConfig.minConfidenceScore)
            put("bandToleranceMultiplier", cfg.sniperConfig.bandToleranceMultiplier)
        }
        val ote = JSONObject().apply {
            put("fibLow", cfg.oteFibConfig.fibLow)
            put("fibMid", cfg.oteFibConfig.fibMid)
            put("fibHigh", cfg.oteFibConfig.fibHigh)
            put("riskRewardRatio", cfg.oteFibConfig.riskRewardRatio)
            put("requireTrendFilter", cfg.oteFibConfig.requireTrendFilter)
            put("minEngulfingBodyRatio", cfg.oteFibConfig.minEngulfingBodyRatio)
            put("lookbackDays", cfg.oteFibConfig.lookbackDays)
        }
        obj.put("renko", renko)
        obj.put("sniper", sniper)
        obj.put("ote", ote)
        return obj.toString()
    }

    internal fun decodeCalibrationJson(raw: String): StrategyCalibrationConfig {
        val obj = JSONObject(raw)
        val renkoObj = obj.optJSONObject("renko")
        val sniperObj = obj.optJSONObject("sniper")
        val oteObj = obj.optJSONObject("ote")

        val renko = if (renkoObj != null) {
            AiRenkoConfig(
                brickSizeMultiplier = renkoObj.optDouble("brickSizeMultiplier", 0.50),
                atrSensitivity = renkoObj.optDouble("atrSensitivity", 3.0),
                atrPeriod = renkoObj.optInt("atrPeriod", 14),
                adaptiveMode = renkoObj.optBoolean("adaptiveMode", true),
                priceSource = runCatching {
                    RenkoPriceSource.valueOf(renkoObj.optString("priceSource", "CLOSE"))
                }.getOrDefault(RenkoPriceSource.CLOSE),
                ignoreFormingLastBar = renkoObj.optBoolean("ignoreFormingLastBar", false)
            )
        } else AiRenkoConfig()

        val sniper = if (sniperObj != null) {
            PullbackSniperConfig(
                minConfidenceScore = sniperObj.optInt("minConfidenceScore", 62),
                bandToleranceMultiplier = sniperObj.optDouble("bandToleranceMultiplier", 1.0)
            )
        } else PullbackSniperConfig()

        val ote = if (oteObj != null) {
            OteFibConfig(
                fibLow = oteObj.optDouble("fibLow", 0.618),
                fibMid = oteObj.optDouble("fibMid", 0.705),
                fibHigh = oteObj.optDouble("fibHigh", 0.790),
                riskRewardRatio = oteObj.optDouble("riskRewardRatio", 2.0),
                requireTrendFilter = oteObj.optBoolean("requireTrendFilter", true),
                minEngulfingBodyRatio = oteObj.optDouble("minEngulfingBodyRatio", 0.45),
                lookbackDays = oteObj.optInt("lookbackDays", 5)
            ).sanitized()
        } else OteFibConfig()

        return StrategyCalibrationConfig(
            renkoConfig = renko,
            sniperConfig = sniper,
            oteFibConfig = ote
        )
    }

    private data class SyncFlags(
        val busy: Boolean,
        val statusMessage: String?,
        val errorMessage: String?,
        val autoSyncEnabled: Boolean,
        val autoSyncStatusLabel: String
    )
}

private fun JournalBackupDoc.toLocalEntity(): TradeJournalEntity {
    val seg = runCatching { MarketSegment.valueOf(segment) }.getOrDefault(MarketSegment.NSE)
    val instType = runCatching { InstrumentType.valueOf(instrumentType) }.getOrDefault(InstrumentType.STOCK)
    val orderSide = runCatching { OrderSide.valueOf(side) }.getOrDefault(OrderSide.BUY)
    val prodType = runCatching { ProductType.valueOf(productType) }.getOrDefault(ProductType.INTRADAY)
    val reason = runCatching { ExitReason.valueOf(exitReason) }.getOrDefault(ExitReason.MANUAL_EXIT)
    return TradeJournalEntity(
        id = entryId.ifBlank { id },
        symbol = symbol,
        segment = seg,
        instrumentType = instType,
        side = orderSide,
        productType = prodType,
        quantity = quantity.coerceAtLeast(1),
        entryPrice = entryPrice.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        exitPrice = exitPrice.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        grossPnl = grossPnl.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        charges = charges.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        netPnl = netPnl.toBigDecimalOrNull() ?: BigDecimal.ZERO,
        exitReason = reason,
        notes = notes,
        openedAtMillis = openedAtMillis,
        closedAtMillis = closedAtMillis,
        lotSize = lotSize.coerceAtLeast(1),
        brokerage = BigDecimal.ZERO,
        sttCtt = BigDecimal.ZERO,
        exchangeCharges = BigDecimal.ZERO,
        sebiCharges = BigDecimal.ZERO,
        stampDuty = BigDecimal.ZERO,
        gst = BigDecimal.ZERO,
        tagsCsv = strategyTagsCsv
    )
}
