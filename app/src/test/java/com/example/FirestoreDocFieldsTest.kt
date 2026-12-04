package com.example

import com.example.data.remote.FirestoreDocFields
import com.example.data.remote.HouseholdDoc
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Garante que os campos gravados pelo app são exatamente os que firestore.rules
 * aceita (hasOnly). Se alguém mudar um lado sem o outro, este teste falha antes
 * de o app publicado começar a ter gravações recusadas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FirestoreDocFieldsTest {

    private val household = HouseholdDoc(docId = "casa1", memberUids = listOf("uid1"))

    private fun rulesFieldsFor(collection: String): Set<String> {
        val rules = listOf(File("../firestore.rules"), File("firestore.rules"))
            .first { it.exists() }
            .readText()
        val block = rules.substringAfter("match /$collection/")
        val hasOnly = Regex("""keys\(\)\.hasOnly\(\[([^\]]*)\]\)""").find(block)
            ?: error("hasOnly não encontrado para $collection")
        return Regex("'([A-Za-z]+)'").findAll(hasOnly.groupValues[1]).map { it.groupValues[1] }.toSet()
    }

    @Test
    fun `movimentacao grava exatamente os campos das regras`() {
        val fields = FirestoreDocFields.movement(
            household = household,
            localId = 1L,
            productId = 2L,
            productNameSnapshot = "Arroz",
            productUnitSnapshot = "un",
            type = "ENTRADA",
            quantityDelta = 1.0,
            previousBalance = 0.0,
            newBalance = 1.0,
            unitPrice = 5.0,
            totalValue = 5.0,
            reason = "teste",
            authorName = "Ana",
            timestampMillis = 1L
        )
        assertEquals(rulesFieldsFor("stockMovements"), fields.keys)
    }

    @Test
    fun `codigo vinculado grava exatamente os campos das regras`() {
        val fields = FirestoreDocFields.alias(
            household = household,
            localId = 1L,
            productId = 2L,
            externalCode = "7891000100103",
            marketName = "Mercado",
            createdAtMillis = 1L
        )
        assertEquals(rulesFieldsFor("productAliases"), fields.keys)
    }

    @Test
    fun `textos longos sao cortados no limite das regras`() {
        val fields = FirestoreDocFields.movement(
            household = household,
            localId = 1L,
            productId = 2L,
            productNameSnapshot = "x".repeat(500),
            productUnitSnapshot = "u".repeat(50),
            type = "SAIDA",
            quantityDelta = -1.0,
            previousBalance = 1.0,
            newBalance = 0.0,
            unitPrice = 0.0,
            totalValue = 0.0,
            reason = "r".repeat(400),
            authorName = "a".repeat(200),
            timestampMillis = 1L
        )
        assertEquals(160, (fields["productNameSnapshot"] as String).length)
        assertEquals(20, (fields["productUnitSnapshot"] as String).length)
        assertEquals(300, (fields["reason"] as String).length)
        assertEquals(100, (fields["authorName"] as String).length)
    }
}
