package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.IdentifierCase;
import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il registro della transazione oltre il suo limite. */
class TransactionLogTest {
    @Test
    void oltreIlLimiteContaAncheCioCheNonTiene() {
        TransactionLog log = new TransactionLog(2);
        for (String sql : List.of("a", "b", "c", "d")) {
            log.add(sql);
        }
        assertEquals(List.of("a", "b"), log.statements());
        assertEquals(4, log.total());
        assertEquals(2, log.omitted());
    }

    @Test
    void leModificheAnnullateEsconoDalConteggioAncheOltreIlLimite() {
        TransactionLog log = new TransactionLog(2);
        for (String sql : List.of("a", "b", "c", "d")) {
            log.add(sql);
        }
        log.keepFirst(3);
        assertEquals(List.of("a", "b"), log.statements());
        assertEquals(1, log.omitted());
        log.keepFirst(1);
        assertEquals(List.of("a"), log.statements());
        assertEquals(0, log.omitted());
        log.add("e");
        assertEquals(List.of("a", "e"), log.statements());
        log.clear();
        assertEquals(0, log.total());
        assertEquals(List.of(), log.statements());
    }

    @Test
    void ilSavepointOltreIlLimiteRicordaLeModificheOmesseEFinisceConLaTransazione() {
        TransactionLog log = new TransactionLog(2);
        log.add("a");
        log.afterControl("SAVEPOINT inizio", SqlFlavor.STANDARD, IdentifierCase.UPPER, true);
        log.add("b");
        log.add("c");
        log.afterControl("SAVEPOINT fine", SqlFlavor.STANDARD, IdentifierCase.UPPER, true);
        log.add("d");
        assertTrue(log.afterControl("ROLLBACK TO fine", SqlFlavor.STANDARD, IdentifierCase.UPPER, true));
        assertEquals(1, log.omitted());
        assertEquals(List.of("a", "b"), log.statements());
        assertTrue(log.afterControl("ROLLBACK TO inizio", SqlFlavor.STANDARD, IdentifierCase.UPPER, true));
        assertEquals(0, log.omitted());
        log.add("e");
        assertEquals(List.of("a", "e"), log.statements());
        log.clear();
        assertFalse(log.afterControl("ROLLBACK TO inizio", SqlFlavor.STANDARD, IdentifierCase.UPPER, false));
    }
}
