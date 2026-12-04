package com.example.data.repository

import com.example.data.local.ProductAliasEntity
import com.example.data.local.ProductEntity
import java.text.Normalizer

/**
 * Fonte única de verdade para normalização de nomes, geração de códigos únicos AST-XXXX
 * e correspondência canônica (por código AST/EAN/alias ou por nome normalizado) para evitar
 * duplicação de produtos entre mercados diferentes.
 */
object ProductMatcher {
    private val combiningMarksRegex = "\\p{InCombiningDiacriticalMarks}+".toRegex()
    private val multiSpaceRegex = "\\s+".toRegex()

    fun normalizeProductName(name: String): String {
        val decomposed = Normalizer.normalize(name.trim(), Normalizer.Form.NFD)
        return combiningMarksRegex.replace(decomposed, "")
            .lowercase()
            .replace(multiSpaceRegex, " ")
            .trim()
    }

    fun formatUniqueCode(sequence: Int): String {
        return "AST-${sequence.toString().padStart(4, '0')}"
    }

    fun nextUniqueSequence(products: List<ProductEntity>): Int {
        val maxSeq = products.mapNotNull { prod ->
            prod.uniqueCode.removePrefix("AST-").toIntOrNull()
        }.maxOrNull() ?: 0
        return maxSeq + 1
    }

    private val gtinLengths = setOf(8, 12, 13, 14)

    /** Dígito verificador GS1 (pesos 3 e 1 a partir da direita) do corpo de um GTIN. */
    fun gtinCheckDigit(body: String): Int {
        var sum = 0
        body.reversed().forEachIndexed { i, c -> sum += (c - '0') * if (i % 2 == 0) 3 else 1 }
        return (10 - sum % 10) % 10
    }

    /** true para GTIN-8, UPC-A (12), EAN-13 e GTIN-14 com dígito verificador correto. */
    fun isValidGtin(code: String): Boolean {
        if (code.length !in gtinLengths || !code.all(Char::isDigit)) return false
        return gtinCheckDigit(code.dropLast(1)) == code.last() - '0'
    }

    /**
     * Chave usada para comparar códigos. Num GTIN válido os zeros à esquerda não contam
     * (o UPC-A 012345678905 é o EAN-13 0012345678905) e o GTIN-14 de fardo (indicador 1 a 8)
     * vira o código da unidade. Códigos internos de mercado ficam como estão, para que o
     * "577" de um mercado não case com o "0000000000577" de outro.
     */
    fun codeMatchKey(rawCode: String): String {
        val clean = rawCode.trim()
        if (isValidGtin(clean)) {
            val unit = if (clean.length == 14 && clean[0] in '1'..'8') {
                val body = clean.substring(1, 13)
                body + gtinCheckDigit(body)
            } else {
                clean
            }
            val significant = unit.trimStart('0')
            if (significant.length >= 8) return significant
        }
        return clean.lowercase()
    }

    fun findByCode(
        products: List<ProductEntity>,
        aliases: List<ProductAliasEntity>,
        rawCode: String
    ): ProductEntity? {
        val cleanCode = rawCode.trim()
        if (cleanCode.isBlank()) return null
        val key = codeMatchKey(cleanCode)

        return products.firstOrNull {
            it.uniqueCode.equals(cleanCode, ignoreCase = true) ||
                (it.code.isNotBlank() && codeMatchKey(it.code) == key)
        } ?: aliases.firstOrNull {
            it.externalCode.isNotBlank() && codeMatchKey(it.externalCode) == key
        }?.let { alias ->
            products.firstOrNull { it.id == alias.productId }
        }
    }

    fun findByNormalizedName(
        products: List<ProductEntity>,
        name: String
    ): ProductEntity? {
        val target = normalizeProductName(name)
        if (target.isBlank()) return null
        return products.firstOrNull { normalizeProductName(it.name) == target }
    }

    fun findCanonicalMatch(
        products: List<ProductEntity>,
        aliases: List<ProductAliasEntity>,
        code: String,
        name: String
    ): ProductEntity? {
        return findByCode(products, aliases, code)
            ?: findByNormalizedName(products, name)
    }

    fun matchesSearch(
        product: ProductEntity,
        aliasesForProduct: List<ProductAliasEntity>,
        rawQuery: String
    ): Boolean {
        val q = rawQuery.trim()
        if (q.isEmpty()) return true
        val normalizedQ = normalizeProductName(q)
        return normalizeProductName(product.name).contains(normalizedQ) ||
            product.uniqueCode.contains(q, ignoreCase = true) ||
            product.code.contains(q, ignoreCase = true) ||
            aliasesForProduct.any { it.externalCode.contains(q, ignoreCase = true) }
    }
}
