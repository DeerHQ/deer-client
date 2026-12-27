package deer.client.app.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NoteBookTest {

    @Test
    void leNoteSiScrivonoInOrdineESiRileggonoUguali(@TempDir Path dir) throws IOException {
        NoteBook book = new NoteBook();
        book.put("negozio", NoteKey.column("public", "ordini", "importo"), "In euro, **IVA inclusa**.\r\n");
        book.put("negozio", NoteKey.table("public", "clienti"), "Anagrafica.");
        book.put("negozio", NoteKey.database(), "Il negozio online.");
        book.put("altro", NoteKey.schema("vendite"), "Vendite.");
        Path file = dir.resolve(NoteBook.PROJECT_FILE);
        book.write(file);
        String json = Files.readString(file);
        // In ordine: connessioni per id, oggetti per schema, tabella e colonna; i campi vuoti non si scrivono.
        assertTrue(json.indexOf("\"altro\"") < json.indexOf("\"negozio\""), json);
        assertTrue(json.indexOf("Il negozio online.") < json.indexOf("Anagrafica.")
                && json.indexOf("Anagrafica.") < json.indexOf("IVA inclusa"), json);
        assertTrue(json.contains("{\n      \"note\" : \"Il negozio online.\"\n    }"), json);
        assertTrue(json.endsWith("}\n"));
        NoteBook back = NoteBook.read(file);
        assertEquals(Optional.of("In euro, **IVA inclusa**."), back.get("negozio",
                NoteKey.column("public", "ordini", "importo")));
        assertEquals(3, back.all("negozio").size());
        assertEquals(List.of("altro", "negozio"), back.connections());
        // Riscritto senza cambiamenti, il file resta identico: niente rumore nei diff di Git.
        back.write(file);
        assertEquals(json, Files.readString(file));
    }

    @Test
    void unaNotaVuotaToglieLaNota() {
        NoteBook book = new NoteBook();
        book.put("c", NoteKey.table("", "ordini"), "x");
        book.put("c", NoteKey.table("", "ordini"), "   ");
        assertTrue(book.isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> book.put("c", NoteKey.database(), "x".repeat(NoteBook.MAX_NOTE_CHARS + 1)));
    }

    @Test
    void laRicercaPerdonaMaiuscoleESchemiMancantiMaNonConfondeDueSchemi() {
        NoteBook book = new NoteBook();
        book.put("c", NoteKey.column("", "Ordini", "Importo"), "senza schema");
        book.put("c", NoteKey.table("public", "clienti"), "di public");
        book.put("c", NoteKey.table("vendite", "fatture"), "di vendite");
        assertEquals(Optional.of("senza schema"), book.get("c", NoteKey.column("main", "ordini", "importo")));
        assertEquals(Optional.of("di public"), book.get("c", NoteKey.table(null, "CLIENTI")));
        assertEquals(Optional.empty(), book.get("c", NoteKey.table("archivio", "clienti")));
        assertEquals(Optional.empty(), book.get("c", NoteKey.table("public", "fatture")));
        assertEquals(Optional.empty(), book.get("altra", NoteKey.table("public", "clienti")));
    }

    @Test
    void unFileDiUnaVersionePiuNuovaNonSiLegge(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("n.json");
        Files.writeString(file, "{\"format\": 99, \"connections\": {}}");
        assertThrows(IOException.class, () -> NoteBook.read(file));
        assertTrue(NoteBook.read(dir.resolve("manca.json")).isEmpty());
    }

    @Test
    void laChiaveVieneDalNodoDelNavigator() {
        assertEquals(Optional.of(NoteKey.column("public", "ordini", "importo")), NoteKey.of(new MetaNode(
                MetaKind.COLUMN, "importo", "negozio", "public", "ordini", null, "real", true)));
        // Senza schema vale il catalogo, come in MySQL.
        assertEquals(Optional.of(NoteKey.table("negozio", "ordini")), NoteKey.of(new MetaNode(MetaKind.TABLE,
                "ordini", "negozio", null, null, null, "", false)));
        assertEquals(Optional.of(NoteKey.schema("negozio")), NoteKey.of(new MetaNode(MetaKind.CATALOG, "negozio",
                "negozio", null, null, null, "", false)));
        assertEquals(Optional.empty(), NoteKey.of(new MetaNode(MetaKind.INDEX, "i", null, "s", "t", null, "", true)));
        assertEquals(NoteKey.Level.DATABASE, NoteKey.database().level());
        assertEquals("public.ordini.importo", NoteKey.column("public", "ordini", "importo").label());
        assertEquals("ordini", NoteKey.table("", "ordini").label());
    }
}
