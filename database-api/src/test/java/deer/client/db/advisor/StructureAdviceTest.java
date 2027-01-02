package deer.client.db.advisor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StructureAdviceTest {
    @Test
    void siProponeSoloSulCaricoCheLaGiustifica() {
        assertTrue(StructureAdvice.suits(StructureAdvice.Kind.COLUMNSTORE, 2_000_000, true, false, 10));
        assertFalse(StructureAdvice.suits(StructureAdvice.Kind.COLUMNSTORE, 2_000_000, false, false, 10));
        assertTrue(StructureAdvice.suits(StructureAdvice.Kind.SUMMARY_VIEW, 500_000, true, false, 100));
        assertFalse(StructureAdvice.suits(StructureAdvice.Kind.SUMMARY_VIEW, 500_000, true, false, 400_000));
        assertTrue(StructureAdvice.suits(StructureAdvice.Kind.PARTITION, 20_000_000, false, true, 10));
        assertFalse(StructureAdvice.suits(StructureAdvice.Kind.PARTITION, 20_000_000, false, false, 10));
    }
}
