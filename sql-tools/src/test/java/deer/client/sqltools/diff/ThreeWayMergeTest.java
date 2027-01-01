package deer.client.sqltools.diff;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ThreeWayMergeTest {
    private static final String BASE = "a\nb\nc\nd\ne\n";

    @Test
    void modificheInPuntiDiversiSiUnisconoDaSole() {
        var chunks = ThreeWayMerge.merge(BASE, "A\nb\nc\nd\ne\n", "a\nb\nc\nd\nE\n");
        assertEquals(0, chunks.stream().filter(ThreeWayMerge.Chunk::conflict).count());
        assertEquals("A\nb\nc\nd\nE\n", ThreeWayMerge.text(chunks, List.of()));
    }

    @Test
    void nelloStessoPuntoChiedeUnaScelta() {
        var chunks = ThreeWayMerge.merge(BASE, "a\nb\nmio\nd\ne\n", "a\nb\nsuo\nd\ne\n");
        assertEquals(1, chunks.stream().filter(ThreeWayMerge.Chunk::conflict).count());
        assertEquals("a\nb\nsuo\nd\ne\n", ThreeWayMerge.text(chunks, List.of(ThreeWayMerge.Choice.THEIRS)));
        assertEquals("a\nb\nmio\nsuo\nd\ne\n", ThreeWayMerge.text(chunks, List.of(ThreeWayMerge.Choice.BOTH)));
    }

    @Test
    void senzaBaseOgniDifferenzaEUnConflitto() {
        var chunks = ThreeWayMerge.merge(null, "a\nx\n", "a\ny\n");
        assertEquals("a\ny\n", ThreeWayMerge.text(chunks, List.of(ThreeWayMerge.Choice.THEIRS)));
    }
}
