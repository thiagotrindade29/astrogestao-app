package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.CategoryEntity
import com.example.data.local.HouseholdUserEntity
import com.example.data.local.MarketCheckoutEntity
import com.example.data.local.MovementType
import com.example.data.local.ProductAliasEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StockMovementEntity
import com.example.data.nfce.NfceParser
import com.example.data.nfce.ParsedNfceItem
import com.example.data.nfce.ReceiptImageProcessor
import com.example.data.nfce.RegionalPortal
import com.example.data.nfce.SefazPortals
import com.example.data.remote.AppVersionConfigDoc
import com.example.data.remote.FirestoreAstroRepository
import com.example.data.remote.HouseholdDoc
import com.example.data.remote.PendingReplacement
import com.example.data.remote.unwrapFirestoreException
import com.example.data.repository.CheckoutItemsSerializer
import com.example.data.repository.PosCheckoutEntry
import com.example.data.repository.ProductMatcher
import com.example.data.repository.ProductNameSuggester
import com.example.data.repository.QuantityUnitHelper
import com.example.data.repository.ThemePreferencesRepository
import com.example.data.repository.VersionComparator
import com.example.notifications.LowStockNotificationHelper
import com.example.notifications.LowStockReminderPolicy
import com.example.notifications.WeeklyLowStockScheduler
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

private data class FilterState(
    val productSearchQuery: String = "",
    val selectedCategoryId: Long? = null,
    val onlyLowStock: Boolean = false,
    val movementFilterType: MovementType? = null
)

private sealed interface CloudDataState {
    data object Loading : CloudDataState
    data class Ready(
        val household: HouseholdDoc,
        val members: List<HouseholdUserEntity>,
        val categories: List<CategoryEntity>,
        val products: List<ProductEntity>,
        val aliases: List<ProductAliasEntity>,
        val movements: List<StockMovementEntity>,
        val checkouts: List<MarketCheckoutEntity>
    ) : CloudDataState

    data class Error(val message: String) : CloudDataState
}

private data class VersionAndPrefState(
    val isDarkMode: Boolean = false,
    val lowStockNotificationsEnabled: Boolean = true,
    val dismissedUpdateVersion: String = "",
    val remoteConfig: AppVersionConfigDoc? = null,
    val isCheckingUpdate: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class AstroViewModel(
    private val repository: FirestoreAstroRepository,
    private val prefs: ThemePreferencesRepository,
    private val localDb: AppDatabase,
    private val currentUserId: String,
    private val userEmail: String,
    private val userName: String
) : ViewModel() {

    private companion object {
        const val TAG = "AstroVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private val filterState = MutableStateFlow(FilterState())
    private val hasLocalMigration = MutableStateFlow(false)
    private val isSyncingWorkspace = MutableStateFlow(false)
    private val isDeletingAccount = MutableStateFlow(false)
    private val bootstrapError = MutableStateFlow<String?>(null)
    private val remoteVersionConfig = MutableStateFlow<AppVersionConfigDoc?>(null)
    private val isCheckingUpdate = MutableStateFlow(false)

    private val _nfceState = MutableStateFlow(NfceImportState())
    val nfceState: StateFlow<NfceImportState> = _nfceState.asStateFlow()

    private val _posState = MutableStateFlow(PosMarketState())
    val posState: StateFlow<PosMarketState> = _posState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var lastSyncedSignature: String? = null

    private val versionAndPrefState: Flow<VersionAndPrefState> = combine(
        prefs.isDarkMode,
        prefs.lowStockNotificationsEnabled,
        prefs.dismissedUpdateVersion,
        remoteVersionConfig,
        isCheckingUpdate
    ) { isDark, lowStockNotif, dismissedVersion, remoteCfg, checkingUpdate ->
        VersionAndPrefState(
            isDarkMode = isDark,
            lowStockNotificationsEnabled = lowStockNotif,
            dismissedUpdateVersion = dismissedVersion,
            remoteConfig = remoteCfg,
            isCheckingUpdate = checkingUpdate
        )
    }

    private fun <T> Flow<T>.unwrapOrFallback(fallback: T, label: String): Flow<T> = catch { error ->
        val firestoreError = error.unwrapFirestoreException()
        if (firestoreError !is FirebaseFirestoreException && error is CancellationException) {
            throw error
        }
        Log.w(TAG, "Erro ao observar $label: ${firestoreError.message}", firestoreError)
        emit(fallback)
    }

    private val cloudDataState: StateFlow<CloudDataState> = repository.observeUserProfile(currentUserId)
        .map { it?.activeHouseholdId.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { householdId ->
            if (householdId.isBlank()) {
                flowOf<CloudDataState>(CloudDataState.Loading)
            } else {
                combine(
                    repository.observeHousehold(householdId, currentUserId),
                    repository.observeMembers(householdId, currentUserId).unwrapOrFallback(emptyList(), "members"),
                    repository.observeCategories(householdId, currentUserId).unwrapOrFallback(emptyList(), "categories"),
                    repository.observeProducts(householdId, currentUserId).unwrapOrFallback(emptyList(), "products"),
                    repository.observeAliases(householdId, currentUserId).unwrapOrFallback(emptyList(), "aliases"),
                    repository.observeMovements(householdId, currentUserId).unwrapOrFallback(emptyList(), "movements"),
                    repository.observeCheckouts(householdId, currentUserId).unwrapOrFallback(emptyList(), "checkouts")
                ) { values ->
                    val household = values[0] as HouseholdDoc?
                    @Suppress("UNCHECKED_CAST")
                    if (household == null) {
                        CloudDataState.Loading
                    } else {
                        CloudDataState.Ready(
                            household = household,
                            members = values[1] as List<HouseholdUserEntity>,
                            categories = values[2] as List<CategoryEntity>,
                            products = values[3] as List<ProductEntity>,
                            aliases = values[4] as List<ProductAliasEntity>,
                            movements = values[5] as List<StockMovementEntity>,
                            checkouts = values[6] as List<MarketCheckoutEntity>
                        )
                    }
                }
                .catch { error ->
                    val firestoreError = error.unwrapFirestoreException()
                    if (firestoreError !is FirebaseFirestoreException && error is CancellationException) {
                        throw error
                    }
                    Log.w(TAG, "Erro ao observar casa $householdId", firestoreError)
                    emit(CloudDataState.Error(firestoreError.localizedMessage ?: "Falha ao sincronizar dados com a nuvem."))
                }
            }
        }
        .catch { error ->
            val firestoreError = error.unwrapFirestoreException()
            if (firestoreError !is FirebaseFirestoreException && error is CancellationException) {
                throw error
            }
            Log.w(TAG, "Erro no fluxo Firestore", firestoreError)
            emit(CloudDataState.Error(firestoreError.localizedMessage ?: "Falha ao sincronizar dados com a nuvem."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = CloudDataState.Loading
        )

    private fun buildAppUpdateInfo(prefState: VersionAndPrefState): AppUpdateInfo? {
        val cfg = prefState.remoteConfig ?: return null
        val latest = cfg.latestVersionName.trim()
        if (latest.isBlank()) return null
        val current = BuildConfig.VERSION_NAME
        val updateAvailable = VersionComparator.isUpdateAvailable(current, latest)
        val belowMin = cfg.minSupportedVersionName.isNotBlank() &&
            VersionComparator.compare(current, cfg.minSupportedVersionName) < 0
        val dismissed = !belowMin && prefState.dismissedUpdateVersion.equals(latest, ignoreCase = true)
        return AppUpdateInfo(
            currentVersionName = current,
            latestVersionName = latest,
            isUpdateAvailable = updateAvailable,
            isBelowMinimum = belowMin,
            isDismissed = dismissed,
            releaseNotes = cfg.releaseNotes.trim(),
            downloadUrl = cfg.downloadUrl.trim()
        )
    }

    val uiState: StateFlow<AstroUiState> = combine(
        cloudDataState,
        versionAndPrefState,
        filterState,
        hasLocalMigration,
        isSyncingWorkspace,
        isDeletingAccount,
        bootstrapError
    ) { values ->
        val cloud = values[0] as CloudDataState
        val prefState = values[1] as VersionAndPrefState
        val filters = values[2] as FilterState
        val localMig = values[3] as Boolean
        val syncing = values[4] as Boolean
        val deletingAcc = values[5] as Boolean
        val bootErr = values[6] as String?
        val updateInfo = buildAppUpdateInfo(prefState)

        val state = when (cloud) {
            CloudDataState.Loading -> AstroUiState(
                isLoading = bootErr == null,
                isLoggedIn = true,
                currentUserId = currentUserId,
                userEmail = userEmail,
                userName = userName,
                cloudErrorMessage = bootErr,
                isSyncingWorkspace = syncing,
                isDeletingAccount = deletingAcc,
                isDarkMode = prefState.isDarkMode,
                lowStockNotificationsEnabled = prefState.lowStockNotificationsEnabled,
                appUpdateInfo = updateInfo,
                isCheckingUpdate = prefState.isCheckingUpdate,
                productSearchQuery = filters.productSearchQuery,
                selectedCategoryId = filters.selectedCategoryId,
                onlyLowStock = filters.onlyLowStock,
                movementFilterType = filters.movementFilterType
            )

            is CloudDataState.Error -> AstroUiState(
                isLoading = false,
                isLoggedIn = true,
                currentUserId = currentUserId,
                userEmail = userEmail,
                userName = userName,
                cloudErrorMessage = cloud.message,
                isSyncingWorkspace = syncing,
                isDeletingAccount = deletingAcc,
                isDarkMode = prefState.isDarkMode,
                lowStockNotificationsEnabled = prefState.lowStockNotificationsEnabled,
                appUpdateInfo = updateInfo,
                isCheckingUpdate = prefState.isCheckingUpdate,
                productSearchQuery = filters.productSearchQuery,
                selectedCategoryId = filters.selectedCategoryId,
                onlyLowStock = filters.onlyLowStock,
                movementFilterType = filters.movementFilterType
            )

            is CloudDataState.Ready -> AstroUiState(
                isLoading = false,
                isLoggedIn = true,
                currentUserId = currentUserId,
                userEmail = userEmail,
                userName = userName,
                householdId = cloud.household.docId,
                householdName = cloud.household.name,
                householdInviteCode = cloud.household.inviteCode,
                householdOwnerUid = cloud.household.ownerUid,
                memberCount = cloud.household.memberUids.size,
                hasLocalMigrationAvailable = localMig,
                cloudErrorMessage = bootErr,
                isSyncingWorkspace = syncing,
                isDeletingAccount = deletingAcc,
                isDarkMode = prefState.isDarkMode,
                lowStockNotificationsEnabled = prefState.lowStockNotificationsEnabled,
                appUpdateInfo = updateInfo,
                isCheckingUpdate = prefState.isCheckingUpdate,
                categories = cloud.categories,
                products = cloud.products,
                aliases = cloud.aliases,
                movements = cloud.movements,
                checkouts = cloud.checkouts,
                users = cloud.members,
                productSearchQuery = filters.productSearchQuery,
                selectedCategoryId = filters.selectedCategoryId,
                onlyLowStock = filters.onlyLowStock,
                movementFilterType = filters.movementFilterType
            )
        }
        state.warmDerivedCache()
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = AstroUiState(
                isLoading = true,
                isLoggedIn = true,
                currentUserId = currentUserId,
                userEmail = userEmail,
                userName = userName
            )
        )

    init {
        initializeCloudWorkspace()
        observeHouseholdMembershipSync()
        checkAppVersion(manual = false)
    }

    fun initializeCloudWorkspace() {
        viewModelScope.launch {
            bootstrapError.value = null
            val wsResult = repository.ensureUserWorkspace(displayName = userName, email = userEmail)
            wsResult.onFailure { err ->
                bootstrapError.value = err.localizedMessage ?: "Não foi possível preparar seu espaço na nuvem."
            }
            val hasLocal = withContext(Dispatchers.IO) {
                repository.hasLocalRoomProducts(localDb)
            }
            hasLocalMigration.value = hasLocal
        }
    }

    private fun observeHouseholdMembershipSync() {
        viewModelScope.launch {
            cloudDataState.collect { state ->
                if (state is CloudDataState.Ready) {
                    resumePendingDataReplacementIfNeeded()
                    val sig = "${state.household.docId}:${state.household.memberUids.sorted().joinToString(",")}"
                    if (sig != lastSyncedSignature && state.household.memberUids.size > 1) {
                        lastSyncedSignature = sig
                        repository.syncMemberUidsAcrossHousehold(state.household)
                    }
                }
            }
        }
    }

    private var isResumingDataReplacement = false

    /** Termina uma restauração ou carga de catálogo que parou no meio (sem internet, app fechado). */
    private fun resumePendingDataReplacementIfNeeded() {
        if (isResumingDataReplacement || !repository.hasPendingDataReplacement()) return
        isResumingDataReplacement = true
        viewModelScope.launch {
            try {
                repository.resumePendingDataReplacement().onSuccess { phase ->
                    when (phase) {
                        PendingReplacement.Phase.WRITING -> _snackbarMessages.tryEmit(
                            "A última restauração não terminou e foi desfeita. Os dados da casa voltaram ao que eram antes."
                        )
                        PendingReplacement.Phase.DELETING -> _snackbarMessages.tryEmit(
                            "A última restauração foi concluída."
                        )
                        null -> Unit
                    }
                }
            } finally {
                isResumingDataReplacement = false
            }
        }
    }

    private fun activeReadyState(): CloudDataState.Ready? = cloudDataState.value as? CloudDataState.Ready

    private fun emitResultError(err: Throwable, fallback: String) {
        _snackbarMessages.tryEmit(err.localizedMessage ?: fallback)
    }

    // ---- FAMÍLIA, CASA & PREFERÊNCIAS ----

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch { prefs.setDarkMode(enabled) }
    }

    fun checkAppVersion(manual: Boolean = true) {
        if (isCheckingUpdate.value) return
        viewModelScope.launch {
            isCheckingUpdate.value = true
            repository.fetchAppVersionConfig().fold(
                onSuccess = { doc ->
                    remoteVersionConfig.value = doc
                    val latest = doc?.latestVersionName?.trim().orEmpty()
                    val available = latest.isNotBlank() &&
                        VersionComparator.isUpdateAvailable(BuildConfig.VERSION_NAME, latest)
                    if (manual) {
                        when {
                            available -> {
                                prefs.setDismissedUpdateVersion("")
                                _snackbarMessages.tryEmit("Nova versão v$latest disponível!")
                            }
                            latest.isBlank() -> {
                                _snackbarMessages.tryEmit("Versão atual: v${BuildConfig.VERSION_NAME}. Nenhuma atualização publicada.")
                            }
                            else -> {
                                _snackbarMessages.tryEmit("Você já está na versão mais recente (v${BuildConfig.VERSION_NAME}).")
                            }
                        }
                    }
                },
                onFailure = { err ->
                    Log.w(TAG, "Falha ao verificar versão remota", err)
                    if (manual) {
                        _snackbarMessages.tryEmit("Não foi possível verificar atualizações no momento.")
                    }
                }
            )
            isCheckingUpdate.value = false
        }
    }

    fun dismissAppUpdateBanner() {
        val latest = remoteVersionConfig.value?.latestVersionName?.trim().orEmpty()
        if (latest.isNotBlank()) {
            viewModelScope.launch {
                prefs.setDismissedUpdateVersion(latest)
            }
        }
    }

    fun setLowStockNotificationsEnabled(enabled: Boolean, context: Context) {
        viewModelScope.launch {
            prefs.setLowStockNotificationsEnabled(enabled)
            if (!enabled) {
                WeeklyLowStockScheduler.cancelWeekly(context)
                LowStockNotificationHelper.cancelLowStockReminder(context)
                prefs.clearLowStockNotificationRecord()
            } else {
                WeeklyLowStockScheduler.scheduleWeekly(context)
                evaluateLowStockReminder(context, forceCheck = true)
            }
        }
    }

    fun evaluateLowStockReminder(context: Context, forceCheck: Boolean = false) {
        viewModelScope.launch {
            val state = uiState.value
            if (state.isLoading || state.householdId.isBlank()) return@launch

            if (state.lowStockNotificationsEnabled) {
                WeeklyLowStockScheduler.scheduleWeekly(context)
            }

            val lowStock = state.lowStockProducts
            if (lowStock.isEmpty()) {
                LowStockNotificationHelper.cancelLowStockReminder(context)
                prefs.clearLowStockNotificationRecord()
                return@launch
            }

            if (!state.lowStockNotificationsEnabled || !LowStockNotificationHelper.hasPermission(context)) {
                return@launch
            }

            val (lastSig, lastTs) = prefs.getLowStockNotificationRecord()
            val now = System.currentTimeMillis()
            val shouldSend = LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = lowStock,
                notificationsEnabled = state.lowStockNotificationsEnabled,
                lastNotifiedSignature = lastSig,
                lastNotifiedAtMillis = if (forceCheck) 0L else lastTs,
                nowMillis = now
            )
            if (shouldSend) {
                val sent = LowStockNotificationHelper.showLowStockReminder(context, lowStock)
                if (sent) {
                    prefs.saveLowStockNotificationRecord(
                        signature = LowStockReminderPolicy.buildSignature(lowStock),
                        timestampMillis = now
                    )
                }
            }
        }
    }

    fun renameHousehold(newName: String) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            isSyncingWorkspace.value = true
            repository.renameHousehold(ready.household, newName).fold(
                onSuccess = { _snackbarMessages.tryEmit("Nome do espaço atualizado!") },
                onFailure = { emitResultError(it, "Falha ao renomear espaço.") }
            )
            isSyncingWorkspace.value = false
        }
    }

    fun regenerateInviteCode() {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            isSyncingWorkspace.value = true
            repository.regenerateInviteCode(ready.household).fold(
                onSuccess = { code -> _snackbarMessages.tryEmit("Novo código da família gerado: $code") },
                onFailure = { emitResultError(it, "Falha ao gerar novo código.") }
            )
            isSyncingWorkspace.value = false
        }
    }

    fun joinHouseholdByCode(inviteCode: String) {
        viewModelScope.launch {
            isSyncingWorkspace.value = true
            repository.joinHouseholdByInviteCode(inviteCode, userName, userEmail).fold(
                onSuccess = { houseName ->
                    _snackbarMessages.tryEmit("Você entrou em \"$houseName\"! Dados compartilhados sincronizados.")
                },
                onFailure = { emitResultError(it, "Código inválido ou não encontrado.") }
            )
            isSyncingWorkspace.value = false
        }
    }

    fun createNewPersonalHousehold(name: String) {
        viewModelScope.launch {
            isSyncingWorkspace.value = true
            repository.createPersonalHousehold(userName, userEmail, name).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit("Novo espaço individual criado na nuvem!")
                },
                onFailure = { emitResultError(it, "Falha ao criar novo espaço.") }
            )
            isSyncingWorkspace.value = false
        }
    }

    fun migrateLocalDataToCloud() {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            isSyncingWorkspace.value = true
            val result = withContext(Dispatchers.IO) {
                repository.migrateLocalRoomToCloud(ready.household, localDb)
            }
            result.fold(
                onSuccess = { summary ->
                    hasLocalMigration.value = false
                    _snackbarMessages.tryEmit(
                        "Migração concluída: ${summary.productsRestored} produto(s) enviados para a nuvem!"
                    )
                },
                onFailure = { emitResultError(it, "Falha ao migrar dados locais para a nuvem.") }
            )
            isSyncingWorkspace.value = false
        }
    }

    fun deleteAccountAndCloudData(context: Context, onAccountDeleted: () -> Unit) {
        if (isDeletingAccount.value) return
        viewModelScope.launch {
            isDeletingAccount.value = true
            val result = withContext(Dispatchers.IO) {
                repository.deleteCurrentUserAccountAndData(localDb)
            }
            result.fold(
                onSuccess = {
                    runCatching { prefs.clearAllForAccountDeletion() }
                    runCatching { WeeklyLowStockScheduler.cancelWeekly(context) }
                    runCatching { LowStockNotificationHelper.cancelLowStockReminder(context) }
                    isDeletingAccount.value = false
                    onAccountDeleted()
                },
                onFailure = { err ->
                    isDeletingAccount.value = false
                    emitResultError(
                        err,
                        "Não foi possível excluir a conta. Verifique sua conexão e tente confirmar seu acesso novamente."
                    )
                }
            )
        }
    }

    // ---- FILTROS E CATÁLOGO ----

    fun updateProductSearch(query: String) {
        filterState.value = filterState.value.copy(productSearchQuery = query)
    }

    fun selectCategoryFilter(categoryId: Long?) {
        filterState.value = filterState.value.copy(selectedCategoryId = categoryId)
    }

    fun toggleLowStockOnly(enabled: Boolean) {
        filterState.value = filterState.value.copy(onlyLowStock = enabled)
    }

    fun selectMovementFilter(type: MovementType?) {
        filterState.value = filterState.value.copy(movementFilterType = type)
    }

    fun saveProduct(product: ProductEntity) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.saveProduct(
                household = ready.household,
                product = product,
                existingProducts = ready.products,
                existingAliases = ready.aliases,
                authorName = userName
            ).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit(
                        if (product.id == 0L) "Produto cadastrado na nuvem" else "Produto atualizado"
                    )
                },
                onFailure = { emitResultError(it, "Falha ao salvar produto.") }
            )
        }
    }

    fun deleteProduct(product: ProductEntity) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.deleteProduct(
                household = ready.household,
                productId = product.id,
                existingAliases = ready.aliases
            ).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit("Produto ${product.name} excluído. O histórico de movimentações foi mantido.")
                },
                onFailure = { emitResultError(it, "Falha ao excluir produto.") }
            )
        }
    }

    fun registerMovement(
        productId: Long,
        type: MovementType,
        amountOrBalance: Double,
        unitPriceOverride: Double?,
        reason: String
    ) {
        val ready = activeReadyState() ?: return
        val product = ready.products.firstOrNull { it.id == productId } ?: return
        viewModelScope.launch {
            repository.registerMovement(
                household = ready.household,
                product = product,
                type = type,
                amountOrTargetBalance = amountOrBalance,
                unitPriceOverride = unitPriceOverride,
                reason = reason,
                authorName = userName
            ).fold(
                onSuccess = { _snackbarMessages.tryEmit("${type.label} registrada com auditoria") },
                onFailure = { emitResultError(it, "Falha ao registrar movimentação.") }
            )
        }
    }

    // ---- MODO MERCADO (FRENTE DE CAIXA / POS) ----

    fun updatePosStoreName(name: String) {
        _posState.value = _posState.value.copy(storeName = name)
    }

    fun updatePosNotes(notes: String) {
        _posState.value = _posState.value.copy(notes = notes)
    }

    fun updatePosSearchQuery(query: String) {
        _posState.value = _posState.value.copy(searchQuery = query)
    }

    fun togglePosSaveToStock(enabled: Boolean) {
        _posState.value = _posState.value.copy(saveToStock = enabled)
    }

    fun dismissUnmatchedCode() {
        _posState.value = _posState.value.copy(
            unmatchedScannedCode = null,
            unmatchedScaleInfo = null
        )
    }

    fun dismissPendingScaleMatch() {
        _posState.value = _posState.value.copy(pendingScaleMatch = null)
    }

    fun onBarcodeScannedInMarket(rawCode: String) {
        val cleanCode = rawCode.trim()
        if (cleanCode.isBlank()) return

        val state = uiState.value
        val matchedProduct = ProductMatcher.findByCode(state.products, state.aliases, cleanCode)
        if (matchedProduct != null) {
            addProductToPosCart(product = matchedProduct, scannedCodeUsed = cleanCode)
            _snackbarMessages.tryEmit("${matchedProduct.name} (${matchedProduct.uniqueCode}) bipado!")
            return
        }

        val scaleInfo = QuantityUnitHelper.parseBrazilianScaleBarcode(cleanCode)
        if (scaleInfo != null) {
            val pluMatch = scaleInfo.pluCandidates.firstNotNullOfOrNull { cand ->
                ProductMatcher.findByCode(state.products, state.aliases, cand)
            }
            if (pluMatch != null) {
                _posState.value = _posState.value.copy(
                    pendingScaleMatch = PendingScaleMatch(product = pluMatch, parsedScale = scaleInfo),
                    searchQuery = ""
                )
                return
            }
        }

        _posState.value = _posState.value.copy(
            unmatchedScannedCode = cleanCode,
            unmatchedScaleInfo = scaleInfo
        )
    }

    fun addProductToPosCart(product: ProductEntity, scannedCodeUsed: String? = null) {
        val normUnit = QuantityUnitHelper.normalizeUnit(product.unit)
        val defaultQty = when (normUnit) {
            "g", "ml" -> 100.0
            else -> 1.0
        }
        upsertProductIntoCart(
            product = product,
            scannedCodeUsed = scannedCodeUsed,
            quantityToAdd = defaultQty,
            unitPriceOverride = null,
            unitOverride = normUnit
        )
    }

    fun confirmScaleMatchToCart(
        product: ProductEntity,
        scannedCode: String,
        unit: String,
        quantity: Double,
        unitPrice: Double
    ) {
        _posState.value = _posState.value.copy(pendingScaleMatch = null)
        upsertProductIntoCart(
            product = product,
            scannedCodeUsed = scannedCode,
            quantityToAdd = quantity,
            unitPriceOverride = unitPrice.takeIf { it >= 0.0 },
            unitOverride = QuantityUnitHelper.normalizeUnit(unit)
        )
        _snackbarMessages.tryEmit("${product.name} pesado e adicionado ao carrinho!")
    }

    fun linkScannedCodeToExistingProduct(product: ProductEntity, scannedCode: String) {
        val ready = activeReadyState() ?: return
        val marketName = _posState.value.storeName
        viewModelScope.launch {
            repository.linkAliasToProduct(
                household = ready.household,
                product = product,
                externalCode = scannedCode,
                marketName = marketName,
                existingAliases = ready.aliases
            ).fold(
                onSuccess = {
                    addProductToPosCart(product, scannedCodeUsed = scannedCode)
                    _snackbarMessages.tryEmit("Código $scannedCode vinculado a ${product.name} (${product.uniqueCode})!")
                },
                onFailure = { emitResultError(it, "Falha ao vincular código.") }
            )
        }
    }

    fun resolveOrAddNewItemToPosCart(
        scannedCode: String,
        name: String,
        unit: String,
        unitPrice: Double,
        quantity: Double,
        categoryId: Long?
    ) {
        val ready = activeReadyState() ?: return
        val marketName = _posState.value.storeName
        val saveToStock = _posState.value.saveToStock
        val normalizedUnit = QuantityUnitHelper.normalizeUnit(unit)
        val cleanQty = QuantityUnitHelper.roundQuantity(
            quantity.coerceAtLeast(QuantityUnitHelper.minQuantityForUnit(normalizedUnit)),
            normalizedUnit
        )
        viewModelScope.launch {
            if (saveToStock) {
                repository.resolveOrCreateCanonicalProduct(
                    household = ready.household,
                    existingProducts = ready.products,
                    existingAliases = ready.aliases,
                    scannedCode = scannedCode,
                    name = name,
                    unit = normalizedUnit,
                    unitPrice = unitPrice,
                    marketName = marketName,
                    categoryId = categoryId
                ).fold(
                    onSuccess = { resolution ->
                        val prod = resolution.product
                        upsertProductIntoCart(
                            product = prod,
                            scannedCodeUsed = scannedCode.ifBlank { prod.code },
                            quantityToAdd = cleanQty,
                            unitPriceOverride = unitPrice.takeIf { it > 0.0 },
                            unitOverride = normalizedUnit
                        )
                        val msg = when (resolution.matchedBy) {
                            "name" -> "Nome já existente! Vinculado ao código único ${prod.uniqueCode} sem duplicar."
                            "code" -> "Item localizado (${prod.uniqueCode}) e adicionado ao carrinho."
                            else -> "Novo produto criado com código único ${prod.uniqueCode}."
                        }
                        _snackbarMessages.tryEmit(msg)
                    },
                    onFailure = { emitResultError(it, "Falha ao salvar novo item.") }
                )
            } else {
                val existingByName = ProductMatcher.findByNormalizedName(uiState.value.products, name)
                if (existingByName != null) {
                    upsertProductIntoCart(
                        product = existingByName,
                        scannedCodeUsed = scannedCode.ifBlank { existingByName.code },
                        quantityToAdd = cleanQty,
                        unitPriceOverride = unitPrice.takeIf { it > 0.0 },
                        unitOverride = normalizedUnit
                    )
                } else {
                    val current = _posState.value
                    val updatedList = current.cartItems.toMutableList()
                    updatedList.add(
                        0,
                        PosCartItem(
                            key = "draft_${System.currentTimeMillis()}",
                            canonicalProductId = null,
                            uniqueCode = "AVULSO",
                            scannedCode = scannedCode,
                            name = name.trim(),
                            unit = normalizedUnit,
                            quantity = cleanQty,
                            unitPrice = unitPrice.coerceAtLeast(0.0),
                            previousPrice = null,
                            categoryId = categoryId
                        )
                    )
                    _posState.value = current.copy(
                        cartItems = updatedList,
                        searchQuery = "",
                        unmatchedScannedCode = null,
                        unmatchedScaleInfo = null
                    )
                }
                _snackbarMessages.tryEmit("Item adicionado ao carrinho (modo somente gasto).")
            }
        }
    }

    private fun upsertProductIntoCart(
        product: ProductEntity,
        scannedCodeUsed: String?,
        quantityToAdd: Double,
        unitPriceOverride: Double?,
        unitOverride: String? = null
    ) {
        val current = _posState.value
        val updated = current.cartItems.toMutableList()
        val existingIndex = updated.indexOfFirst { it.canonicalProductId == product.id }
        val entryUnit = QuantityUnitHelper.normalizeUnit(unitOverride ?: product.unit)
        val entryQty = QuantityUnitHelper.roundQuantity(
            quantityToAdd.coerceAtLeast(QuantityUnitHelper.minQuantityForUnit(entryUnit)),
            entryUnit
        )

        if (existingIndex >= 0) {
            val prev = updated[existingIndex]
            val targetUnit = prev.normalizedUnit
            val addedQtyInTarget = if (QuantityUnitHelper.canConvertBetween(entryUnit, targetUnit)) {
                QuantityUnitHelper.convertQuantity(entryQty, entryUnit, targetUnit)
            } else {
                entryQty
            }
            val resolvedPriceInTarget = if (unitPriceOverride != null) {
                if (QuantityUnitHelper.canConvertBetween(entryUnit, targetUnit)) {
                    QuantityUnitHelper.convertUnitPrice(unitPriceOverride, entryUnit, targetUnit)
                } else {
                    unitPriceOverride
                }
            } else {
                prev.unitPrice
            }
            updated[existingIndex] = prev.copy(
                quantity = QuantityUnitHelper.roundQuantity(prev.quantity + addedQtyInTarget, targetUnit),
                unitPrice = resolvedPriceInTarget.coerceAtLeast(0.0),
                scannedCode = scannedCodeUsed?.takeIf { it.isNotBlank() } ?: prev.scannedCode
            )
        } else {
            updated.add(
                0,
                PosCartItem(
                    key = "prod_${product.id}",
                    canonicalProductId = product.id,
                    uniqueCode = product.uniqueCode,
                    scannedCode = scannedCodeUsed ?: product.code,
                    name = product.name,
                    unit = entryUnit,
                    quantity = entryQty,
                    unitPrice = (unitPriceOverride ?: product.unitPrice).coerceAtLeast(0.0),
                    previousPrice = product.lastPaidPrice ?: product.unitPrice.takeIf { it > 0.0 },
                    categoryId = product.categoryId
                )
            )
        }
        _posState.value = current.copy(
            cartItems = updated,
            searchQuery = "",
            unmatchedScannedCode = null,
            unmatchedScaleInfo = null
        )
    }

    fun loadLowStockIntoPosCart() {
        val lowStock = uiState.value.lowStockProducts
        if (lowStock.isEmpty()) {
            _snackbarMessages.tryEmit("Nenhum item com estoque baixo no momento.")
            return
        }
        val current = _posState.value
        val updated = current.cartItems.toMutableList()
        var added = 0
        lowStock.forEach { prod ->
            if (updated.none { it.canonicalProductId == prod.id }) {
                val normUnit = QuantityUnitHelper.normalizeUnit(prod.unit)
                val missing = (prod.minStock - prod.quantity)
                val suggestedQty = if (QuantityUnitHelper.isContinuousMeasure(normUnit)) {
                    QuantityUnitHelper.roundQuantity(
                        missing.coerceAtLeast(QuantityUnitHelper.stepForUnit(normUnit)),
                        normUnit
                    )
                } else {
                    max(1.0, ceil(missing.coerceAtLeast(1.0)))
                }
                updated.add(
                    PosCartItem(
                        key = "prod_${prod.id}",
                        canonicalProductId = prod.id,
                        uniqueCode = prod.uniqueCode,
                        scannedCode = prod.code,
                        name = prod.name,
                        unit = normUnit,
                        quantity = suggestedQty,
                        unitPrice = prod.unitPrice,
                        previousPrice = prod.lastPaidPrice ?: prod.unitPrice.takeIf { it > 0.0 },
                        categoryId = prod.categoryId
                    )
                )
                added++
            }
        }
        _posState.value = current.copy(cartItems = updated)
        if (added > 0) {
            _snackbarMessages.tryEmit("$added item(ns) com estoque baixo adicionados ao carrinho.")
        } else {
            _snackbarMessages.tryEmit("Os itens com estoque baixo já estão no carrinho.")
        }
    }

    fun updatePosItemQuantity(key: String, newQty: Double) {
        val current = _posState.value
        _posState.value = current.copy(
            cartItems = current.cartItems.map { item ->
                if (item.key == key) {
                    val min = QuantityUnitHelper.minQuantityForUnit(item.unit)
                    val rounded = QuantityUnitHelper.roundQuantity(newQty.coerceAtLeast(min), item.unit)
                    item.copy(quantity = rounded)
                } else {
                    item
                }
            }
        )
    }

    fun updatePosItemPrice(key: String, newPrice: Double) {
        val current = _posState.value
        _posState.value = current.copy(
            cartItems = current.cartItems.map {
                if (it.key == key) it.copy(unitPrice = newPrice.coerceAtLeast(0.0)) else it
            }
        )
    }

    fun updatePosCartItemDetails(
        key: String,
        name: String,
        unit: String,
        quantity: Double,
        unitPrice: Double,
        categoryId: Long?,
        alsoUpdateCatalog: Boolean
    ) {
        val cleanName = name.trim().take(160)
        if (cleanName.isBlank()) return
        val cleanUnit = QuantityUnitHelper.normalizeUnit(unit)
        val cleanQty = QuantityUnitHelper.roundQuantity(
            quantity.coerceAtLeast(QuantityUnitHelper.minQuantityForUnit(cleanUnit)),
            cleanUnit
        )
        val cleanPrice = unitPrice.coerceAtLeast(0.0)

        val current = _posState.value
        val targetItem = current.cartItems.firstOrNull { it.key == key } ?: return
        _posState.value = current.copy(
            cartItems = current.cartItems.map { item ->
                if (item.key == key) {
                    item.copy(
                        name = cleanName,
                        unit = cleanUnit,
                        quantity = cleanQty,
                        unitPrice = cleanPrice,
                        categoryId = categoryId
                    )
                } else {
                    item
                }
            }
        )

        if (alsoUpdateCatalog && targetItem.canonicalProductId != null) {
            val ready = activeReadyState() ?: return
            val existingProd = ready.products.firstOrNull { it.id == targetItem.canonicalProductId } ?: return
            val existingUnit = QuantityUnitHelper.normalizeUnit(existingProd.unit)
            val convertedStockQty = if (existingUnit != cleanUnit && QuantityUnitHelper.canConvertBetween(existingUnit, cleanUnit)) {
                QuantityUnitHelper.convertQuantity(existingProd.quantity, existingUnit, cleanUnit)
            } else {
                existingProd.quantity
            }
            val convertedMinStock = if (existingUnit != cleanUnit && QuantityUnitHelper.canConvertBetween(existingUnit, cleanUnit)) {
                QuantityUnitHelper.convertQuantity(existingProd.minStock, existingUnit, cleanUnit)
            } else {
                existingProd.minStock
            }
            viewModelScope.launch {
                repository.saveProduct(
                    household = ready.household,
                    product = existingProd.copy(
                        name = cleanName,
                        unit = cleanUnit,
                        quantity = convertedStockQty,
                        minStock = convertedMinStock,
                        unitPrice = cleanPrice,
                        categoryId = categoryId
                    ),
                    existingProducts = ready.products,
                    existingAliases = ready.aliases,
                    authorName = userName
                ).fold(
                    onSuccess = { _snackbarMessages.tryEmit("Item e cadastro atualizados.") },
                    onFailure = { emitResultError(it, "Item editado no carrinho, mas falhou ao atualizar cadastro.") }
                )
            }
        } else {
            _snackbarMessages.tryEmit("Item atualizado no carrinho.")
        }
    }

    fun removePosItem(key: String) {
        val current = _posState.value
        val removed = current.cartItems.firstOrNull { it.key == key } ?: return
        _posState.value = current.copy(
            cartItems = current.cartItems.filterNot { it.key == key },
            lastRemovedItem = removed
        )
    }

    fun undoRemovePosItem() {
        val current = _posState.value
        val removed = current.lastRemovedItem ?: return
        val updated = current.cartItems.toMutableList()
        val existingIdx = updated.indexOfFirst { it.key == removed.key }
        if (existingIdx >= 0) {
            val existing = updated[existingIdx]
            updated[existingIdx] = existing.copy(
                quantity = QuantityUnitHelper.roundQuantity(existing.quantity + removed.quantity, existing.unit)
            )
        } else {
            updated.add(0, removed)
        }
        _posState.value = current.copy(cartItems = updated, lastRemovedItem = null)
    }

    fun dismissLastRemovedItem() {
        _posState.value = _posState.value.copy(lastRemovedItem = null)
    }

    fun unlinkBarcodeAndRemovePosItem(item: PosCartItem) {
        val current = _posState.value
        _posState.value = current.copy(
            cartItems = current.cartItems.filterNot { it.key == item.key },
            lastRemovedItem = null
        )
        val hasExternalCode = item.scannedCode.isNotBlank() &&
            !item.scannedCode.equals(item.uniqueCode, ignoreCase = true)
        val ready = activeReadyState()
        val prod = item.canonicalProductId?.let { id -> ready?.products?.firstOrNull { it.id == id } }
        if (ready != null && prod != null && hasExternalCode) {
            viewModelScope.launch {
                repository.unlinkBarcodeFromProduct(
                    household = ready.household,
                    product = prod,
                    externalCode = item.scannedCode,
                    existingAliases = ready.aliases
                ).fold(
                    onSuccess = {
                        _snackbarMessages.tryEmit("Código ${item.scannedCode} desvinculado de ${prod.name} e item removido.")
                    },
                    onFailure = { emitResultError(it, "Item removido, mas falhou ao desvincular o código na nuvem.") }
                )
            }
        } else {
            _snackbarMessages.tryEmit("${item.name} removido do carrinho.")
        }
    }

    fun finalizePosCheckout(
        storeNameOverride: String? = null,
        notesOverride: String? = null,
        nfceInput: String = ""
    ) {
        val ready = activeReadyState() ?: return
        val current = _posState.value
        if (current.cartItems.isEmpty() || current.isFinalizing) return

        val trimmedNfce = nfceInput.trim()
        val cleanKey = SefazPortals.extractAccessKey(trimmedNfce).orEmpty()
        val cleanUrl = SefazPortals.sanitizeSefazUrl(trimmedNfce).orEmpty()
        if (trimmedNfce.isNotBlank() && cleanKey.isBlank() && cleanUrl.isBlank()) {
            _snackbarMessages.tryEmit("NFC-e inválida. Informe os 44 números ou link do QR Code, ou deixe em branco.")
            return
        }

        val finalStore = (storeNameOverride ?: current.storeName).trim().ifBlank { "Supermercado" }
        val finalNotes = (notesOverride ?: current.notes).trim()

        // Marca antes de lançar a corrotina: o segundo toque chega na mesma thread
        // e já encontra a compra em andamento.
        _posState.value = current.copy(isFinalizing = true)

        viewModelScope.launch {
            repository.finalizeMarketPosCheckout(
                household = ready.household,
                existingProducts = ready.products,
                existingAliases = ready.aliases,
                storeName = finalStore,
                notes = finalNotes,
                entries = current.cartItems.map { item ->
                    PosCheckoutEntry(
                        canonicalProductId = item.canonicalProductId,
                        uniqueCode = item.uniqueCode,
                        scannedCode = item.scannedCode,
                        name = item.name,
                        unit = item.unit,
                        quantity = item.quantity,
                        unitPrice = item.unitPrice,
                        categoryId = item.categoryId
                    )
                },
                saveToStock = current.saveToStock,
                authorName = userName,
                nfceAccessKey = cleanKey,
                nfceUrl = cleanUrl
            ).fold(
                onSuccess = {
                    _posState.value = PosMarketState(saveToStock = current.saveToStock)
                    val nfceNote = if (cleanKey.isNotBlank()) " com NFC-e vinculada" else ""
                    _snackbarMessages.tryEmit(
                        if (current.saveToStock) {
                            "Compra finalizada$nfceNote! Itens salvos na nuvem e histórico atualizado."
                        } else {
                            "Compra registrada nas finanças$nfceNote sem alterar o saldo do estoque."
                        }
                    )
                },
                onFailure = {
                    _posState.value = _posState.value.copy(isFinalizing = false)
                    emitResultError(it, "Falha ao finalizar compra.")
                }
            )
        }
    }

    fun attachNfceToCheckout(
        checkout: MarketCheckoutEntity,
        rawNfceInput: String,
        storeName: String,
        notes: String
    ) {
        val ready = activeReadyState() ?: return
        val trimmed = rawNfceInput.trim()
        val key = SefazPortals.extractAccessKey(trimmed).orEmpty()
        val url = SefazPortals.sanitizeSefazUrl(trimmed).orEmpty()
        if (trimmed.isNotBlank() && key.isBlank() && url.isBlank()) {
            _snackbarMessages.tryEmit("Chave NFC-e inválida. Informe os 44 números ou o link do QR Code.")
            return
        }
        viewModelScope.launch {
            repository.updateCheckoutProvenance(
                household = ready.household,
                checkoutId = checkout.id,
                storeName = storeName,
                notes = notes,
                nfceAccessKey = key,
                nfceUrl = url
            ).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit(
                        if (key.isNotBlank() || url.isNotBlank()) {
                            "Procedência e NFC-e vinculadas à compra!"
                        } else {
                            "Dados da compra atualizados!"
                        }
                    )
                },
                onFailure = { emitResultError(it, "Falha ao atualizar procedência da compra.") }
            )
        }
    }

    fun prefillNfceFromHistory(keyOrUrl: String) {
        val trimmed = keyOrUrl.trim()
        if (trimmed.isBlank()) return
        val key = SefazPortals.extractAccessKey(trimmed)
        val portal = SefazPortals.detectForInput(trimmed)
        _nfceState.value = _nfceState.value.copy(
            activeTab = 0,
            inputQuery = trimmed,
            detectedKey = key,
            selectedPortal = portal,
            activePortalUrl = SefazPortals.resolvePortalUrl(portal, key),
            showWebPortal = false,
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE,
            statusMessage = "Nota carregada do histórico. Toque em Consultar / Extrair para ver ou importar os itens."
        )
    }

    // ---- CATEGORIAS E MORADORES ----

    fun saveCategory(category: CategoryEntity) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.saveCategory(ready.household, category).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit(if (category.id == 0L) "Categoria criada" else "Categoria atualizada")
                },
                onFailure = { emitResultError(it, "Falha ao salvar categoria.") }
            )
        }
    }

    fun deleteCategory(category: CategoryEntity) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.deleteCategory(ready.household, category.id).fold(
                onSuccess = { _snackbarMessages.tryEmit("Categoria ${category.name} removida") },
                onFailure = { emitResultError(it, "Falha ao remover categoria.") }
            )
        }
    }

    fun addUser(name: String, email: String, role: String, @Suppress("UNUSED_PARAMETER") password: String = "") {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.addOperatorMember(
                household = ready.household,
                name = name,
                email = email,
                role = role
            ).fold(
                onSuccess = { _snackbarMessages.tryEmit("Operador ${name.trim()} adicionado") },
                onFailure = { emitResultError(it, "Falha ao adicionar operador.") }
            )
        }
    }

    fun deleteUser(user: HouseholdUserEntity) {
        val ready = activeReadyState() ?: return
        viewModelScope.launch {
            repository.deleteMember(ready.household, user.id).fold(
                onSuccess = { _snackbarMessages.tryEmit("Operador removido") },
                onFailure = { emitResultError(it, "Falha ao remover operador.") }
            )
        }
    }

    fun loadSampleCatalog() {
        val ready = activeReadyState() ?: return
        val hasRealData = ready.products.isNotEmpty() || ready.movements.isNotEmpty() || ready.checkouts.isNotEmpty()
        if (hasRealData && (currentUserId.isBlank() || ready.household.ownerUid != currentUserId)) {
            _snackbarMessages.tryEmit("Só o dono da casa pode trocar os dados atuais pelo catálogo de exemplo.")
            return
        }
        viewModelScope.launch {
            repository.loadSampleCatalog(ready.household, userName).fold(
                onSuccess = {
                    _snackbarMessages.tryEmit("Catálogo de exemplo carregado na nuvem com códigos AST")
                },
                onFailure = { emitResultError(it, "Falha ao carregar catálogo de exemplo.") }
            )
        }
    }

    fun exportBackupToUri(context: Context, uri: Uri) {
        val state = uiState.value
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = repository.exportBackupJson(
                        categories = state.categories,
                        products = state.products,
                        aliases = state.aliases,
                        movements = state.movements,
                        checkouts = state.checkouts
                    )
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Não foi possível abrir o destino selecionado.")
                }
            }
            result.fold(
                onSuccess = { _snackbarMessages.tryEmit("Backup exportado com sucesso!") },
                onFailure = { err ->
                    _snackbarMessages.tryEmit("Erro ao exportar backup: ${err.localizedMessage ?: "falha"}")
                }
            )
        }
    }

    fun importBackupFromUri(context: Context, uri: Uri) {
        val ready = activeReadyState() ?: return
        if (currentUserId.isBlank() || ready.household.ownerUid != currentUserId) {
            _snackbarMessages.tryEmit("Só o dono da casa pode restaurar um backup.")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        ?: error("Não foi possível ler o arquivo selecionado.")
                    repository.importBackupJson(ready.household, raw).getOrThrow()
                }
            }
            result.fold(
                onSuccess = { summary ->
                    _snackbarMessages.tryEmit(
                        "Backup restaurado na nuvem: ${summary.productsRestored} produto(s), ${summary.categoriesRestored} categoria(s)."
                    )
                },
                onFailure = { err ->
                    _snackbarMessages.tryEmit("Falha ao restaurar backup: ${err.localizedMessage ?: "arquivo inválido"}")
                }
            )
        }
    }

    fun buildDiagnosticReport(): String {
        val state = uiState.value
        return buildString {
            appendLine("AstroGestão — Relatório de Diagnóstico / Feedback")
            appendLine("Versão: ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
            appendLine("Dispositivo: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Espaço na nuvem: ${state.householdName} (${state.memberCount} membro(s))")
            appendLine("Registros sincronizados: ${state.products.size} produtos, ${state.categories.size} categorias, ${state.movements.size} movimentações, ${state.checkouts.size} compras")
            appendLine()
            appendLine("Descreva aqui o que aconteceu ou sua sugestão:")
        }
    }

    // ---- IMPORTADOR DE NFC-E / CUPONS FISCAIS ----

    fun selectNfceTab(tabIndex: Int) {
        _nfceState.value = _nfceState.value.copy(
            activeTab = tabIndex.coerceIn(0, 1),
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
    }

    fun selectRegionalPortal(portal: RegionalPortal) {
        val current = _nfceState.value
        _nfceState.value = current.copy(
            selectedPortal = portal,
            activePortalUrl = SefazPortals.resolvePortalUrl(portal, current.detectedKey),
            statusMessage = "Estado selecionado: ${portal.label}.",
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
    }

    fun updateNfceInput(input: String) {
        val key = SefazPortals.extractAccessKey(input)
        val detectedPortal = if (input.isNotBlank()) SefazPortals.detectForInput(input) else _nfceState.value.selectedPortal
        _nfceState.value = _nfceState.value.copy(
            inputQuery = input,
            detectedKey = key,
            selectedPortal = detectedPortal,
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
    }

    fun updateRawReceiptTextInput(text: String) {
        _nfceState.value = _nfceState.value.copy(rawReceiptTextInput = text)
    }

    fun parsePastedReceiptText() {
        val raw = _nfceState.value.rawReceiptTextInput.trim()
        if (raw.isBlank()) return
        val result = NfceParser.parseRawReceiptText(raw)
        val defaultCat = uiState.value.categories.firstOrNull()?.id
        if (result.items.isNotEmpty()) {
            _nfceState.value = _nfceState.value.copy(
                storeName = result.storeName ?: _nfceState.value.storeName,
                detectedKey = result.accessKey ?: _nfceState.value.detectedKey,
                parsedItems = prepareParsedItems(result.items, defaultCat),
                statusMessage = "Pronto! Encontramos ${result.items.size} produto(s).",
                errorTitle = null,
                errorMessage = null,
                errorAction = NfceErrorAction.NONE
            )
        } else {
            _nfceState.value = _nfceState.value.copy(
                statusMessage = null,
                errorTitle = "Não foi possível ler os itens",
                errorMessage = "Tente tirar uma foto da lista de produtos do cupom ou digite os 44 números da chave.",
                errorAction = NfceErrorAction.TRY_PHOTO
            )
        }
    }

    fun processReceiptImage(context: Context, imageUri: Uri) {
        viewModelScope.launch {
            _nfceState.value = _nfceState.value.copy(
                isFetching = true,
                statusMessage = "Lendo seu cupom fiscal... Aguarde um instante.",
                errorTitle = null,
                errorMessage = null,
                errorAction = NfceErrorAction.NONE
            )

            val scanResult = try {
                withContext(Dispatchers.IO) { ReceiptImageProcessor.scanReceiptImage(context, imageUri) }
            } catch (_: Exception) {
                null
            } finally {
                cleanupTempReceiptPhotos(context, imageUri)
            }

            if (scanResult == null) {
                _nfceState.value = _nfceState.value.copy(
                    isFetching = false,
                    statusMessage = null,
                    errorTitle = "Não foi possível abrir essa imagem",
                    errorMessage = "Escolha outra foto mais nítida ou digite os 44 números da chave do cupom.",
                    errorAction = NfceErrorAction.TRY_PHOTO
                )
                return@launch
            }

            val defaultCat = uiState.value.categories.firstOrNull()?.id
            val ocrResult = if (scanResult.ocrText.isNotBlank()) {
                NfceParser.parseOcrReceiptText(scanResult.ocrText)
            } else null

            val qrRaw = scanResult.qrOrBarcodeRaw
            if (!qrRaw.isNullOrBlank()) {
                val portal = SefazPortals.detectForInput(qrRaw)
                val key = SefazPortals.extractAccessKey(qrRaw) ?: ocrResult?.accessKey

                val safeQrUrl = SefazPortals.sanitizeSefazUrl(qrRaw)
                if (safeQrUrl != null) {
                    val sefazResult = withContext(Dispatchers.IO) { NfceParser.fetchAndParseUrl(safeQrUrl) }
                    when {
                        sefazResult.items.isNotEmpty() -> {
                            _nfceState.value = _nfceState.value.copy(
                                isFetching = false,
                                inputQuery = key ?: safeQrUrl,
                                detectedKey = sefazResult.accessKey ?: key,
                                selectedPortal = portal,
                                storeName = sefazResult.storeName ?: ocrResult?.storeName,
                                parsedItems = prepareParsedItems(sefazResult.items, defaultCat),
                                statusMessage = "Pronto! Trouxemos ${sefazResult.items.size} produto(s) do cupom.",
                                errorTitle = null,
                                errorMessage = null,
                                errorAction = NfceErrorAction.NONE
                            )
                        }
                        ocrResult != null && ocrResult.items.isNotEmpty() -> {
                            _nfceState.value = _nfceState.value.copy(
                                isFetching = false,
                                inputQuery = key ?: safeQrUrl,
                                detectedKey = key,
                                selectedPortal = portal,
                                activePortalUrl = safeQrUrl,
                                storeName = ocrResult.storeName,
                                parsedItems = prepareParsedItems(ocrResult.items, defaultCat),
                                statusMessage = "Lemos ${ocrResult.items.size} produto(s) direto da foto do cupom! Confira abaixo antes de salvar.",
                                errorTitle = null,
                                errorMessage = null,
                                errorAction = NfceErrorAction.NONE
                            )
                        }
                        else -> {
                            _nfceState.value = _nfceState.value.copy(
                                isFetching = false,
                                inputQuery = key ?: safeQrUrl,
                                detectedKey = key,
                                selectedPortal = portal,
                                activePortalUrl = safeQrUrl,
                                showWebPortal = true,
                                statusMessage = "Código lido (${portal.ufSigla})! Confirme na página que abrimos para trazer os produtos.",
                                errorTitle = null,
                                errorMessage = null,
                                errorAction = NfceErrorAction.NONE
                            )
                        }
                    }
                    return@launch
                } else if (key != null) {
                    val resolvedPortalUrl = SefazPortals.resolvePortalUrl(portal, key)
                    if (ocrResult != null && ocrResult.items.isNotEmpty()) {
                        _nfceState.value = _nfceState.value.copy(
                            isFetching = false,
                            inputQuery = key,
                            detectedKey = key,
                            selectedPortal = portal,
                            activePortalUrl = resolvedPortalUrl,
                            storeName = ocrResult.storeName,
                            parsedItems = prepareParsedItems(ocrResult.items, defaultCat),
                            statusMessage = "Pronto! Lemos ${ocrResult.items.size} produto(s) do seu cupom.",
                            errorTitle = null,
                            errorMessage = null,
                            errorAction = NfceErrorAction.NONE
                        )
                    } else {
                        _nfceState.value = _nfceState.value.copy(
                            isFetching = false,
                            inputQuery = key,
                            detectedKey = key,
                            selectedPortal = portal,
                            activePortalUrl = resolvedPortalUrl,
                            showWebPortal = true,
                            statusMessage = "Chave identificada (${portal.ufSigla}). Abrindo a consulta para buscar seus produtos.",
                            errorTitle = null,
                            errorMessage = null,
                            errorAction = NfceErrorAction.NONE
                        )
                    }
                    return@launch
                } else if (qrRaw.startsWith("http://", ignoreCase = true) || qrRaw.startsWith("https://", ignoreCase = true)) {
                    if (ocrResult != null && ocrResult.items.isNotEmpty()) {
                        _nfceState.value = _nfceState.value.copy(
                            isFetching = false,
                            storeName = ocrResult.storeName,
                            detectedKey = ocrResult.accessKey ?: _nfceState.value.detectedKey,
                            selectedPortal = ocrResult.accessKey?.let { SefazPortals.detectForInput(it) } ?: _nfceState.value.selectedPortal,
                            parsedItems = prepareParsedItems(ocrResult.items, defaultCat),
                            statusMessage = "Pronto! Lemos ${ocrResult.items.size} produto(s) direto da foto do cupom.",
                            errorTitle = null,
                            errorMessage = null,
                            errorAction = NfceErrorAction.NONE
                        )
                        return@launch
                    }
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        statusMessage = null,
                        errorTitle = "Esse código não é do cupom fiscal",
                        errorMessage = "O código apontado parece ser de Pix ou propaganda. Aponte apenas para o QR Code da nota ou digite os 44 números.",
                        errorAction = NfceErrorAction.TRY_PHOTO
                    )
                    return@launch
                }
            }

            if (ocrResult != null && ocrResult.items.isNotEmpty()) {
                val resolvedPortal = ocrResult.accessKey?.let { SefazPortals.detectForInput(it) } ?: _nfceState.value.selectedPortal
                _nfceState.value = _nfceState.value.copy(
                    isFetching = false,
                    storeName = ocrResult.storeName,
                    inputQuery = ocrResult.accessKey ?: _nfceState.value.inputQuery,
                    detectedKey = ocrResult.accessKey ?: _nfceState.value.detectedKey,
                    selectedPortal = resolvedPortal,
                    activePortalUrl = SefazPortals.resolvePortalUrl(resolvedPortal, ocrResult.accessKey),
                    parsedItems = prepareParsedItems(ocrResult.items, defaultCat),
                    statusMessage = "Pronto! Lemos ${ocrResult.items.size} produto(s) da foto do cupom.",
                    errorTitle = null,
                    errorMessage = null,
                    errorAction = NfceErrorAction.NONE
                )
            } else {
                val detectedKeyOnly = ocrResult?.accessKey
                if (detectedKeyOnly != null) {
                    val resolvedPortal = SefazPortals.detectForInput(detectedKeyOnly)
                    val targetUrl = SefazPortals.resolvePortalUrl(resolvedPortal, detectedKeyOnly)
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        inputQuery = detectedKeyOnly,
                        detectedKey = detectedKeyOnly,
                        selectedPortal = resolvedPortal,
                        activePortalUrl = targetUrl,
                        showWebPortal = true,
                        statusMessage = "Lemos os 44 números na foto (${resolvedPortal.ufSigla})! Abrindo a nota para trazer os itens.",
                        errorTitle = null,
                        errorMessage = null,
                        errorAction = NfceErrorAction.NONE
                    )
                } else {
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        statusMessage = null,
                        errorTitle = "Não conseguimos ler os produtos na foto",
                        errorMessage = if (scanResult.ocrText.isNotBlank()) {
                            "A imagem ficou um pouco embaçada ou longe. Aproxime mais da lista de produtos em local claro, ou digite os 44 números."
                        } else {
                            "Não encontramos código nem itens visíveis na foto. Tente em um lugar bem iluminado com o cupom reto."
                        },
                        errorAction = NfceErrorAction.TRY_PHOTO
                    )
                }
            }
        }
    }

    fun openRegionalPortal() {
        val current = _nfceState.value
        val trimmed = current.inputQuery.trim()
        val key = current.detectedKey ?: SefazPortals.extractAccessKey(trimmed)
        val portal = if (trimmed.isNotBlank()) SefazPortals.detectForInput(trimmed) else current.selectedPortal
        val targetUrl = SefazPortals.resolvePortalUrl(portal, key)
        _nfceState.value = current.copy(
            selectedPortal = portal,
            detectedKey = key,
            activePortalUrl = targetUrl,
            showWebPortal = true,
            statusMessage = if (key != null) {
                "Página da nota aberta (${portal.ufSigla}). Já vamos preencher os 44 números; confirme a verificação na tela."
            } else {
                "Página da nota aberta (${portal.ufSigla}). Digite os números na página que traremos os produtos."
            },
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
    }

    fun dismissWebPortal() {
        _nfceState.value = _nfceState.value.copy(showWebPortal = false)
    }

    fun clearNfceImport() {
        val current = _nfceState.value
        if (current.isImporting) return
        _nfceState.value = NfceImportState(
            activeTab = current.activeTab,
            selectedPortal = current.selectedPortal,
            statusMessage = "Tudo limpo. Digite uma nova chave de 44 números ou escaneie outro cupom."
        )
    }

    fun consultNfceInput() {
        val raw = _nfceState.value.inputQuery.trim()
        if (raw.isBlank()) {
            _nfceState.value = _nfceState.value.copy(
                statusMessage = null,
                errorTitle = "Digite a chave de acesso",
                errorMessage = "Informe os 44 números impressos perto do código de barras do cupom, ou toque em \"Ler QR Code\".",
                errorAction = NfceErrorAction.TRY_PHOTO
            )
            return
        }

        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            val safeUrl = SefazPortals.sanitizeSefazUrl(raw)
            if (safeUrl == null) {
                _nfceState.value = _nfceState.value.copy(
                    isFetching = false,
                    showWebPortal = false,
                    statusMessage = null,
                    errorTitle = "Esse código não é de uma nota fiscal",
                    errorMessage = "Verifique se o QR Code é mesmo do cupom fiscal (e não de Pix ou propaganda) ou digite os 44 números.",
                    errorAction = NfceErrorAction.TRY_PHOTO
                )
                return
            }
            viewModelScope.launch {
                val portal = SefazPortals.detectForInput(safeUrl)
                val key = SefazPortals.extractAccessKey(safeUrl)
                _nfceState.value = _nfceState.value.copy(
                    isFetching = true,
                    selectedPortal = portal,
                    detectedKey = key ?: _nfceState.value.detectedKey,
                    statusMessage = "Buscando produtos da sua nota (${portal.ufSigla})...",
                    errorTitle = null,
                    errorMessage = null,
                    errorAction = NfceErrorAction.NONE
                )
                val result = withContext(Dispatchers.IO) { NfceParser.fetchAndParseUrl(safeUrl) }
                val defaultCat = uiState.value.categories.firstOrNull()?.id
                val resolvedPortalUrl = result.portalUrl?.let { SefazPortals.sanitizeSefazUrl(it) }
                    ?: SefazPortals.resolvePortalUrl(portal, result.accessKey ?: key, safeUrl)

                if (result.items.isNotEmpty()) {
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        storeName = result.storeName,
                        detectedKey = result.accessKey ?: key ?: _nfceState.value.detectedKey,
                        parsedItems = prepareParsedItems(result.items, defaultCat),
                        showWebPortal = false,
                        activePortalUrl = resolvedPortalUrl,
                        statusMessage = "Pronto! Encontramos ${result.items.size} produto(s) da sua nota.",
                        errorTitle = null,
                        errorMessage = null,
                        errorAction = NfceErrorAction.NONE
                    )
                } else if (result.requiresWebPortal) {
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        storeName = result.storeName,
                        detectedKey = result.accessKey ?: key ?: _nfceState.value.detectedKey,
                        showWebPortal = true,
                        activePortalUrl = resolvedPortalUrl,
                        statusMessage = result.message ?: "Confirme na página da nota (${portal.ufSigla}) para trazermos os produtos.",
                        errorTitle = null,
                        errorMessage = null,
                        errorAction = NfceErrorAction.NONE
                    )
                } else {
                    _nfceState.value = _nfceState.value.copy(
                        isFetching = false,
                        showWebPortal = false,
                        statusMessage = null,
                        errorTitle = "Não foi possível consultar esse link",
                        errorMessage = result.message ?: "Confira os 44 números impressos no cupom ou tire uma foto da lista de produtos.",
                        errorAction = NfceErrorAction.TRY_PHOTO
                    )
                }
            }
            return
        }

        val key = SefazPortals.extractAccessKey(raw)
        if (key == null) {
            val digitCount = raw.count { it.isDigit() }
            val (title, body, action) = when {
                digitCount in 1..43 -> Triple(
                    "Chave incompleta ($digitCount de 44 números)",
                    "Faltam ${44 - digitCount} número(s). A chave de acesso tem sempre 44 números seguidos no cupom.",
                    NfceErrorAction.NONE
                )
                digitCount > 44 -> Triple(
                    "Números em excesso ($digitCount de 44)",
                    "A chave tem exatamente 44 números. Confira se não há dígitos repetidos no campo.",
                    NfceErrorAction.CLEAR_INPUT
                )
                else -> Triple(
                    "Chave de acesso inválida",
                    "Digite apenas os 44 números impressos no cupom ou toque em \"Ler QR Code\" para apontar a câmera.",
                    NfceErrorAction.TRY_PHOTO
                )
            }
            _nfceState.value = _nfceState.value.copy(
                isFetching = false,
                showWebPortal = false,
                statusMessage = null,
                errorTitle = title,
                errorMessage = body,
                errorAction = action
            )
            return
        }

        val portal = SefazPortals.detectForInput(key)
        val targetUrl = SefazPortals.resolvePortalUrl(portal, key)
        _nfceState.value = _nfceState.value.copy(
            detectedKey = key,
            selectedPortal = portal,
            activePortalUrl = targetUrl,
            showWebPortal = true,
            statusMessage = "Chave pronta (${portal.ufSigla})! Confirme a verificação na página para buscarmos seus produtos.",
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
    }

    private fun cleanupTempReceiptPhotos(context: Context, imageUri: Uri) {
        runCatching {
            val fileName = imageUri.lastPathSegment?.substringAfterLast('/')
            if (!fileName.isNullOrBlank() && fileName.startsWith("cupom_")) {
                File(context.cacheDir, fileName).delete()
            }
            val cutoff = System.currentTimeMillis() - 3_600_000L
            context.cacheDir.listFiles { f ->
                f.isFile && f.name.startsWith("cupom_") && f.lastModified() < cutoff
            }?.forEach { it.delete() }
        }
    }

    fun parseNfceXmlUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            _nfceState.value = _nfceState.value.copy(
                isFetching = true,
                statusMessage = "Lendo arquivo XML da nota...",
                errorTitle = null,
                errorMessage = null,
                errorAction = NfceErrorAction.NONE
            )
            val xmlContent = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val maxBytes = 2_000_000
                        val buffer = ByteArray(8192)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > maxBytes) {
                                return@runCatching null
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                }.getOrNull()
            }
            _nfceState.value = _nfceState.value.copy(isFetching = false)
            if (xmlContent.isNullOrBlank()) {
                _nfceState.value = _nfceState.value.copy(
                    statusMessage = null,
                    errorTitle = "Não foi possível ler o arquivo",
                    errorMessage = "Escolha um arquivo XML válido da nota fiscal (até 2 MB).",
                    errorAction = NfceErrorAction.TRY_PHOTO
                )
            } else {
                parseNfceXmlContent(xmlContent)
            }
        }
    }

    fun parseNfceXmlContent(xmlContent: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { NfceParser.parseNfceXml(xmlContent) }
            val defaultCat = uiState.value.categories.firstOrNull()?.id
            if (result.items.isNotEmpty()) {
                _nfceState.value = _nfceState.value.copy(
                    storeName = result.storeName,
                    detectedKey = result.accessKey ?: _nfceState.value.detectedKey,
                    parsedItems = prepareParsedItems(result.items, defaultCat),
                    statusMessage = result.message,
                    errorTitle = null,
                    errorMessage = null,
                    errorAction = NfceErrorAction.NONE
                )
            } else {
                _nfceState.value = _nfceState.value.copy(
                    statusMessage = null,
                    errorTitle = "Não foi possível ler o arquivo da nota",
                    errorMessage = result.message ?: "Confira se o arquivo escolhido é o XML completo da nota fiscal.",
                    errorAction = NfceErrorAction.TRY_PHOTO
                )
            }
        }
    }

    fun applyWebViewExtractedJson(rawJson: String, isAutoScan: Boolean = false) {
        val result = NfceParser.parseWebViewJson(rawJson, allowRawTextFallback = !isAutoScan)
        val defaultCat = uiState.value.categories.firstOrNull()?.id
        if (result.items.isNotEmpty()) {
            _nfceState.value = _nfceState.value.copy(
                storeName = result.storeName ?: _nfceState.value.storeName,
                parsedItems = prepareParsedItems(result.items, defaultCat),
                showWebPortal = false,
                statusMessage = "Pronto! Trouxemos ${result.items.size} produto(s) da nota para você conferir.",
                errorTitle = null,
                errorMessage = null,
                errorAction = NfceErrorAction.NONE
            )
        } else if (!isAutoScan) {
            _nfceState.value = _nfceState.value.copy(
                statusMessage = null,
                errorTitle = "Produtos ainda não apareceram",
                errorMessage = "Aguarde a lista de produtos carregar na página antes de clicar em trazer, ou volte e tire uma foto do cupom.",
                errorAction = NfceErrorAction.OPEN_BROWSER
            )
        }
    }

    fun toggleParsedItem(index: Int) {
        val current = _nfceState.value.parsedItems.toMutableList()
        if (index in current.indices) {
            current[index] = current[index].copy(selected = !current[index].selected)
            _nfceState.value = _nfceState.value.copy(parsedItems = current)
        }
    }

    fun updateParsedItemCategory(index: Int, categoryId: Long) {
        val current = _nfceState.value.parsedItems.toMutableList()
        if (index in current.indices) {
            current[index] = current[index].copy(categoryId = categoryId)
            _nfceState.value = _nfceState.value.copy(parsedItems = current)
        }
    }

    /**
     * Prepara os itens lidos da nota. Item que não casa por código nem por nome exato recebe
     * a sugestão por nome (ProductNameSuggester), marcada para a pessoa conferir na prévia.
     */
    private fun prepareParsedItems(items: List<ParsedNfceItem>, defaultCat: Long?): List<ParsedNfceItem> {
        val state = uiState.value
        val learned = state.checkouts
            .flatMap { CheckoutItemsSerializer.decode(it.itemsSummaryJson) }
            .filter { it.uniqueCode.isNotBlank() && it.name.isNotBlank() }
            .map { ProductNameSuggester.LearnedName(it.name, it.uniqueCode) }
        return items.map { item ->
            val base = item.copy(categoryId = defaultCat)
            val exact = ProductMatcher.findCanonicalMatch(state.products, state.aliases, item.code, item.name)
            if (exact != null) return@map base
            ProductNameSuggester.suggest(state.products, item.name, learned)
                ?.let { base.copy(linkedProductId = it.id, linkSuggested = true) }
                ?: base
        }
    }

    /** Liga o item da nota a um produto do estoque (ou desfaz, com null). */
    fun linkParsedItemProduct(index: Int, productId: Long?) {
        val current = _nfceState.value.parsedItems.toMutableList()
        if (index in current.indices) {
            current[index] = current[index].copy(linkedProductId = productId, linkSuggested = false)
            _nfceState.value = _nfceState.value.copy(parsedItems = current)
        }
    }

    fun confirmNfceImport(onSuccess: () -> Unit) {
        val state = _nfceState.value
        if (state.isImporting) return
        val ready = activeReadyState()
        if (ready == null) {
            _snackbarMessages.tryEmit("Aguarde a sincronização com a nuvem terminar antes de importar.")
            return
        }
        val defaultCat = uiState.value.categories.firstOrNull()?.id
        _nfceState.value = state.copy(
            isImporting = true,
            statusMessage = "Salvando produtos no estoque...",
            errorTitle = null,
            errorMessage = null,
            errorAction = NfceErrorAction.NONE
        )
        viewModelScope.launch {
            repository.importNfceItems(
                household = ready.household,
                existingProducts = ready.products,
                existingAliases = ready.aliases,
                items = state.parsedItems,
                storeName = state.storeName,
                defaultCategoryId = defaultCat,
                authorName = userName,
                nfceAccessKey = state.detectedKey.orEmpty(),
                nfceUrl = SefazPortals.sanitizeSefazUrl(state.inputQuery).orEmpty()
            ).fold(
                onSuccess = { count ->
                    if (count > 0) {
                        _snackbarMessages.tryEmit("$count produto(s) importado(s) para o estoque!")
                        _nfceState.value = NfceImportState(selectedPortal = state.selectedPortal)
                        onSuccess()
                    } else {
                        _nfceState.value = _nfceState.value.copy(isImporting = false)
                        _snackbarMessages.tryEmit("Marque pelo menos um produto antes de importar.")
                    }
                },
                onFailure = {
                    _nfceState.value = _nfceState.value.copy(
                        isImporting = false,
                        statusMessage = null,
                        errorTitle = "Não foi possível salvar os produtos",
                        errorMessage = "Confira sua conexão com a internet e tente novamente.",
                        errorAction = NfceErrorAction.NONE
                    )
                    emitResultError(it, "Falha ao importar produtos da nota.")
                }
            )
        }
    }

    class Factory(
        private val repository: FirestoreAstroRepository,
        private val prefs: ThemePreferencesRepository,
        private val localDb: AppDatabase,
        private val currentUserId: String,
        private val userEmail: String,
        private val userName: String
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AstroViewModel(
                repository = repository,
                prefs = prefs,
                localDb = localDb,
                currentUserId = currentUserId,
                userEmail = userEmail,
                userName = userName
            ) as T
        }
    }
}
