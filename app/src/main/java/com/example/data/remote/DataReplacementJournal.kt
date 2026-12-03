package com.example.data.remote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Restaurar backup e carregar o catálogo de exemplo trocam todos os dados da casa.
 * O Firestore aceita no máximo 500 operações por lote, então a troca é feita em
 * vários lotes e pode parar no meio (sem internet, app fechado).
 *
 * O diário guarda no aparelho em que fase a troca estava e quais documentos eram
 * os antigos, para o app terminar o trabalho depois:
 * - [Phase.WRITING]: os dados novos estavam sendo gravados. Os antigos continuam
 *   todos lá; desfazer é apagar o que não está em [PendingReplacement.oldPaths].
 * - [Phase.DELETING]: os novos já estão completos. Terminar é apagar os antigos.
 */
data class PendingReplacement(
    val householdId: String,
    val phase: Phase,
    val oldPaths: List<String>,
    val previousNextProductSeq: Long
) {
    enum class Phase { WRITING, DELETING }

    fun toJson(): String = JSONObject().apply {
        put("householdId", householdId)
        put("phase", phase.name)
        put("previousNextProductSeq", previousNextProductSeq)
        put("oldPaths", JSONArray(oldPaths))
    }.toString()

    companion object {
        fun fromJson(raw: String): PendingReplacement? = runCatching {
            val obj = JSONObject(raw)
            val paths = obj.getJSONArray("oldPaths")
            PendingReplacement(
                householdId = obj.getString("householdId").also { require(it.isNotBlank()) },
                phase = Phase.valueOf(obj.getString("phase")),
                oldPaths = List(paths.length()) { paths.getString(it) },
                previousNextProductSeq = obj.optLong("previousNextProductSeq", 1L)
            )
        }.getOrNull()
    }
}

interface ReplacementJournalStore {
    /** Checagem barata, sem ler o conteúdo; chamada a cada atualização da casa. */
    fun hasPending(): Boolean
    fun load(): PendingReplacement?
    fun save(entry: PendingReplacement)
    fun clear()
}

class InMemoryReplacementJournalStore : ReplacementJournalStore {
    @Volatile private var entry: PendingReplacement? = null
    override fun hasPending(): Boolean = entry != null
    override fun load(): PendingReplacement? = entry
    override fun save(entry: PendingReplacement) { this.entry = entry }
    override fun clear() { entry = null }
}

class FileReplacementJournalStore(private val file: File) : ReplacementJournalStore {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "pending_data_replacement.json"))

    override fun hasPending(): Boolean = file.exists()

    @Synchronized
    override fun load(): PendingReplacement? {
        if (!file.exists()) return null
        val entry = PendingReplacement.fromJson(file.readText(Charsets.UTF_8))
        if (entry == null) file.delete()
        return entry
    }

    @Synchronized
    override fun save(entry: PendingReplacement) {
        // Grava num temporário e renomeia, para um app fechado no meio não deixar JSON pela metade.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(entry.toJson(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    @Synchronized
    override fun clear() {
        file.delete()
    }
}

class DataReplacementIncompleteException(cause: Throwable) : Exception(
    "Os dados novos já foram gravados, mas a remoção dos antigos não terminou. " +
        "O app conclui sozinho quando a conexão voltar.",
    cause
)
