package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DatabaseException;
import java.util.ArrayDeque;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChangedValuesTest {
    @Test
    void dopoUnSiLaDomandaNonSiRipeteDopoUnNoSi() {
        var answers = new ArrayDeque<>(List.of(false, true));
        var ask = ChangedValues.once(problem -> answers.remove());
        DatabaseException problem = new DatabaseException("cambierebbe");
        assertFalse(ask.test(problem));
        assertTrue(ask.test(problem));
        assertTrue(ask.test(problem), "la terza volta non c'è più una risposta da leggere");
        assertEquals(0, answers.size());
    }
}
