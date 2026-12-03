package com.example.data.repository

import com.example.data.local.ProductEntity

data class PosCheckoutEntry(
    val canonicalProductId: Long?,
    val uniqueCode: String = "",
    val scannedCode: String,
    val name: String,
    val unit: String,
    val quantity: Double,
    val unitPrice: Double,
    val categoryId: Long?
)

data class CanonicalResolution(
    val product: ProductEntity,
    val matchedBy: String,
    val linkedNewAlias: Boolean
)

data class BackupRestoreSummary(
    val categoriesRestored: Int,
    val productsRestored: Int,
    val aliasesRestored: Int,
    val movementsRestored: Int,
    val checkoutsRestored: Int
)
