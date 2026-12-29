package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.transfer.CopiedTable;
import deer.client.transfer.HtmlTables;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Appunti, trascinamento e copie locali, senza interfaccia. */
class DatiInEntrataTest {

    @Test
    void lIntestazioneIncollataSiAbbinaAlleColonneAncheSenzaAccentiNeMaiuscole() {
        List<String> labels = List.of("id", "nome", "città", "data_nascita");
        assertEquals(List.of(1, 3, -1), ClipboardTables.matchHeader(List.of("Nome", "Data nascita", "extra"),
                labels).orElseThrow());
        assertEquals(List.of(2, 0), ClipboardTables.matchHeader(List.of("CITTA", "ID"), labels).orElseThrow());
        assertTrue(ClipboardTables.matchHeader(List.of("Ada", "Londra", "x"), labels).isEmpty(),
                "una riga di dati non è un'intestazione");
    }

    @Test
    void unaPrimaRigaCheSomigliaSoloInParteAiNomiNonSiScartaDaSola() {
        List<String> labels = List.of("id", "nome", "citta", "credito");
        List<String> data = List.of("Ada", "Torino");
        for (List<String> first : List.of(List.of("nome", "Roma"), List.of("NÓME", "Roma"), List.of("nome"))) {
            assertEquals(ClipboardTables.FirstRow.UNSURE, ClipboardTables.firstRow(List.of(first, data), labels));
        }
        assertEquals(ClipboardTables.FirstRow.DATA,
                ClipboardTables.firstRow(List.of(List.of("etichetta", "Roma"), data), labels));
        assertEquals(ClipboardTables.FirstRow.HEADER,
                ClipboardTables.firstRow(List.of(List.of("Nome", "Città"), data), labels));
        assertEquals(ClipboardTables.FirstRow.UNSURE,
                ClipboardTables.firstRow(List.of(List.of("Nome", "Città")), labels), "senza righe sotto");
    }

    @Test
    void unCampoSenzaColonnaSiPerdeSoloSeHaUnValore() {
        assertTrue(ClipboardTables.losesValues(List.of(List.of("Ada", "Torino")), List.of(1, -1)));
        assertFalse(ClipboardTables.losesValues(List.of(List.of("Ada", " ")), List.of(1, -1)));
        assertFalse(ClipboardTables.losesValues(List.of(List.of("Ada", "Torino")), List.of(1, 2)));
    }

    @Test
    void iCampiVuotiInFondoNonSonoCampiInPiu() {
        var rows = java.util.Arrays.asList(List.of("a", "b", " ", ""), java.util.Arrays.asList("a", null), List.of(""));
        assertEquals(2, ClipboardTables.width(rows));
        assertEquals(4, ClipboardTables.width(List.of(List.of("a"), List.of("a", "", "", "d"))));
        assertEquals(0, ClipboardTables.width(List.of()));
    }

    @Test
    void unaCopiaSimulataSiRiconosceSiaComeTabellaHtmlSiaFraGriglie() {
        var rows = List.of(List.of("001", "Ada"), java.util.Arrays.asList("002", null));
        var table = ClipboardTables.forCopy(List.of("id", "nome"), rows, List.of(true, true), true, true);
        var read = CopiedTable.decode(table.encode()).orElseThrow();
        assertEquals(List.of("simulato", "id", "nome"), read.header());
        assertEquals(List.of(false, true, true), read.text());
        assertEquals(List.of(List.of("true", "001", "Ada"), java.util.Arrays.asList("true", "002", null)),
                read.rows());
        var html = HtmlTables.write(table.header(), table.rows());
        var parsed = ClipboardTables.parse(html, "testo");
        assertEquals(read.header(), parsed.getFirst());
        assertEquals(List.of("true", "001", "Ada"), parsed.get(1));
        assertEquals("true", parsed.get(2).getFirst());
    }

    @Test
    void unaCellaSingolaHaIlContrassegnoSoloSeSimulata() {
        var header = List.of("nome");
        var rows = List.of(List.of("Ada"));
        var text = List.of(true);
        var real = ClipboardTables.forCopy(header, rows, text, false, false);
        assertTrue(real.exact());
        assertEquals(rows, real.allRows());
        assertEquals(text, real.text());
        var sample = ClipboardTables.forCopy(header, rows, text, false, true);
        assertEquals(List.of(List.of("simulato", "nome"), List.of("true", "Ada")), sample.allRows());
    }

    @Test
    void gliAppuntiPreferisconoLaTabellaHtmlAlTesto() {
        assertEquals(List.of(List.of("a", "b"), List.of("1", "2")), ClipboardTables.parse(
                "<table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>", "x\ty"));
        assertEquals(List.of(List.of("x", "y")), ClipboardTables.parse("<p>niente</p>", "x\ty"));
        assertTrue(ClipboardTables.parse(null, null).isEmpty());
    }

    @Test
    void laTabellaTrascinataSiLeggeDalTestoDelNavigator() {
        var d = CopyTableDialog.decode("id-1\t\tpublic\tordini\tTABLE").orElseThrow();
        assertEquals("id-1", d.profileId());
        assertEquals("public", d.node().schema());
        assertEquals(null, d.node().catalog());
        assertEquals(MetaKind.TABLE, d.node().kind());
        assertTrue(CopyTableDialog.decode("id-1\t\tpublic\tidx\tINDEX").isEmpty(), "solo tabelle e viste");
        assertTrue(CopyTableDialog.decode("rotto").isEmpty());
    }

    @Test
    void unaCopiaAggiornataSostituisceQuellaDellaStessaTabella() {
        var f = new LocalDataStore.Federation("fed", List.of("a"), List.of());
        f = f.withCopy(new LocalDataStore.Copy("negozio", "clienti", "b", "SELECT * FROM clienti", 0,
                "2026-01-01 10:00", 3));
        f = f.withCopy(new LocalDataStore.Copy("NEGOZIO", "Clienti", "b", "SELECT * FROM clienti", 0,
                "2026-01-02 11:00", 4));
        assertEquals(1, f.copies().size());
        assertEquals("2026-01-02 11:00", f.copies().getFirst().takenAt());
        assertEquals(List.of("a", "b"), f.sources());
        var store = new LocalDataStore(null, null).with(f);
        assertTrue(store.federation("fed").isPresent());
        assertTrue(store.dataFiles("fed").isEmpty());
    }

    @Test
    void loSchemaDiUnaConnessioneEIlSuoNomeLeggibile() {
        var p = deer.client.core.ConnectionProfile.create("Negozio (SQLite)", "sqlite");
        assertEquals("negozio_sqlite", FederatedCopy.schemaFor(p));
        assertEquals("c_2024", FederatedCopy.schemaFor(p.withName("2024")));
    }
}
