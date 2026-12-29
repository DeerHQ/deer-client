package deer.client.app.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.SchemaContext;
import deer.client.analysis.keys.ObjectRename;
import deer.client.app.ai.SchemaContexts;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ObjectNotesTest {
    private static final ConnectionProfile NEGOZIO = new ConnectionProfile("negozio-dev", "Negozio", "sqlite", "", 0,
            "negozio.db", "", "", Map.of(), Environment.DEV, "", false, true, false);

    @AfterEach
    void pulisci() throws IOException {
        Masking.setPatterns(NEGOZIO.id(), List.of());
    }

    /** Due finestre sulla stessa nota: chi salva dopo non copre ciò che non ha visto. */
    @Test
    void salvareNonCopreUnaNotaArrivataIntanto(@TempDir Path dir) throws IOException {
        ObjectNotes.init(dir);
        Path file = dir.resolve(ObjectNotes.LOCAL_FILE);
        NoteKey ordini = NoteKey.table("vendite", "ordini");
        NoteBook other = new NoteBook();
        other.put(NEGOZIO.id(), ordini, "303 ordini da verificare");
        other.write(file);
        String before = Files.readString(file);

        for (String mine : List.of("", "La mia versione")) {
            var changed = assertThrows(ObjectNotes.Changed.class,
                    () -> ObjectNotes.put(NEGOZIO.id(), ordini, mine, ""));
            assertEquals("303 ordini da verificare", changed.current());
            assertEquals(before, Files.readString(file));
        }

        ObjectNotes.put(NEGOZIO.id(), ordini, "La mia versione", "303 ordini da verificare");
        assertEquals("La mia versione", ObjectNotes.text(NEGOZIO.id(), ordini));
        // Tolta da un altro: anche questo si dice.
        new NoteBook().write(file);
        assertEquals("", assertThrows(ObjectNotes.Changed.class,
                () -> ObjectNotes.put(NEGOZIO.id(), ordini, "Terza", "La mia versione")).current());
        // Lo stesso testo scritto da tutti e due non è un conflitto.
        ObjectNotes.put(NEGOZIO.id(), ordini, "", "La mia versione");
    }

    /** Dopo «Rinomina…» la nota resta all'oggetto, non a chi ne prende il nome. */
    @Test
    void leNoteSeguonoLaTabellaRinominata(@TempDir Path dir) throws IOException {
        ObjectNotes.init(dir);
        String id = NEGOZIO.id();
        ObjectNotes.put(id, NoteKey.database(), "database");
        ObjectNotes.put(id, NoteKey.schema("lab"), "schema");
        ObjectNotes.put(id, NoteKey.table("lab", "note"), "tabella");
        ObjectNotes.put(id, NoteKey.column("lab", "note", "cliente"), "colonna");
        ObjectNotes.put(id, NoteKey.table("public", "note"), "omonima");
        ObjectNotes.put(id, NoteKey.table("lab", "note_lab"), "di una tabella che non c'è più");

        ObjectNotes.rename(id, ObjectRename.table("lab", "note", "note_lab", Map.of("cliente", "cliente_id")));

        ObjectNotes.forgetCache();
        assertEquals(Map.of(NoteKey.database(), "database", NoteKey.schema("lab"), "schema",
                NoteKey.table("lab", "note_lab"), "tabella", NoteKey.column("lab", "note_lab", "cliente_id"), "colonna",
                NoteKey.table("public", "note"), "omonima"), ObjectNotes.all(id));

        ObjectNotes.rename(id, ObjectRename.schema("lab", "prove"));
        assertEquals("schema", ObjectNotes.text(id, NoteKey.schema("prove")));
        assertEquals("colonna", ObjectNotes.text(id, NoteKey.column("prove", "note_lab", "cliente_id")));
        assertEquals("database", ObjectNotes.text(id, NoteKey.database()));
    }

    @Test
    void senzaProgettoLaNotaRestaLocaleConIlProgettoVaNelSuoFile(@TempDir Path dir) throws IOException {
        Path config = Files.createDirectories(dir.resolve("config"));
        Path project = Files.createDirectories(dir.resolve("repo"));
        ObjectNotes.init(config);
        NoteKey importo = NoteKey.column("", "ordini", "importo");
        assertEquals(Optional.of(config.resolve(ObjectNotes.LOCAL_FILE)), ObjectNotes.file(NEGOZIO.id()));
        ObjectNotes.put(NEGOZIO.id(), importo, "locale");
        assertEquals("locale", ObjectNotes.text(NEGOZIO.id(), importo));

        ObjectNotes.linkProject(project, List.of(NEGOZIO.id()));
        Path shared = project.resolve(NoteBook.PROJECT_FILE);
        assertEquals(Optional.of(shared), ObjectNotes.file(NEGOZIO.id()));
        // Il progetto ha le sue note: quella locale non ci finisce da sola.
        assertEquals("", ObjectNotes.text(NEGOZIO.id(), importo));
        ObjectNotes.put(NEGOZIO.id(), importo, "In euro, IVA inclusa.");
        assertTrue(Files.readString(shared).contains("\"note\" : \"In euro, IVA inclusa.\""));

        // Il legame resta dopo il riavvio.
        ObjectNotes.init(config);
        assertEquals("In euro, IVA inclusa.", ObjectNotes.text(NEGOZIO.id(), importo));
    }

    @Test
    void unaNotaArrivataConGitSiLegge(@TempDir Path dir) throws IOException {
        Path config = Files.createDirectories(dir.resolve("config"));
        Path project = Files.createDirectories(dir.resolve("repo"));
        ObjectNotes.init(config);
        ObjectNotes.linkProject(project, List.of(NEGOZIO.id()));
        assertEquals("", ObjectNotes.text(NEGOZIO.id(), NoteKey.table("", "clienti")));
        // Un collega ha scritto la nota e l'ha spinta; qui arriva con un pull.
        NoteBook other = new NoteBook();
        other.put(NEGOZIO.id(), NoteKey.table("", "clienti"), "Anagrafica dei clienti.");
        other.write(project.resolve(NoteBook.PROJECT_FILE));
        ObjectNotes.forgetCache();
        assertEquals("Anagrafica dei clienti.", ObjectNotes.text(NEGOZIO.id(), NoteKey.table("", "clienti")));
        // Scrivere un'altra nota non perde quella arrivata.
        ObjectNotes.put(NEGOZIO.id(), NoteKey.table("", "ordini"), "Gli ordini.");
        NoteBook back = NoteBook.read(project.resolve(NoteBook.PROJECT_FILE));
        assertEquals(2, back.all(NEGOZIO.id()).size());
    }

    @Test
    void ilContestoDellAiHaLeNoteMaNonQuelleDelleColonneMascherate(@TempDir Path dir) throws IOException {
        ObjectNotes.init(Files.createDirectories(dir.resolve("config")));
        ObjectNotes.put(NEGOZIO.id(), NoteKey.table("", "clienti"), "Anagrafica.");
        ObjectNotes.put(NEGOZIO.id(), NoteKey.column("", "clienti", "nome"), "Nome e cognome.");
        ObjectNotes.put(NEGOZIO.id(), NoteKey.column("", "clienti", "email"), "Quella di lavoro, mai la personale.");
        Masking.setPatterns(NEGOZIO.id(), List.of("*email*"));
        TableInfo clienti = new TableInfo(new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false),
                List.of(column("nome", 1), column("email", 2)), List.of(), List.of(), List.of(), "");
        SchemaContext.Table t = SchemaContexts.table(NEGOZIO, clienti, ObjectNotes.snapshot(NEGOZIO.id()));
        assertEquals("Anagrafica.", t.note());
        assertEquals("Nome e cognome.", t.columns().get(0).note());
        assertEquals("", t.columns().get(1).note());
        String text = deer.client.ai.PromptBuilder.schema(new SchemaContext("SQLite", List.of(t), Map.of(), false));
        assertTrue(text.contains("-- note: Nome e cognome."), text);
        assertFalse(text.contains("personale"), text);
        // Senza connessione, nessuna nota.
        assertEquals("", SchemaContexts.table(null, clienti, ObjectNotes.Snapshot.NONE).note());
    }

    @Test
    void laNotaDiventaUnCommentoNelDialettoDelDatabase() {
        MetaNode importo = new MetaNode(MetaKind.COLUMN, "importo", null, "public", "ordini", null, "numeric", true);
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "public", null, null, "", false);
        String note = "In euro, **IVA inclusa**.";
        assertEquals(Optional.of("COMMENT ON COLUMN \"public\".\"ordini\".\"importo\" IS 'In euro, IVA inclusa.'"),
                NoteDialog.commentSql(plugin("postgresql"), importo, note));
        assertEquals(Optional.of("COMMENT ON TABLE \"public\".\"ordini\" IS 'In euro, IVA inclusa.'"),
                NoteDialog.commentSql(plugin("postgresql"), ordini, note));
        assertEquals(Optional.empty(), NoteDialog.commentSql(plugin("sqlite"), importo, note));
        assertEquals(Optional.empty(), NoteDialog.commentSql(plugin("mysql"), importo, note));
        assertTrue(NoteDialog.commentSql(plugin("mysql"), new MetaNode(MetaKind.TABLE, "ordini", "negozio", null,
                null, null, "", false), note).orElseThrow().startsWith("ALTER TABLE"));
        assertEquals(Optional.empty(), NoteDialog.commentSql(plugin("postgresql"), null, note));
    }

    private static DatabasePlugin plugin(String id) {
        for (DatabasePlugin p : ServiceLoader.load(DatabasePlugin.class)) {
            if (p.id().equals(id)) {
                return p;
            }
        }
        throw new IllegalStateException("plugin " + id);
    }

    private static ColumnDef column(String name, int ordinal) {
        return new ColumnDef(name, "TEXT", Types.VARCHAR, 0, 0, true, null, false, "", ordinal);
    }
}
