package com.example

import com.example.data.local.ProductEntity
import com.example.data.repository.ProductNameSuggester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductNameSuggesterTest {

    private val estoque = listOf(
        ProductEntity(id = 1, uniqueCode = "AST-0001", name = "CAFÉ"),
        ProductEntity(id = 2, uniqueCode = "AST-0002", name = "COCACOLA"),
        ProductEntity(id = 3, uniqueCode = "AST-0003", name = "BISCOITO"),
        ProductEntity(id = 4, uniqueCode = "AST-0004", name = "BISCOITO ROSQUINHA"),
        ProductEntity(id = 5, uniqueCode = "AST-0005", name = "LEITE DE CAIXA"),
        ProductEntity(id = 6, uniqueCode = "AST-0006", name = "PAPEL HIGIÊNICO"),
        ProductEntity(id = 7, uniqueCode = "AST-0007", name = "CEREAL"),
        ProductEntity(id = 8, uniqueCode = "AST-0008", name = "NESCAL"),
        ProductEntity(id = 9, uniqueCode = "AST-0009", name = "QUEIJO MUSSARELA")
    )

    private fun sugestao(nomeNaNota: String) = ProductNameSuggester.suggest(estoque, nomeNaNota)?.uniqueCode

    @Test
    fun `nome curto do estoque casa com o nome longo da nota`() {
        assertEquals("AST-0001", sugestao("CAFE PILAO TRAD 500G"))
    }

    @Test
    fun `expande abreviacoes e junta palavras vizinhas`() {
        assertEquals("AST-0002", sugestao("BEB REFRI COCA COLA 15L"))
        assertEquals("AST-0006", sugestao("PAPEL HIG NEVE FOLHA DUPLA 12UN"))
        assertEquals("AST-0009", sugestao("QJO MUSSARELA FAT KG"))
        assertEquals("AST-0005", sugestao("LEITE UHT INTEG ITALAC 1L"))
    }

    @Test
    fun `prefere o produto mais especifico`() {
        assertEquals("AST-0004", sugestao("BISC ROSQUINHA MABEL COCO 300G"))
        assertEquals("AST-0003", sugestao("BISC RECH OREO 90G"))
    }

    @Test
    fun `nao sugere quando falta palavra do produto do estoque`() {
        assertNull(sugestao("LEITE COND MOCA 395G"))
        assertNull(sugestao("GRANULADO TRELELE 406 CHOCOLATE"))
    }

    @Test
    fun `nao sugere em caso de empate`() {
        // CEREAL casa exato e NESCAL casa com NESCAU por uma letra: empate, sem sugestão.
        assertNull(sugestao("CEREAL NESTLE NESCAU 210G"))
    }

    private val lavaLouca = ProductEntity(id = 20, uniqueCode = "AST-0020", name = "SABÃO LAVA LOUÇA")
    private val biscoito = ProductEntity(id = 21, uniqueCode = "AST-0021", name = "BISCOITO")
    private val aprendidos = listOf(
        ProductNameSuggester.LearnedName("DET LIQ YPE NEUTRO 500ML", "AST-0020"),
        ProductNameSuggester.LearnedName("BISC RECH OREO 90G", "AST-0021")
    )

    @Test
    fun `nome igual a um ja importado em outro mercado casa com o mesmo produto`() {
        val s = ProductNameSuggester.suggest(listOf(lavaLouca), "det liq ype neutro 500ml", aprendidos)
        assertEquals("AST-0020", s?.uniqueCode)
    }

    @Test
    fun `nome parecido com um ja importado recebe a mesma sugestao`() {
        val s = ProductNameSuggester.suggest(listOf(lavaLouca, biscoito), "DET LIQ LIMPOL 500ML", aprendidos)
        assertEquals("AST-0020", s?.uniqueCode)
    }

    @Test
    fun `nome aprendido de outro tipo de produto nao vale`() {
        // Divide "LIQ" e "NEUTRO" com o detergente, mas começa com outra palavra.
        assertNull(ProductNameSuggester.suggest(listOf(lavaLouca), "SABONETE LIQ NEUTRO", aprendidos))
    }

    @Test
    fun `aprendido de produto apagado e ignorado`() {
        assertNull(ProductNameSuggester.suggest(listOf(biscoito), "DET LIQ LIMPOL 500ML", aprendidos))
    }
}
