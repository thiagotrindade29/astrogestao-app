package com.example.data.repository

import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

@Keep
data class CheckoutLineItem(
    val uniqueCode: String = "",
    val scannedCode: String = "",
    val name: String = "",
    val unit: String = "un",
    val quantity: Double = 1.0,
    val unitPrice: Double = 0.0
) {
    val subtotal: Double
        get() = quantity * unitPrice
}

object CheckoutItemsSerializer {

    private const val MAX_JSON_CHARS = 19_500

    fun encode(items: List<CheckoutLineItem>): String {
        if (items.isEmpty()) return ""
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                if (item.uniqueCode.isNotBlank()) put("u", item.uniqueCode.take(32))
                if (item.scannedCode.isNotBlank()) put("c", item.scannedCode.take(64))
                put("n", item.name.take(120))
                put("un", item.unit.take(20))
                put("q", QuantityUnitHelper.roundQuantity(item.quantity, item.unit))
                put("p", item.unitPrice.coerceAtLeast(0.0))
            }
            arr.put(obj)
            if (arr.toString().length > MAX_JSON_CHARS) {
                // Garante respeito estrito ao limite de 20.000 caracteres das regras do Firestore
                val trimmed = JSONArray()
                for (i in 0 until (arr.length() - 1)) {
                    trimmed.put(arr.get(i))
                }
                return trimmed.toString()
            }
        }
        return arr.toString()
    }

    fun decode(rawJson: String): List<CheckoutLineItem> {
        val clean = rawJson.trim()
        if (clean.isBlank() || !clean.startsWith("[")) return emptyList()
        return runCatching {
            val arr = JSONArray(clean)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("n", "").trim()
                    if (name.isBlank()) continue
                    add(
                        CheckoutLineItem(
                            uniqueCode = obj.optString("u", ""),
                            scannedCode = obj.optString("c", ""),
                            name = name,
                            unit = obj.optString("un", "un").ifBlank { "un" },
                            quantity = obj.optDouble("q", 1.0).coerceAtLeast(0.0),
                            unitPrice = obj.optDouble("p", 0.0).coerceAtLeast(0.0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
