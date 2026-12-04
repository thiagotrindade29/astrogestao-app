package com.example.data.remote

import com.google.firebase.firestore.FieldValue

/**
 * Campos dos documentos gravados em várias partes do repositório.
 *
 * As regras do Firestore exigem `hasAll` e `hasOnly` com a lista exata de campos:
 * um campo esquecido ou a mais derruba a gravação. Com o mapa montado num lugar só,
 * um campo novo entra em todas as gravações de uma vez, e `FirestoreDocFieldsTest`
 * compara estas chaves com as de `firestore.rules`.
 *
 * Os limites de tamanho dos textos são os mesmos das regras.
 */
object FirestoreDocFields {

    const val MAX_PRODUCT_NAME = 160
    const val MAX_UNIT = 20
    const val MAX_REASON = 300
    const val MAX_AUTHOR = 100
    const val MAX_MARKET_NAME = 100

    /** Documento de `households/{id}/stockMovements/{localId}`. */
    fun movement(
        household: HouseholdDoc,
        localId: Long,
        productId: Long,
        productNameSnapshot: String,
        productUnitSnapshot: String,
        type: String,
        quantityDelta: Double,
        previousBalance: Double,
        newBalance: Double,
        unitPrice: Double,
        totalValue: Double,
        reason: String,
        authorName: String,
        timestampMillis: Long
    ): Map<String, Any> = mapOf(
        "householdId" to household.docId,
        "memberUids" to household.memberUids,
        "localId" to localId,
        "productId" to productId,
        "productNameSnapshot" to productNameSnapshot.take(MAX_PRODUCT_NAME),
        "productUnitSnapshot" to productUnitSnapshot.take(MAX_UNIT),
        "type" to type,
        "quantityDelta" to quantityDelta,
        "previousBalance" to previousBalance,
        "newBalance" to newBalance,
        "unitPrice" to unitPrice,
        "totalValue" to totalValue,
        "reason" to reason.take(MAX_REASON),
        "authorName" to authorName.take(MAX_AUTHOR),
        "timestampMillis" to timestampMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    /** Documento de `households/{id}/productAliases/{localId}`. */
    fun alias(
        household: HouseholdDoc,
        localId: Long,
        productId: Long,
        externalCode: String,
        marketName: String,
        createdAtMillis: Long
    ): Map<String, Any> = mapOf(
        "householdId" to household.docId,
        "memberUids" to household.memberUids,
        "localId" to localId,
        "productId" to productId,
        "externalCode" to externalCode,
        "marketName" to marketName.take(MAX_MARKET_NAME),
        "createdAtMillis" to createdAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
