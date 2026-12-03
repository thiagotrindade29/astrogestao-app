package com.example.ui.viewmodel

import com.example.data.local.CategoryEntity
import com.example.data.local.HouseholdUserEntity
import com.example.data.local.MarketCheckoutEntity
import com.example.data.local.MovementType
import com.example.data.local.ProductAliasEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StockMovementEntity
import com.example.data.nfce.ParsedNfceItem
import com.example.data.nfce.RegionalPortal
import com.example.data.nfce.SefazPortals
import com.example.data.repository.ParsedScaleBarcode
import com.example.data.repository.ProductMatcher
import com.example.data.repository.QuantityUnitHelper
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MonthlySpendingPoint(
    val monthLabel: String,
    val purchases: Double,
    val consumption: Double
)

data class CategoryStockValue(
    val categoryName: String,
    val colorHex: Long,
    val value: Double,
    val itemCount: Int,
    val fraction: Float
)

data class PendingScaleMatch(
    val product: ProductEntity,
    val parsedScale: ParsedScaleBarcode
)

data class PosCartItem(
    val key: String,
    val canonicalProductId: Long?,
    val uniqueCode: String,
    val scannedCode: String,
    val name: String,
    val unit: String,
    val quantity: Double,
    val unitPrice: Double,
    val previousPrice: Double?,
    val categoryId: Long?
) {
    val normalizedUnit: String
        get() = QuantityUnitHelper.normalizeUnit(unit)

    val subtotal: Double
        get() = quantity * unitPrice
}

data class PosMarketState(
    val storeName: String = "Supermercado",
    val notes: String = "",
    val searchQuery: String = "",
    val saveToStock: Boolean = true,
    val cartItems: List<PosCartItem> = emptyList(),
    val unmatchedScannedCode: String? = null,
    val unmatchedScaleInfo: ParsedScaleBarcode? = null,
    val pendingScaleMatch: PendingScaleMatch? = null,
    val lastRemovedItem: PosCartItem? = null,
    /** true enquanto a compra está sendo gravada; bloqueia um segundo toque em Finalizar. */
    val isFinalizing: Boolean = false
) {
    val totalAmount: Double
        get() = cartItems.sumOf { it.subtotal }
}

enum class NfceErrorAction {
    NONE,
    OPEN_BROWSER,
    TRY_PHOTO,
    CLEAR_INPUT
}

data class NfceImportState(
    val activeTab: Int = 0,
    val selectedPortal: RegionalPortal = SefazPortals.allPortals.first(),
    val inputQuery: String = "",
    val rawReceiptTextInput: String = "",
    val detectedKey: String? = null,
    val activePortalUrl: String = SefazPortals.allPortals.first().url,
    val showWebPortal: Boolean = false,
    val isFetching: Boolean = false,
    val isImporting: Boolean = false,
    val storeName: String? = null,
    val parsedItems: List<ParsedNfceItem> = emptyList(),
    val statusMessage: String? = null,
    val errorTitle: String? = null,
    val errorMessage: String? = null,
    val errorAction: NfceErrorAction = NfceErrorAction.NONE
)

data class AppUpdateInfo(
    val currentVersionName: String,
    val latestVersionName: String,
    val isUpdateAvailable: Boolean,
    val isBelowMinimum: Boolean = false,
    val isDismissed: Boolean = false,
    val releaseNotes: String = "",
    val downloadUrl: String = ""
)

data class AstroUiState(
    val isLoading: Boolean = true,
    val isLoggedIn: Boolean = false,
    val currentUserId: String = "",
    val userEmail: String = "",
    val userName: String = "",
    val householdId: String = "",
    val householdName: String = "",
    val householdInviteCode: String = "",
    val householdOwnerUid: String = "",
    val memberCount: Int = 1,
    val hasLocalMigrationAvailable: Boolean = false,
    val cloudErrorMessage: String? = null,
    val isSyncingWorkspace: Boolean = false,
    val isDeletingAccount: Boolean = false,
    val isDarkMode: Boolean = false,
    val lowStockNotificationsEnabled: Boolean = true,
    val appUpdateInfo: AppUpdateInfo? = null,
    val isCheckingUpdate: Boolean = false,
    val categories: List<CategoryEntity> = emptyList(),
    val products: List<ProductEntity> = emptyList(),
    val aliases: List<ProductAliasEntity> = emptyList(),
    val movements: List<StockMovementEntity> = emptyList(),
    val checkouts: List<MarketCheckoutEntity> = emptyList(),
    val users: List<HouseholdUserEntity> = emptyList(),
    val productSearchQuery: String = "",
    val selectedCategoryId: Long? = null,
    val onlyLowStock: Boolean = false,
    val movementFilterType: MovementType? = null
) {
    val isHouseholdOwner: Boolean
        get() = currentUserId.isNotBlank() && currentUserId == householdOwnerUid

    val categoryMap: Map<Long, CategoryEntity> by lazy {
        categories.associateBy { it.id }
    }

    val aliasesByProductId: Map<Long, List<ProductAliasEntity>> by lazy {
        aliases.groupBy { it.productId }
    }

    val registeredProductCount: Int
        get() = products.size

    val totalUnitsInStock: Double by lazy {
        products.sumOf { it.quantity }
    }

    val totalEstimatedValue: Double by lazy {
        products.sumOf { it.estimatedTotalValue }
    }

    fun isSingleConsumptionCategory(categoryId: Long?): Boolean =
        categoryId != null && categoryMap[categoryId]?.singleConsumption == true

    fun isProductLowStock(product: ProductEntity): Boolean =
        product.isLowStock && !isSingleConsumptionCategory(product.categoryId)

    val lowStockProducts: List<ProductEntity> by lazy {
        products.filter { isProductLowStock(it) }
    }

    val restockAlertsCount: Int
        get() = lowStockProducts.size

    val expiringIn30Days: List<ProductEntity> by lazy {
        val limit = System.currentTimeMillis() + 30L * 86_400_000L
        products
            .filter { it.expiryDateMillis != null && it.expiryDateMillis <= limit }
            .sortedBy { it.expiryDateMillis }
    }

    val filteredProducts: List<ProductEntity> by lazy {
        products.filter { product ->
            val productAliases = aliasesByProductId[product.id].orEmpty()
            val matchesQuery = ProductMatcher.matchesSearch(product, productAliases, productSearchQuery)
            val matchesCategory = selectedCategoryId == null || product.categoryId == selectedCategoryId
            val matchesLowStock = !onlyLowStock || isProductLowStock(product)
            matchesQuery && matchesCategory && matchesLowStock
        }
    }

    val filteredMovements: List<StockMovementEntity> by lazy {
        movements.filter { movement ->
            movementFilterType == null || movement.type == movementFilterType
        }
    }

    val totalPurchasesSpent: Double by lazy {
        movements.filter { it.type == MovementType.ENTRADA }.sumOf { it.totalValue } +
            checkouts.filter { !it.savedToStock }.sumOf { it.totalAmount }
    }

    val totalConsumedValue: Double by lazy {
        movements.filter { it.type == MovementType.SAIDA }.sumOf { it.totalValue }
    }

    val monthlySpending: List<MonthlySpendingPoint> by lazy {
        val zone = ZoneId.systemDefault()
        val labelFormatter = DateTimeFormatter.ofPattern("MMM", Locale("pt", "BR"))
        val currentMonth = YearMonth.now(zone)
        val buckets = linkedMapOf<YearMonth, Triple<String, DoubleArray, Unit>>()
        for (offset in -4L..0L) {
            val ym = currentMonth.plusMonths(offset)
            buckets[ym] = Triple(ym.atDay(1).format(labelFormatter), doubleArrayOf(0.0, 0.0), Unit)
        }
        movements.forEach { mv ->
            val ym = YearMonth.from(Instant.ofEpochMilli(mv.timestampMillis).atZone(zone))
            val bucket = buckets[ym] ?: return@forEach
            when (mv.type) {
                MovementType.ENTRADA -> bucket.second[0] += mv.totalValue
                MovementType.SAIDA -> bucket.second[1] += mv.totalValue
                MovementType.AJUSTE -> Unit
            }
        }
        checkouts.forEach { ck ->
            if (!ck.savedToStock) {
                val ym = YearMonth.from(Instant.ofEpochMilli(ck.timestampMillis).atZone(zone))
                buckets[ym]?.second?.let { totals -> totals[0] += ck.totalAmount }
            }
        }
        buckets.values.map { (label, totals, _) ->
            MonthlySpendingPoint(
                monthLabel = label,
                purchases = totals[0],
                consumption = totals[1]
            )
        }
    }

    val categoryStockValues: List<CategoryStockValue> by lazy {
        val grouped = products.groupBy { it.categoryId }
        val maxVal = grouped.values
            .maxOfOrNull { list -> list.sumOf { it.estimatedTotalValue } }
            ?.coerceAtLeast(1.0) ?: 1.0
        grouped.map { (catId, list) ->
            val cat = catId?.let { categoryMap[it] }
            val sum = list.sumOf { it.estimatedTotalValue }
            CategoryStockValue(
                categoryName = cat?.name ?: "Sem categoria",
                colorHex = cat?.colorHex ?: 0xFF64748B,
                value = sum,
                itemCount = list.size,
                fraction = (sum / maxVal).toFloat().coerceIn(0.06f, 1f)
            )
        }.sortedByDescending { it.value }
    }

    fun warmDerivedCache(): AstroUiState {
        categoryMap
        aliasesByProductId
        lowStockProducts
        expiringIn30Days
        filteredProducts
        filteredMovements
        monthlySpending
        categoryStockValues
        return this
    }
}
