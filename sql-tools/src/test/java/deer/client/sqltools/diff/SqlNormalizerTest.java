package deer.client.sqltools.diff;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class SqlNormalizerTest {
    private static final SqlNormalizer.Ignore ALL = new SqlNormalizer.Ignore(true, true, true);

    @Test
    void siIgnoranoSpaziMaiuscoleECommentiMaNonLeStringhe() {
        assertTrue(SqlNormalizer.compare("SELECT a=1 -- x\nFROM t", "select  a = 1\nfrom t /* y */", SqlFlavor.STANDARD,
                ALL).same());
        assertFalse(SqlNormalizer.compare("select 'A  -- b'", "select 'a -- b'", SqlFlavor.STANDARD, ALL).same());
    }
}
