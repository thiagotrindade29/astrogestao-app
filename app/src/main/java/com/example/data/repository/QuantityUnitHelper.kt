package com.example.data.repository

import kotlin.math.abs
import kotlin.math.roundToLong

enum class UnitCategory {
    DISCRETE, // un, pct, cx
    WEIGHT,   // kg, g
    VOLUME    // L, ml
}

data class ParsedScaleBarcode(
    val fullCode: String,
    val pluCode: String,
    val pluCandidates: List<String>,
    val embeddedValueAsReais: Double,
    val embeddedWeightAsKg: Double
)

object QuantityUnitHelper {

    val allUnits: List<String> = listOf("un", "kg", "g", "L", "ml", "pct", "cx")

    fun normalizeUnit(raw: String): String {
        val cleaned = raw.trim().lowercase()
        return when (cleaned) {
            "kg", "kilo", "quilo", "kgs" -> "kg"
            "g", "gr", "grama", "gramas" -> "g"
            "l", "lt", "litro", "litros" -> "L"
            "ml", "mls", "mililitro", "mililitros" -> "ml"
            "pct", "pacote", "pacotes" -> "pct"
            "cx", "caixa", "caixas" -> "cx"
            "un", "und", "unid", "unidade", "unidades", "pc", "pç", "" -> "un"
            else -> raw.trim().take(20).ifBlank { "un" }
        }
    }

    fun categoryOf(unit: String): UnitCategory {
        return when (normalizeUnit(unit)) {
            "kg", "g" -> UnitCategory.WEIGHT
            "L", "ml" -> UnitCategory.VOLUME
            else -> UnitCategory.DISCRETE
        }
    }

    fun isContinuousMeasure(unit: String): Boolean {
        val cat = categoryOf(unit)
        return cat == UnitCategory.WEIGHT || cat == UnitCategory.VOLUME
    }

    fun minQuantityForUnit(unit: String): Double {
        return when (normalizeUnit(unit)) {
            "kg", "L" -> 0.001
            "g", "ml" -> 1.0
            else -> 1.0
        }
    }

    fun stepForUnit(unit: String): Double {
        return when (normalizeUnit(unit)) {
            "kg", "L" -> 0.100
            "g", "ml" -> 50.0
            else -> 1.0
        }
    }

    fun quickIncrementsForUnit(unit: String): List<Pair<String, Double>> {
        return when (normalizeUnit(unit)) {
            "kg" -> listOf("+50g" to 0.050, "+100g" to 0.100, "+250g" to 0.250, "+500g" to 0.500, "+1kg" to 1.0)
            "g" -> listOf("+50g" to 50.0, "+100g" to 100.0, "+250g" to 250.0, "+500g" to 500.0)
            "L" -> listOf("+100ml" to 0.100, "+250ml" to 0.250, "+500ml" to 0.500, "+1L" to 1.0)
            "ml" -> listOf("+50ml" to 50.0, "+100ml" to 100.0, "+250ml" to 250.0, "+500ml" to 500.0)
            else -> listOf("+1" to 1.0, "+2" to 2.0, "+5" to 5.0, "+10" to 10.0)
        }
    }

    fun roundQuantity(qty: Double, unit: String): Double {
        val safe = qty.coerceAtLeast(0.0)
        return when (normalizeUnit(unit)) {
            "kg", "L" -> (safe * 1000.0).roundToLong() / 1000.0
            "g", "ml" -> (safe * 100.0).roundToLong() / 100.0
            else -> (safe * 100.0).roundToLong() / 100.0
        }
    }

    fun stepUp(currentQty: Double, unit: String): Double {
        val norm = normalizeUnit(unit)
        val step = stepForUnit(norm)
        val next = if (norm == "g" || norm == "ml") {
            if (currentQty <= 1.0) step else currentQty + step
        } else {
            currentQty + step
        }
        return roundQuantity(next.coerceAtLeast(minQuantityForUnit(norm)), norm)
    }

    fun stepDown(currentQty: Double, unit: String): Double {
        val norm = normalizeUnit(unit)
        val step = stepForUnit(norm)
        val min = minQuantityForUnit(norm)
        val next = (currentQty - step).coerceAtLeast(min)
        return roundQuantity(next, norm)
    }

    fun canConvertBetween(fromUnit: String, toUnit: String): Boolean {
        val f = normalizeUnit(fromUnit)
        val t = normalizeUnit(toUnit)
        if (f.equals(t, ignoreCase = true)) return true
        return (f == "kg" && t == "g") ||
            (f == "g" && t == "kg") ||
            (f == "L" && t == "ml") ||
            (f == "ml" && t == "L")
    }

    fun convertQuantity(quantity: Double, fromUnit: String, toUnit: String): Double {
        val f = normalizeUnit(fromUnit)
        val t = normalizeUnit(toUnit)
        if (f == t) return roundQuantity(quantity, t)
        val converted = when {
            f == "g" && t == "kg" -> quantity / 1000.0
            f == "kg" && t == "g" -> quantity * 1000.0
            f == "ml" && t == "L" -> quantity / 1000.0
            f == "L" && t == "ml" -> quantity * 1000.0
            else -> quantity
        }
        return roundQuantity(converted, t)
    }

    fun convertUnitPrice(unitPrice: Double, fromUnit: String, toUnit: String): Double {
        val f = normalizeUnit(fromUnit)
        val t = normalizeUnit(toUnit)
        if (f == t) return unitPrice.coerceAtLeast(0.0)
        val converted = when {
            f == "g" && t == "kg" -> unitPrice * 1000.0
            f == "kg" && t == "g" -> unitPrice / 1000.0
            f == "ml" && t == "L" -> unitPrice * 1000.0
            f == "L" && t == "ml" -> unitPrice / 1000.0
            else -> unitPrice
        }
        return ((converted.coerceAtLeast(0.0) * 10000.0).roundToLong()) / 10000.0
    }

    /**
     * Interpreta códigos EAN-13 de balança brasileira (iniciados por '2', padrão Filizola/Toledo):
     * Formato típico: 2 + PPPPP (código interno) + 0 + VVVVV (valor centavos ou peso gramas) + D (dígito verificador),
     * ou 2 + PPPP + VVVVVV + D. Retorna possíveis códigos PLU para matching e os dois valores decodificados.
     */
    fun parseBrazilianScaleBarcode(rawCode: String): ParsedScaleBarcode? {
        val digits = rawCode.trim().filter { it.isDigit() }
        if (digits.length != 13 || !digits.startsWith("2")) return null

        val plu5 = digits.substring(1, 6)
        val plu4 = digits.substring(1, 5)
        val plu6 = digits.substring(1, 7)
        val value5Raw = digits.substring(7, 12).toLongOrNull() ?: return null
        if (value5Raw <= 0L) return null

        val candidates = linkedSetOf<String>().apply {
            add(plu5)
            add(plu5.trimStart('0').ifBlank { "0" })
            add(plu4)
            add(plu4.trimStart('0').ifBlank { "0" })
            add(plu6)
            add(plu6.trimStart('0').ifBlank { "0" })
            add("BAL-${plu5.trimStart('0').ifBlank { "0" }}")
        }.filter { it.isNotBlank() }

        return ParsedScaleBarcode(
            fullCode = digits,
            pluCode = plu5,
            pluCandidates = candidates,
            embeddedValueAsReais = value5Raw / 100.0,
            embeddedWeightAsKg = value5Raw / 1000.0
        )
    }

    fun isSameMeasure(a: Double, b: Double, epsilon: Double = 0.0005): Boolean {
        return abs(a - b) <= epsilon
    }
}
