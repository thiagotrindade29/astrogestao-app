package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.CategoryEntity
import com.example.data.local.HouseholdUserEntity
import com.example.data.local.MarketCheckoutEntity
import com.example.data.local.MovementType
import com.example.data.local.ProductAliasEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StockMovementEntity
import com.example.data.repository.CheckoutItemsSerializer
import com.example.data.repository.CheckoutLineItem
import com.example.data.repository.ProductMatcher
import com.example.data.repository.QuantityUnitHelper
import com.example.data.repository.VersionComparator
import com.example.notifications.LowStockReminderPolicy
import com.example.ui.components.formatQty
import com.example.ui.viewmodel.AstroUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AstroRepositoryRobolectricTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `room database stores and clears migrated local tables cleanly`() = runTest {
        val catId = db.categoryDao().insert(
            CategoryEntity(
                name = "Despensa",
                colorHex = 0xFF5B3DF5,
                sectorNote = "Armário",
                singleConsumption = false
            )
        )
        val prodId = db.productDao().insert(
            ProductEntity(
                uniqueCode = ProductMatcher.formatUniqueCode(1),
                code = "7891000100103",
                name = "Café 500g",
                categoryId = catId,
                unit = "un",
                quantity = 2.0,
                minStock = 1.0,
                unitPrice = 18.0
            )
        )
        db.productAliasDao().insert(
            ProductAliasEntity(
                productId = prodId,
                externalCode = "INT-CAFE-01",
                marketName = "Mercado Central"
            )
        )
        db.stockMovementDao().insert(
            StockMovementEntity(
                productId = prodId,
                productNameSnapshot = "Café 500g",
                productUnitSnapshot = "un",
                type = MovementType.ENTRADA,
                quantityDelta = 2.0,
                previousBalance = 0.0,
                newBalance = 2.0,
                unitPrice = 18.0,
                totalValue = 36.0,
                reason = "Compra semanal",
                authorName = "Maria"
            )
        )
        db.marketCheckoutDao().insert(
            MarketCheckoutEntity(
                storeName = "Mercado Central",
                totalAmount = 36.0,
                itemCount = 1,
                savedToStock = true,
                authorName = "Maria"
            )
        )
        db.householdUserDao().insert(
            HouseholdUserEntity(name = "Maria", email = "maria@casa.com", role = "Administrador")
        )

        assertEquals(1, db.categoryDao().getAllOnce().size)
        assertEquals(1, db.productDao().getAllOnce().size)
        assertEquals(1, db.productAliasDao().getAllOnce().size)
        assertEquals(1, db.stockMovementDao().getAllOnce().size)
        assertEquals(1, db.marketCheckoutDao().getAllOnce().size)
        assertEquals(1, db.householdUserDao().observeAll().first().size)

        db.marketCheckoutDao().deleteAll()
        db.productAliasDao().deleteAll()
        db.stockMovementDao().deleteAll()
        db.productDao().deleteAll()
        db.categoryDao().deleteAll()
        db.householdUserDao().deleteAll()

        assertTrue(db.productDao().getAllOnce().isEmpty())
        assertTrue(db.categoryDao().getAllOnce().isEmpty())
        assertTrue(db.stockMovementDao().getAllOnce().isEmpty())
    }

    @Test
    fun `canonical product matcher deduplicates across internal and ean codes`() {
        val existing = listOf(
            ProductEntity(
                id = 10L,
                uniqueCode = "AST-0001",
                code = "7890001112223",
                name = "Leite Integral 1L",
                unit = "un",
                quantity = 2.0,
                unitPrice = 4.50
            )
        )
        val aliases = listOf(
            ProductAliasEntity(
                id = 1L,
                productId = 10L,
                externalCode = "COD-INTERNO-SUL-99",
                marketName = "Supermercado Sul"
            )
        )

        val matchedByAlias = ProductMatcher.findCanonicalMatch(
            products = existing,
            aliases = aliases,
            code = "COD-INTERNO-SUL-99",
            name = "Outro Nome"
        )
        val matchedByName = ProductMatcher.findCanonicalMatch(
            products = existing,
            aliases = aliases,
            code = "NOVO-999",
            name = "  LEITE INTEGRAL 1L "
        )

        assertNotNull(matchedByAlias)
        assertEquals(10L, matchedByAlias?.id)
        assertNotNull(matchedByName)
        assertEquals(10L, matchedByName?.id)
        assertEquals(2, ProductMatcher.nextUniqueSequence(existing))
        assertEquals("AST-0002", ProductMatcher.formatUniqueCode(2))
    }

    @Test
    fun `single consumption category suppresses low stock alerts and lazy ui state aggregates correctly`() {
        val singleCat = CategoryEntity(
            id = 1L,
            name = "Consumo Único",
            colorHex = 0xFFDB2777,
            sectorNote = "Lanches imediatos",
            singleConsumption = true
        )
        val regularCat = CategoryEntity(
            id = 2L,
            name = "Despensa",
            colorHex = 0xFF5B3DF5,
            singleConsumption = false
        )

        val coxinha = ProductEntity(
            id = 100L,
            uniqueCode = "AST-0001",
            name = "Coxinha 60gr",
            categoryId = singleCat.id,
            unit = "un",
            quantity = 0.0,
            minStock = 1.0,
            unitPrice = 4.59
        )
        val arroz = ProductEntity(
            id = 200L,
            uniqueCode = "AST-0002",
            name = "Arroz 5kg",
            categoryId = regularCat.id,
            unit = "pct",
            quantity = 0.0,
            minStock = 1.0,
            unitPrice = 25.90
        )

        val now = System.currentTimeMillis()
        val movements = listOf(
            StockMovementEntity(
                id = 1L,
                productId = arroz.id,
                productNameSnapshot = arroz.name,
                productUnitSnapshot = arroz.unit,
                type = MovementType.ENTRADA,
                quantityDelta = 2.0,
                previousBalance = 0.0,
                newBalance = 2.0,
                unitPrice = 25.90,
                totalValue = 51.80,
                reason = "Compra",
                authorName = "Maria",
                timestampMillis = now
            ),
            StockMovementEntity(
                id = 2L,
                productId = coxinha.id,
                productNameSnapshot = coxinha.name,
                productUnitSnapshot = coxinha.unit,
                type = MovementType.SAIDA,
                quantityDelta = -1.0,
                previousBalance = 1.0,
                newBalance = 0.0,
                unitPrice = 4.59,
                totalValue = 4.59,
                reason = "Lanche",
                authorName = "Maria",
                timestampMillis = now
            )
        )

        val state = AstroUiState(
            isLoading = false,
            categories = listOf(singleCat, regularCat),
            products = listOf(coxinha, arroz),
            movements = movements,
            onlyLowStock = true
        ).warmDerivedCache()

        assertFalse(state.isProductLowStock(coxinha))
        assertTrue(state.isProductLowStock(arroz))
        assertEquals(1, state.restockAlertsCount)
        assertEquals(listOf(arroz.id), state.lowStockProducts.map { it.id })
        assertEquals(listOf(arroz.id), state.filteredProducts.map { it.id })
        assertEquals(51.80, state.totalPurchasesSpent, 0.001)
        assertEquals(4.59, state.totalConsumedValue, 0.001)

        val expectedMonthLabel = Instant.ofEpochMilli(now)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMM", Locale.forLanguageTag("pt-BR")))
        assertEquals(5, state.monthlySpending.size)
        assertEquals(expectedMonthLabel, state.monthlySpending.last().monthLabel)
        assertEquals(51.80, state.monthlySpending.last().purchases, 0.001)
        assertEquals(4.59, state.monthlySpending.last().consumption, 0.001)
    }

    @Test
    fun `version comparator handles semantic version updates accurately`() {
        assertTrue(VersionComparator.isUpdateAvailable("1.1.0", "1.2.0"))
        assertTrue(VersionComparator.isUpdateAvailable("1.1.0", "1.10.0"))
        assertTrue(VersionComparator.isUpdateAvailable("1.1.0", "v2.0.0"))
        assertFalse(VersionComparator.isUpdateAvailable("1.1.0", "1.1.0"))
        assertFalse(VersionComparator.isUpdateAvailable("1.2.0", "1.1.9"))
        assertFalse(VersionComparator.isUpdateAvailable("1.1.0", ""))
    }

    @Test
    fun `low stock reminder policy notifies once per item set and respects cooldown`() {
        val arroz = ProductEntity(id = 10L, name = "Arroz 5kg", quantity = 0.0, minStock = 1.0)
        val cafe = ProductEntity(id = 20L, name = "Café 500g", quantity = 1.0, minStock = 2.0)
        val t0 = 1_700_000_000_000L

        assertFalse(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = emptyList(),
                notificationsEnabled = true,
                lastNotifiedSignature = "",
                lastNotifiedAtMillis = 0L,
                nowMillis = t0
            )
        )
        assertFalse(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = listOf(arroz),
                notificationsEnabled = false,
                lastNotifiedSignature = "",
                lastNotifiedAtMillis = 0L,
                nowMillis = t0
            )
        )
        assertTrue(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = listOf(arroz),
                notificationsEnabled = true,
                lastNotifiedSignature = "",
                lastNotifiedAtMillis = 0L,
                nowMillis = t0
            )
        )
        val sig1 = LowStockReminderPolicy.buildSignature(listOf(arroz))
        assertFalse(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = listOf(arroz),
                notificationsEnabled = true,
                lastNotifiedSignature = sig1,
                lastNotifiedAtMillis = t0,
                nowMillis = t0 + 60_000L
            )
        )
        assertTrue(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = listOf(arroz, cafe),
                notificationsEnabled = true,
                lastNotifiedSignature = sig1,
                lastNotifiedAtMillis = t0,
                nowMillis = t0 + 60_000L
            )
        )
        assertTrue(
            LowStockReminderPolicy.shouldSendReminder(
                lowStockProducts = listOf(arroz),
                notificationsEnabled = true,
                lastNotifiedSignature = sig1,
                lastNotifiedAtMillis = t0,
                nowMillis = t0 + LowStockReminderPolicy.REMINDER_COOLDOWN_MS + 1_000L
            )
        )
    }

    @Test
    fun `quantity unit helper handles unit-aware steps conversions and scale barcodes`() {
        assertEquals("kg", QuantityUnitHelper.normalizeUnit("KILO"))
        assertEquals("g", QuantityUnitHelper.normalizeUnit("gr"))
        assertEquals("L", QuantityUnitHelper.normalizeUnit("lt"))
        assertEquals("ml", QuantityUnitHelper.normalizeUnit("MLS"))

        // Step up/down respeita a unidade de medida
        assertEquals(1.1, QuantityUnitHelper.stepUp(1.0, "kg"), 0.0001)
        assertEquals(0.05, QuantityUnitHelper.stepDown(0.15, "kg"), 0.0001)
        assertEquals(0.001, QuantityUnitHelper.stepDown(0.05, "kg"), 0.0001)
        assertEquals(150.0, QuantityUnitHelper.stepUp(100.0, "g"), 0.001)
        assertEquals(50.0, QuantityUnitHelper.stepUp(1.0, "g"), 0.001)
        assertEquals(2.0, QuantityUnitHelper.stepUp(1.0, "un"), 0.001)
        assertEquals(1.0, QuantityUnitHelper.stepDown(1.0, "un"), 0.001)

        // Conversão métrica g <-> kg e ml <-> L
        assertTrue(QuantityUnitHelper.canConvertBetween("g", "kg"))
        assertEquals(0.325, QuantityUnitHelper.convertQuantity(325.0, "g", "kg"), 0.0001)
        assertEquals(50.0, QuantityUnitHelper.convertUnitPrice(0.05, "g", "kg"), 0.0001)
        assertEquals(2500.0, QuantityUnitHelper.convertQuantity(2.5, "L", "ml"), 0.001)

        // Código de balança EAN-13 brasileiro (2 + PPPPP + 0 + VVVVV + D)
        val parsedScale = QuantityUnitHelper.parseBrazilianScaleBarcode("2001230014905")
        assertNotNull(parsedScale)
        assertEquals("00123", parsedScale?.pluCode)
        assertTrue(parsedScale?.pluCandidates?.contains("123") == true)
        assertEquals(14.90, parsedScale?.embeddedValueAsReais ?: 0.0, 0.001)
        assertEquals(1.490, parsedScale?.embeddedWeightAsKg ?: 0.0, 0.001)

        // Formatação com 3 casas para gramas em kg
        assertEquals("0,325", formatQty(0.325))
    }

    @Test
    fun `checkout provenance and serialized items roundtrip cleanly within firestore limits`() = runTest {
        val lineItems = listOf(
            CheckoutLineItem(
                uniqueCode = "AST-0001",
                scannedCode = "7891000100103",
                name = "Queijo Mussarela",
                unit = "kg",
                quantity = 0.325,
                unitPrice = 49.90
            ),
            CheckoutLineItem(
                uniqueCode = "AST-0002",
                scannedCode = "",
                name = "Arroz 5kg",
                unit = "pct",
                quantity = 2.0,
                unitPrice = 25.90
            )
        )
        val encoded = CheckoutItemsSerializer.encode(lineItems)
        assertTrue(encoded.length <= 20_000)

        val decoded = CheckoutItemsSerializer.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("Queijo Mussarela", decoded[0].name)
        assertEquals(0.325, decoded[0].quantity, 0.0001)
        assertEquals("kg", decoded[0].unit)

        val sampleKey = "42261100000000000000650010000001231000001234"
        db.marketCheckoutDao().insert(
            MarketCheckoutEntity(
                storeName = "Atacadão Norte",
                notes = "Compra da semana",
                totalAmount = 68.02,
                itemCount = 2,
                savedToStock = true,
                authorName = "Maria",
                nfceAccessKey = sampleKey,
                nfceUrl = "https://sat.sef.sc.gov.br/nfce/consulta?p=$sampleKey|2|1|1|ABCD",
                itemsSummaryJson = encoded
            )
        )
        val saved = db.marketCheckoutDao().getAllOnce()
        assertEquals(1, saved.size)
        assertEquals("Atacadão Norte", saved.first().storeName)
        assertEquals(sampleKey, saved.first().nfceAccessKey)
        assertEquals(2, CheckoutItemsSerializer.decode(saved.first().itemsSummaryJson).size)
    }
}
