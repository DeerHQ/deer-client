package deer.client.app.repo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ObjectState;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ObjectFilesTest {
    private static final MetaNode VIEW =
            new MetaNode(MetaKind.VIEW, "a/b %", null, "s", null, null, "", true);

    @Test
    void iQuattroStati() {
        assertEquals(ObjectState.SAME, ObjectState.of("x", "x", "y\r\n", "y\n"));
        assertEquals(ObjectState.DB_CHANGED, ObjectState.of("x", "x", "y", "x"));
        assertEquals(ObjectState.FILE_CHANGED, ObjectState.of("x", "x", "x", "y"));
        assertEquals(ObjectState.BOTH_CHANGED, ObjectState.of("x", "x", "y", "z"));
    }

    @Test
    void ilNomeDelFileTornaNelNomeDellOggetto(@TempDir Path dir) throws Exception {
        ObjectFiles.write(dir.resolve(ObjectFiles.relativePath(VIEW)), "x\n");
        assertEquals(List.of("a/b %"), ObjectFiles.inFolder(dir, null, "s").stream().map(MetaNode::name).toList());
    }

    @Test
    void unaSegnalazioneScadutaNonSiVede(@TempDir Path dir) throws Exception {
        Instant now = Instant.parse("2027-01-01T10:00:00Z");
        WorkingMarks.set(dir, VIEW, new WorkingMarks.Mark("Ada", now.plusSeconds(60)));
        assertEquals("Ada", WorkingMarks.read(dir, VIEW, now).orElseThrow().who());
        assertTrue(WorkingMarks.read(dir, VIEW, now.plusSeconds(61)).isEmpty());
    }
}
