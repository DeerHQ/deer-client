package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le tabelle HTML degli appunti, come le copiano Excel, Google Fogli e le pagine web. */
class HtmlTablesTest {

    @Test
    void laTabellaDiExcelSiLeggeConIntestazioneEntitaEColspan() {
        String excel = """
                <html xmlns:o="urn:schemas-microsoft-com:office:office"><head><style>td {mso-number-format:General}
                </style></head><body><!--StartFragment--><table border=0 cellpadding=0>
                 <col width=87><tr height=20>
                  <td height=20 class=xl65 width=87>Codice</td>
                  <td class=xl65>Nome&nbsp;e cognome</td>
                  <td>Città</td>
                 </tr>
                 <tr><td>007</td><td>Rossi &amp; figli</td><td>Bologna</td></tr>
                 <tr><td colspan=2>unito</td><td>&#8364; 5</td></tr>
                </table><!--EndFragment--></body></html>""";
        assertTrue(HtmlTables.hasTable(excel));
        List<List<String>> rows = HtmlTables.parse(excel);
        assertEquals(List.of("Codice", "Nome e cognome", "Città"), rows.get(0));
        assertEquals(List.of("007", "Rossi & figli", "Bologna"), rows.get(1));
        assertEquals(List.of("unito", "", "€ 5"), rows.get(2));
    }

    @Test
    void laTabellaDiGoogleFogliConTagInterniEACapo() {
        String sheets = "<meta charset='utf-8'><google-sheets-html-origin><table xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<colgroup><col width=\"100\"/></colgroup><tbody><tr style=\"height:21px;\"><td><span>a</span></td>"
                + "<td>riga<br/>due</td></tr><tr><td>1</td><td></td></tr></tbody></table>";
        assertEquals(List.of(List.of("a", "riga\ndue"), List.of("1", "")), HtmlTables.parse(sheets));
    }

    @Test
    void senzaTabellaNonCeNulla() {
        assertFalse(HtmlTables.hasTable("<p>testo</p>"));
        assertTrue(HtmlTables.parse("<p>testo</p>").isEmpty());
        assertTrue(HtmlTables.parse(null).isEmpty());
    }

    @Test
    void laTabellaScrittaSiRileggeUgualeEFaEscape() {
        List<String> headers = List.of("id", "nota <b>");
        List<List<String>> rows = List.of(List.of("1", "a & b"), Arrays.asList("2", null), List.of("3", "x\ny"));
        String html = HtmlTables.write(headers, rows);
        assertTrue(html.contains("<th>nota &lt;b&gt;</th>"), html);
        assertTrue(html.contains("<td>a &amp; b</td>"), html);
        List<List<String>> back = HtmlTables.parse(html);
        assertEquals(List.of("id", "nota <b>"), back.get(0));
        assertEquals(List.of("1", "a & b"), back.get(1));
        assertEquals(List.of("2", ""), back.get(2));
        assertEquals(List.of("3", "x\ny"), back.get(3));
    }

    @Test
    void unaCellaUnitaInVerticaleTieneLeAltreNellaLoroColonna() {
        assertEquals(List.of(List.of("zona", "codice", "importo"), List.of("Nord", "101", "35"),
                List.of("", "102", "47"), List.of("Sud", "103", "59")), HtmlTables.parse("""
                <table>
                <tr><th>zona</th><th>codice</th><th>importo</th></tr>
                <tr><td rowspan="2">Nord</td><td>101</td><td>35</td></tr>
                <tr><td>102</td><td>47</td></tr>
                <tr><td>Sud</td><td>103</td><td>59</td></tr>
                </table>"""));
    }

    @Test
    void leCelleUniteNelleDueDirezioniOccupanoTutteLeLoroColonne() {
        assertEquals(List.of(List.of("a", "b", "", "c"), List.of("d", "", "", "e"), List.of("f", "", "", "g"),
                List.of("h", "i")), HtmlTables.parse("""
                <table><tr><td>a</td><td rowspan=3 colspan=2>b</td><td>c</td></tr>
                <tr><td>d</td><td>e</td></tr><tr><td>f</td><td>g</td></tr><tr><td>h</td><td>i</td></tr></table>"""));
    }

    @Test
    void unaCellaUnitaNonPassaDalGruppoDiRigheAQuelloDopo() {
        assertEquals(List.of(List.of("x", "y"), List.of("", "z"), List.of("1", "2"), List.of("3", "4")),
                HtmlTables.parse("""
                <table><thead><tr><th rowspan="0">x</th><th>y</th></tr><tr><th>z</th></tr></thead>
                <tbody><tr><td rowspan="1">1</td><td>2</td></tr><tr><td>3</td><td>4</td></tr></tbody></table>"""));
    }
}
