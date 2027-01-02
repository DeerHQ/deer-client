package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaSnapshotTest {
    @Test
    void siRileggeESiConfronta(@TempDir Path dir) throws Exception {
        var old = new SchemaSnapshot("2027-01-01", Map.of("TABLE s.a", "CREATE TABLE a (\n 1 x\n)", "VIEW s.v", "v"));
        old.write(dir.resolve("f"));
        var read = SchemaSnapshot.read(dir.resolve("f"));
        assertEquals(old, read);
        var diff = read.compare(new SchemaSnapshot("", Map.of("TABLE s.a", "altro", "TABLE s.b", "b")));
        assertEquals(List.of("TABLE s.b"), diff.added());
        assertEquals(List.of("VIEW s.v"), diff.removed());
        assertEquals(List.of("TABLE s.a"), diff.changed());
    }

    @Test
    void creaComeRinominaSoloIlNomeDellOggetto() {
        assertEquals("CREATE TABLE s.nuova (nome int, CONSTRAINT pk_nuova PRIMARY KEY (nome))",
                SchemaScript.copyAs("CREATE TABLE s.nome (nome int, CONSTRAINT pk_nome PRIMARY KEY (nome))", "nome",
                        "nuova"));
    }
}
