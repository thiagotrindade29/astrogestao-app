package com.example.data.repository

import com.example.data.local.ProductEntity

/**
 * Sugere o produto do estoque para um item de nota que não casou por código nem por nome
 * exato. Os nomes do estoque costumam ser curtos ("CAFÉ") e os da nota longos e abreviados
 * ("CAFE PILAO TRAD 500G"), então a regra é: todas as palavras do produto do estoque
 * aparecem no nome da nota, depois de expandir as abreviações de cupom.
 *
 * Se mais de um produto servir, ganha o mais específico (mais letras casadas). Empate não
 * gera sugestão. A tela mostra o resultado como sugestão para a pessoa conferir.
 */
object ProductNameSuggester {

    /** Abreviações comuns em cupom fiscal. A chave já vem sem acento e em minúsculas. */
    private val abbreviations: Map<String, List<String>> = mapOf(
        "beb" to listOf("bebida"),
        "refri" to listOf("refrigerante"),
        "refrig" to listOf("refrigerante"),
        "ref" to listOf("refrigerante"),
        "bisc" to listOf("biscoito"),
        "biscoite" to listOf("biscoito"),
        "amac" to listOf("amaciante"),
        "desinf" to listOf("desinfetante"),
        "hig" to listOf("higienico"),
        "pap" to listOf("papel"),
        "marg" to listOf("margarina"),
        "mant" to listOf("manteiga"),
        "qjo" to listOf("queijo"),
        "qj" to listOf("queijo"),
        "muss" to listOf("mussarela"),
        "mucarela" to listOf("mussarela"),
        "iog" to listOf("iogurte"),
        "iogur" to listOf("iogurte"),
        "yourgute" to listOf("iogurte"),
        "iorgute" to listOf("iogurte"),
        "sab" to listOf("sabao", "sabonete"),
        "sabon" to listOf("sabonete"),
        "det" to listOf("detergente"),
        "deterg" to listOf("detergente"),
        "lava" to listOf("detergente"),
        "louca" to listOf("detergente"),
        "sanit" to listOf("sanitaria"),
        "acuc" to listOf("acucar"),
        "acu" to listOf("acucar"),
        "mac" to listOf("macarrao"),
        "macarr" to listOf("macarrao"),
        "fgo" to listOf("frango"),
        "frgo" to listOf("frango"),
        "file" to listOf("filezinho", "file"),
        "choc" to listOf("chocolate"),
        "chocol" to listOf("chocolate"),
        "lte" to listOf("leite"),
        "lt" to listOf("leite", "lata"),
        "cx" to listOf("caixa"),
        "uht" to listOf("caixa"),
        "feij" to listOf("feijao"),
        "rosq" to listOf("rosquinha"),
        "desf" to listOf("desfiado"),
        "cerv" to listOf("cerveja"),
        "pane" to listOf("panettone"),
        "panetone" to listOf("panettone"),
        "lat" to listOf("lata"),
        "abs" to listOf("absorvente"),
        "absorv" to listOf("absorvente"),
        "sh" to listOf("shampoo"),
        "shamp" to listOf("shampoo"),
        "cond" to listOf("condicionador"),
        "cr" to listOf("creme"),
        "maion" to listOf("maionese"),
        "sard" to listOf("sardinha"),
        "azeit" to listOf("azeitona"),
        "panet" to listOf("panettone"),
        "chocot" to listOf("chocottone"),
        "torr" to listOf("torrada"),
        "goiab" to listOf("goiabada"),
        "achoc" to listOf("achocolatado"),
        "lamp" to listOf("lampada"),
        "toal" to listOf("toalha"),
        "cotonete" to listOf("cotonetes"),
        "hast" to listOf("cotonetes"),
        "floc" to listOf("flocao"),
        "calab" to listOf("calabresa"),
        "lingui" to listOf("linguica"),
        "ling" to listOf("linguica"),
        "pipoc" to listOf("pipoca"),
        "dc" to listOf("doce")
    )

    /** Palavras que não ajudam a identificar o produto. */
    private val stopWords = setOf(
        "de", "da", "do", "das", "dos", "com", "c", "em", "e", "p", "para", "a", "o",
        "un", "und", "unid", "kg", "g", "gr", "l", "ml", "pct", "pc", "fd", "tp", "s", "sc"
    )

    /**
     * Categorias que o cupom põe antes do produto ("BEB REFRI COCA COLA", "ACHOC NESCAU").
     * Elas são puladas na hora de achar a palavra que diz o tipo do produto.
     */
    private val leadingCategories = setOf(
        "beb", "bebida", "refri", "refrig", "ref", "refrigerante", "achoc", "achocolatado"
    )

    private val sizeToken = Regex("^\\d+([.,]\\d+)?(kg|g|gr|l|lt|ml|un|und|m|cm|mm|w|x)?$")

    private fun tokens(name: String): List<String> =
        ProductMatcher.normalizeProductName(name)
            .replace(Regex("[^a-z0-9]+"), " ")
            .split(' ')
            .filter { it.isNotBlank() && it !in stopWords && !sizeToken.matches(it) }

    /** Palavras da nota, com as abreviações expandidas e pares vizinhos juntados ("coca cola" -> "cocacola"). */
    private fun noteVocabulary(noteName: String): Set<String> {
        val base = tokens(noteName)
        val out = mutableSetOf<String>()
        base.forEach { t ->
            out.add(t)
            abbreviations[t]?.let(out::addAll)
        }
        base.zipWithNext { a, b -> out.add(a + b) }
        return out
    }

    /** Palavras do produto do estoque, já trocando a abreviação pela forma usada no dicionário. */
    private fun stockWords(stockName: String): List<String> =
        tokens(stockName).map { t -> abbreviations[t]?.singleOrNull() ?: t }

    /**
     * Última palavra de um nome que chegou perto do limite do cupom (muitos mercados cortam a
     * descrição em 20 letras: "ENROLADINHO CALABRE"). Só ela pode ser um pedaço de palavra.
     */
    private fun truncatedTail(noteName: String): String? {
        val normalized = ProductMatcher.normalizeProductName(noteName).trim()
        if (normalized.length < 18) return null
        return tokens(noteName).lastOrNull()?.takeIf { it.length >= 4 }
    }

    private fun wordFound(word: String, vocabulary: Set<String>, tail: String? = null): Boolean {
        if (word in vocabulary) return true
        // Pedaço de palavra só na palavra cortada pelo limite do cupom. Sem essa trava,
        // "MACA" (maçã) virava "macarrao" e "GOIABA" virava "goiabada".
        if (tail != null && word.startsWith(tail)) return true
        return vocabulary.any { v ->
            (word.length >= 4 && v.startsWith(word) && v.length - word.length <= 2) ||
                (word.length >= 5 && v.length >= 5 && editDistanceAtMostOne(word, v))
        }
    }

    private fun editDistanceAtMostOne(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                i++; j++
                continue
            }
            if (++edits > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return edits + (a.length - i) + (b.length - j) <= 1
    }

    /** Nome que veio numa nota já importada e o produto (AST) em que ele entrou. */
    data class LearnedName(val noteName: String, val uniqueCode: String)

    /**
     * Ordem das tentativas:
     * 1. o mesmo nome já entrou antes num produto (veio de outro mercado, com outro código);
     * 2. todas as palavras do produto do estoque aparecem no nome da nota;
     * 3. o nome é parecido com um nome já importado ("DET LIQ LIMPOL" com "DET LIQ YPE NEUTRO").
     *
     * Os nomes aprendidos vêm das compras importadas: cada vínculo confirmado na prévia vira
     * exemplo para as notas seguintes.
     */
    fun suggest(
        products: List<ProductEntity>,
        noteName: String,
        learned: List<LearnedName> = emptyList()
    ): ProductEntity? {
        val byCode = products.associateBy { it.uniqueCode }
        val target = ProductMatcher.normalizeProductName(noteName)
        if (target.isBlank()) return null
        learned.firstOrNull { ProductMatcher.normalizeProductName(it.noteName) == target }
            ?.let { byCode[it.uniqueCode] }
            ?.let { return it }
        return suggestFromStockNames(products, noteName)
            ?: suggestFromLearnedNames(byCode, noteName, learned)
    }

    /** Palavra na forma do dicionário: "det" e "detergente" viram a mesma coisa. */
    private fun canonical(token: String): String = abbreviations[token]?.first() ?: token

    private fun suggestFromLearnedNames(
        byCode: Map<String, ProductEntity>,
        noteName: String,
        learned: List<LearnedName>
    ): ProductEntity? {
        val words = tokens(noteName).map(::canonical)
        if (words.size < 2) return null
        val wordSet = words.toSet()

        val bestByProduct = mutableMapOf<String, Double>()
        learned.forEach { pair ->
            if (pair.uniqueCode !in byCode) return@forEach
            val other = tokens(pair.noteName).map(::canonical)
            // O tipo do produto costuma ser a primeira palavra do cupom ("DET", "BISC", "LEITE").
            if (other.isEmpty() || other.first() != words.first()) return@forEach
            val shared = wordSet.intersect(other.toSet()).size
            if (shared < 2) return@forEach
            val score = shared.toDouble() / maxOf(wordSet.size, other.toSet().size)
            if (score < 0.5) return@forEach
            bestByProduct[pair.uniqueCode] = maxOf(bestByProduct[pair.uniqueCode] ?: 0.0, score)
        }

        val ranked = bestByProduct.entries.sortedByDescending { it.value }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)
        if (second != null && second.value == best.value) return null
        return byCode[best.key]
    }

    private fun suggestFromStockNames(products: List<ProductEntity>, noteName: String): ProductEntity? {
        val vocabulary = noteVocabulary(noteName)
        if (vocabulary.isEmpty()) return null
        val noteTokens = tokens(noteName).dropWhile { it in leadingCategories }
            .ifEmpty { tokens(noteName) }
        val tail = truncatedTail(noteName)
        // A primeira palavra do cupom é o tipo do produto. "CHOC LACTA 85G CAFE" é chocolate,
        // não café; "TORRADA DE MANTEIGA" é torrada.
        val first = noteTokens.first()
        val firstVocabulary = buildSet {
            add(first)
            abbreviations[first]?.let(::addAll)
            noteTokens.getOrNull(1)?.let { add(first + it) }
        }
        val firstTail = tail?.takeIf { noteTokens.size == 1 }

        val scored = products.mapNotNull { product ->
            val words = stockWords(product.name)
            if (words.isEmpty() || words.none { it.length >= 3 }) return@mapNotNull null
            if (!words.all { wordFound(it, vocabulary, tail) }) return@mapNotNull null
            if (words.none { wordFound(it, firstVocabulary, firstTail) }) return@mapNotNull null
            product to words.sumOf { it.length }
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull() ?: return null
        val second = scored.getOrNull(1)
        if (second != null && second.second == best.second) return null
        return best.first
    }
}
