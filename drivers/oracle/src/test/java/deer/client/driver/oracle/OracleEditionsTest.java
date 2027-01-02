package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleEditionsTest {
    @Test
    void laFigliaNasceSottoLaSceltaConINomiTraVirgolette() {
        var create = OracleEditions.actions("ora.edition.tree", new OraclePlugin()).getFirst();
        assertEquals("CREATE EDITION \"V2\" AS CHILD OF \"ORA$BASE\";",
                create.statements().apply(Map.of("NAME", "ORA$BASE"), List.of("V2")).getFirst().sql());
    }
}
