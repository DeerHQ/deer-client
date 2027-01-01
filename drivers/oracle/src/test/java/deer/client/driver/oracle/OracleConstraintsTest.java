package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport.Constraint;
import deer.client.db.admin.ConstraintSupport.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

class OracleConstraintsTest {
    private final OracleConstraints support = new OracleConstraints(new OraclePlugin());
    private final MetaNode table = new MetaNode(MetaKind.TABLE, "T", null, "S", null, null, "", false);

    @Test
    void laRicercaDelleViolazioniEIlComandoSeguonoIlTipoDiVincolo() {
        Constraint unique = Constraint.added("U1", Kind.UNIQUE, List.of("A", "B"), "");
        assertEquals("ALTER TABLE \"S\".\"T\" ADD CONSTRAINT \"U1\" UNIQUE (\"A\", \"B\")",
                support.addSql(table, unique));
        assertEquals(List.of("SELECT \"A\", \"B\", COUNT(*) AS occurrences FROM \"S\".\"T\" "
                + "WHERE (\"A\" IS NOT NULL OR \"B\" IS NOT NULL) GROUP BY \"A\", \"B\" HAVING COUNT(*) > 1"),
                support.violationQueries(table, unique));
        assertEquals("ALTER TABLE \"S\".\"T\" ENABLE NOVALIDATE CONSTRAINT \"U1\"",
                support.enableSql(table, unique, false).orElseThrow());
    }
}
