package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class RuoliNonMostratiTest {
    @Test
    void unRuoloSenzaCasellaNonSiTocca() {
        assertEquals(List.of("DBA"), RoleEditor.memberships(List.of("DBA", "mio"), List.of("mio"), List.of()));
        assertEquals(List.of("mio", "DBA"),
                RoleEditor.memberships(List.of("DBA", "mio"), List.of("mio"), List.of("mio")));
    }
}
