package com.example

import com.example.data.nfce.SefazPortals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SefazWebViewNavigationTest {

    @Test
    fun `pagina principal aceita portais oficiais`() {
        assertTrue(SefazPortals.isOfficialPortalPageUrl("https://sat.sef.sc.gov.br/tax.NET/Sat.DFe.NFCe.Web/Consultas/ConsultaPublicaNFCe.aspx"))
        assertTrue(SefazPortals.isOfficialPortalPageUrl("https://www.nfce.fazenda.sp.gov.br/qrcode?p=35261144907800000000650010000000011000000016|2|1|1|ABC"))
    }

    @Test
    fun `pagina principal recusa hosts fora do governo`() {
        assertFalse(SefazPortals.isOfficialPortalPageUrl("https://www.google.com/recaptcha/api2/anchor"))
        assertFalse(SefazPortals.isOfficialPortalPageUrl("https://sefaz.gov.br.golpe.com/nfce"))
        assertFalse(SefazPortals.isOfficialPortalPageUrl("https://golpegov.br/nfce"))
        assertFalse(SefazPortals.isOfficialPortalPageUrl("http://www.sefaz.rs.gov.br/NFCE/NFCE-COM.aspx"))
        assertFalse(SefazPortals.isOfficialPortalPageUrl("https://10.0.0.1/nfce"))
        assertFalse(SefazPortals.isOfficialPortalPageUrl("javascript:alert(1)"))
    }

    @Test
    fun `iframe de captcha continua permitido`() {
        assertTrue(SefazPortals.isAllowedWebViewNavigationUrl("https://www.google.com/recaptcha/api2/anchor"))
        assertTrue(SefazPortals.isAllowedWebViewNavigationUrl("https://newassets.hcaptcha.com/captcha/v1/abc"))
    }

    @Test
    fun `navegador externo so abre portal oficial`() {
        assertNull(SefazPortals.sanitizeSefazUrl("https://www.google.com/search?q=nfce"))
        assertTrue(SefazPortals.sanitizeSefazUrl("https://www.sefaz.rs.gov.br/NFCE/NFCE-COM.aspx") != null)
        // Destinos reais dos redirecionamentos dos portais (testados em 03/12/2026)
        assertTrue(SefazPortals.sanitizeSefazUrl("https://nfce.sefaz.pe.gov.br:444/nfce-web/consultarNFCe") != null)
        assertNull(SefazPortals.sanitizeSefazUrl("https://nfce.sefaz.pe.gov.br:8443/nfce-web/consultarNFCe"))
        assertTrue(SefazPortals.isOfficialPortalPageUrl("https://nfce.sefaz.pe.gov.br:444/nfce-web/consultarNFCe"))
        assertTrue(SefazPortals.isOfficialPortalPageUrl("https://sso.acesso.gov.br/authorize?client_id=p-dfe-portal.svrs.rs.gov.br"))
        assertTrue(SefazPortals.isOfficialPortalPageUrl("https://app.sefa.pa.gov.br/consulta-nfce/#/consulta"))
    }

    @Test
    fun `so os portais do CE e do MA podem usar HTTP`() {
        val ce = "http://nfce.sefaz.ce.gov.br/pages/ShowNFCe.html?p=23261144907800000000650010000000011000000016|2|1|1|ABC"
        val ma = "http://www.nfce.sefaz.ma.gov.br/portal/consultarNFCe.jsp?p=21261144907800000000650010000000011000000016|2|1|1|ABC"
        assertTrue(SefazPortals.sanitizeSefazUrl(ce)!!.startsWith("http://nfce.sefaz.ce.gov.br/"))
        assertTrue(SefazPortals.sanitizeSefazUrl(ma)!!.startsWith("http://www.nfce.sefaz.ma.gov.br/"))
        // HTTPS nesses hosts não funciona, então vira HTTP
        assertTrue(SefazPortals.sanitizeSefazUrl("https://nfce.sefaz.ce.gov.br/pages/consultaNota.jsf")!!.startsWith("http://"))
        assertTrue(SefazPortals.isOfficialPortalPageUrl(ce))
        assertTrue(SefazPortals.isOfficialPortalPageUrl(ma))
        // Outros hosts, subdomínios e portas continuam só em HTTPS
        assertFalse(SefazPortals.isAllowedWebViewNavigationUrl("http://sefaz.ce.gov.br/nfce"))
        assertFalse(SefazPortals.isAllowedWebViewNavigationUrl("http://x.nfce.sefaz.ce.gov.br/nfce"))
        assertFalse(SefazPortals.isAllowedWebViewNavigationUrl("http://nfce.sefaz.ma.gov.br/portal/consultarNFCe.jsp"))
        assertFalse(SefazPortals.isAllowedWebViewNavigationUrl("http://nfce.sefaz.ce.gov.br:8080/pages/consultaNota.jsf"))
        assertTrue(SefazPortals.sanitizeSefazUrl("http://www.fazenda.pr.gov.br/nfce/consulta")!!.startsWith("https://"))
    }

    @Test
    fun `catalogo usa HTTPS fora do CE e do MA`() {
        SefazPortals.allPortals.forEach { portal ->
            val expected = if (portal.ufSigla == "CE" || portal.ufSigla == "MA") "http://" else "https://"
            assertTrue(portal.ufSigla, portal.url.startsWith(expected))
            // Inclui o endereço do PA, que tem fragmento (#/consulta)
            assertEquals(portal.ufSigla, portal.url, SefazPortals.sanitizeSefazUrl(portal.url))
            assertTrue(portal.ufSigla, SefazPortals.isOfficialPortalPageUrl(portal.url))
        }
    }
}
