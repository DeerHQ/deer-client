package deer.client.analysis.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Chiavi virtuali e dizionari dopo una rinomina nel database. */
class ObjectRenameTest {
    private static final VirtualKeyStore.Dictionary NAME = new VirtualKeyStore.Dictionary(true, "nome", false);

    @TempDir
    private Path dir;

    @Test
    void laTabellaRinominataTieneLeSueChiaviEQuellaCheNePrendeIlNomeNonLeEredita() throws Exception {
        VirtualKeyStore store = store();
        store.add("prova", key("lab", "note", "cliente", "lab", "clienti", "id"));
        store.add("prova", key("lab", "righe", "nota", "lab", "note", "id"));
        store.add("prova", key("public", "note", "cliente", "public", "clienti", "id"));
        store.setDictionary("prova", VirtualKeyStore.dictionaryKey("lab", "note", List.of("cliente")), NAME);

        assertTrue(store.renameInMemory("prova", ObjectRename.table("lab", "note", "note_lab", Map.of())));

        assertEquals(List.of(key("lab", "note_lab", "cliente", "lab", "clienti", "id"),
                key("lab", "righe", "nota", "lab", "note_lab", "id"),
                key("public", "note", "cliente", "public", "clienti", "id")), store.keys("prova"));
        assertTrue(store.dictionary("prova", "lab.note_lab(cliente)").isPresent());
        assertTrue(store.dictionary("prova", "lab.note(cliente)").isEmpty());
        assertFalse(store.renameInMemory("prova", ObjectRename.table("lab", "note", "altra", Map.of())));
    }

    @Test
    void leColonneRinominateSeguonoAncheScambiate() throws Exception {
        VirtualKeyStore store = store();
        store.add("prova", key(null, "note", "a", null, "note", "b"));
        store.setDictionary("prova", VirtualKeyStore.dictionaryKey(null, "note", List.of("a", "c")), NAME);
        ObjectRename rename = ObjectRename.table(null, "note", "appunti", Map.of("a", "b", "b", "a"));

        store.renameInMemory("prova", rename);
        assertEquals(List.of(key(null, "appunti", "b", null, "appunti", "a")), store.keys("prova"));
        assertTrue(store.dictionary("prova", ".appunti(b,c)").isPresent());

        store.renameInMemory("prova", rename.undone());
        assertEquals(List.of(key(null, "note", "a", null, "note", "b")), store.keys("prova"));
        assertTrue(store.dictionary("prova", ".note(a,c)").isPresent());
    }

    @Test
    void loSchemaRinominatoPortaTutteLeSueTabelle() throws Exception {
        VirtualKeyStore store = store();
        store.add("prova", key("lab", "note", "cliente", "public", "clienti", "id"));
        store.setDictionary("prova", "lab.note(cliente)", NAME);

        store.renameInMemory("prova", ObjectRename.schema("lab", "prove"));

        assertEquals(List.of(key("prove", "note", "cliente", "public", "clienti", "id")), store.keys("prova"));
        assertTrue(store.dictionary("prova", "prove.note(cliente)").isPresent());
    }

    private VirtualKeyStore store() {
        return new VirtualKeyStore(dir.resolve("virtual-keys.json"));
    }

    private static VirtualKey key(String schema, String table, String column, String refSchema, String refTable,
            String refColumn) {
        return new VirtualKey(schema, table, List.of(column), refSchema, refTable, List.of(refColumn));
    }
}
