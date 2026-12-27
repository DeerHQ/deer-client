package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** La pulizia dell'HTML per l'anteprima: nessun codice, nessun indirizzo, HTML ben formato. */
class AnteprimaHtmlTest {
    @Test
    void restanoITagDiTestoETabellaSenzaAttributi() {
        assertEquals("<p>Ciao <b>Ada</b></p>", HtmlSanitizer.sanitize("<P class=x style=\"color:red\">Ciao <B>Ada</b></p>"));
        assertEquals("<table><tr><td colspan=\"2\" align=\"center\">x</td></tr></table>",
                HtmlSanitizer.sanitize("<table><tr><td colspan='2' align=CENTER onclick='x()'>x</td></tr></table>"));
        assertEquals("<td>x</td>", HtmlSanitizer.sanitize("<td colspan=\"2;background:url(x)\">x</td>"));
        assertEquals("a<br />b<hr />", HtmlSanitizer.sanitize("a<br>b<hr/>"));
    }

    @Test
    void scriptStiliEContenutiAttiviSparisconoConTuttoIlContenuto() {
        for (String bad : List.of("<script>alert(1)</script>", "<SCRIPT src=//x.example/a.js></SCRIPT>",
                "<style>body{background:url(http://x.example/t.png)}</style>",
                "<iframe src=\"https://x.example\">dentro</iframe>", "<object data=x></object>",
                "<svg><script>alert(1)</script></svg>", "<template><img src=x></template>",
                "<noscript><img src=http://x.example></noscript>")) {
            assertEquals("ok", HtmlSanitizer.sanitize(bad + "ok"), bad);
        }
        assertEquals("", HtmlSanitizer.sanitize("<script>mai chiuso"));
    }

    @Test
    void nelRisultatoNonRestaNessunIndirizzo() {
        String evil = "<a href=\"https://x.example\" onmouseover=alert(1)>link</a>"
                + "<img src=\"http://x.example/p.png\" alt=\"logo\" onerror=\"alert(1)\">"
                + "<link rel=stylesheet href=//x.example/s.css><meta http-equiv=refresh content=\"0;url=http://x\">"
                + "<base href=http://x.example/><form action=http://x><input value=1></form>"
                + "<div style=\"background-image:url(http://x.example/t)\">testo</div>"
                + "<video src=http://x.example/v.mp4></video><body background=http://x.example/b.png>";
        String out = HtmlSanitizer.sanitize(evil).toLowerCase(Locale.ROOT);
        for (String banned : List.of("http", "//x", "href", "src", "url(", "on", "style", "<a", "<img", "<link",
                "<meta", "<base", "<form", "<input", "<video", "background")) {
            assertFalse(out.contains(banned), banned + " in " + out);
        }
        assertTrue(out.contains("link"));
        assertTrue(out.contains("[logo]"), "l'immagine lascia il testo alternativo");
        assertTrue(out.contains("<div>testo</div>"));
    }

    @Test
    void ilTestoSiScriveConLeEntitaEITagSiChiudono() {
        assertEquals("1 &lt; 2 &amp;&amp; 3 &gt; 2 &amp; &egrave;", HtmlSanitizer.sanitize("1 < 2 && 3 > 2 & &egrave;"));
        assertEquals("<ul><li>a<b>b</b></li></ul>", HtmlSanitizer.sanitize("<ul><li>a<b>b</ul>"));
        assertEquals("<p>x</p>", HtmlSanitizer.sanitize("<p>x</p></div></p>"));
        assertEquals("&quot;&#39;", HtmlSanitizer.sanitize("\"'"));
        assertEquals("", HtmlSanitizer.sanitize("<!-- <script>alert(1)</script> -->"));
        assertEquals("x", HtmlSanitizer.sanitize("<!DOCTYPE html><?xml x?>x"));
    }

    @Test
    void lAnteprimaEsTestoConStileSenzaCodice() {
        List<HtmlPreview.Run> runs = HtmlPreview.render("<h1>Titolo</h1><p>Ciao <b>Ada</b> e <i>Grace</i>"
                + "<script>alert(1)</script></p><pre>a  b</pre><img src=\"http://x.example/p.png\" alt=\"logo\">");
        StringBuilder text = new StringBuilder();
        runs.forEach(r -> text.append(r.text()));
        assertEquals("Titolo\nCiao Ada e Grace\na  b\n[logo]", text.toString());
        assertEquals(new HtmlPreview.Run("Titolo", true, false, false, 1), runs.getFirst());
        assertTrue(runs.contains(new HtmlPreview.Run("Ada", true, false, false, 0)));
        assertTrue(runs.contains(new HtmlPreview.Run("Grace", false, true, false, 0)));
        assertTrue(runs.contains(new HtmlPreview.Run("a  b", false, false, true, 0)), "nel pre gli spazi restano");
        assertFalse(text.toString().contains("alert"));
        assertFalse(text.toString().contains("http"));
    }

    @Test
    void elenchiETabelleDiventanoRigheDiTesto() {
        String text = String.join("", HtmlPreview.render("<ul><li>uno</li><li>due<ol><li>a</li><li>b</li></ol></li>"
                + "</ul><table><tr><th>Nome</th><th>Età</th></tr><tr><td>Ada</td><td>36</td></tr></table>")
                .stream().map(HtmlPreview.Run::text).toList());
        assertEquals("• uno\n• due\n  1. a\n  2. b\nNome\tEtà\nAda\t36", text);
    }

    @Test
    void leEntitaSiRisolvono() {
        String text = String.join("", HtmlPreview.render("1 &lt; 2 &amp; &egrave; &#233; &#x263A; &sconosciuta;")
                .stream().map(HtmlPreview.Run::text).toList());
        assertEquals("1 < 2 & è é ☺ &sconosciuta;", text);
    }

    @Test
    void ilTestoSemplicePerQuandoNonCeLAnteprima() {
        assertEquals("Titolo\nriga 1\nA\tB", HtmlSanitizer.plainText(
                "<h1>Titolo</h1><p>riga 1</p><script>x</script><table><tr><td>A</td><td>B</td></tr></table>"));
    }

    @Test
    void lHtmlSiRiconosceDalTipoODallInizio() {
        assertEquals(ValueMode.HTML, ValueFormats.detect("text", "<!DOCTYPE html><html><body>x</body></html>"));
        assertEquals(ValueMode.HTML, ValueFormats.detect("text", "  <HTML><p>x"));
        assertEquals(ValueMode.HTML, ValueFormats.detect("text/html", "<p>x</p>"));
        assertEquals(ValueMode.XML, ValueFormats.detect("text", "<a><b/></a>"));
    }
}
