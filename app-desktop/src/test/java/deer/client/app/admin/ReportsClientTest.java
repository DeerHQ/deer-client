package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ReportsClientTest {

    @Test
    void lIndirizzoDiScaricamentoCodificaPercorsoEParametri() {
        assertEquals("https://s/reportserver?%2FVendite%20Italia&rs:Command=Render&rs:Format=PDF&Anno=2026",
                ReportsClient.renderUrl("https://s/Reports", "/Vendite Italia", "PDF", "Anno=2026"));
    }
}
