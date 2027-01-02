package deer.client.app.navigator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FolderFilterTest {
    @Test
    void filtraPerNomeEPeriodo() {
        FolderFilter filter = new FolderFilter("ord*", "", "2027-01-01", "2027-01-31");
        assertTrue(filter.accepts("ORDINI", "S", "2027-01-31 23:59"));
        assertFalse(filter.accepts("ORDINI", "S", "2027-02-01 00:00"));
        assertFalse(filter.accepts("ORDINI", "S", ""));
        assertFalse(filter.accepts("righe_ordine", "S", "2027-01-02 00:00"));
        assertEquals(filter, FolderFilter.parse(filter.store()));
    }
}
