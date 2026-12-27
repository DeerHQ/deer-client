package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ColoriERiferimentiTest {

    @Test
    void laPrimaRegolaCheValeDaIlColore() {
        List<ColorRule> rules = List.of(
                new ColorRule("importo", CellFilter.Operator.GREATER, "100", ColorRule.Color.GREEN),
                new ColorRule("importo", CellFilter.Operator.IS_NULL, "", ColorRule.Color.GRAY),
                new ColorRule("stato", CellFilter.Operator.CONTAINS, "err", ColorRule.Color.RED),
                new ColorRule("importo", CellFilter.Operator.GREATER, "10", ColorRule.Color.YELLOW));
        assertEquals(ColorRule.Color.GREEN, ColorRule.colorFor(rules, "importo", 150));
        assertEquals(ColorRule.Color.YELLOW, ColorRule.colorFor(rules, "importo", 50));
        assertEquals(ColorRule.Color.GRAY, ColorRule.colorFor(rules, "importo", null));
        assertEquals(ColorRule.Color.RED, ColorRule.colorFor(rules, "stato", "ERRORE"));
        assertNull(ColorRule.colorFor(rules, "importo", 5));
        assertNull(ColorRule.colorFor(rules, "altro", 500));
        assertThrows(IllegalArgumentException.class,
                () -> new ColorRule("x", CellFilter.Operator.IN, "1", ColorRule.Color.RED));
    }

    private static ColumnDef col(String name, int type) {
        return new ColumnDef(name, "t", type, 0, 0, true, null, false, "", 1);
    }

    private static TableInfo table(String name, List<ColumnDef> cols, List<ForeignKeyDef> fks) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "s", null, null, "", false), cols,
                List.of("id"), fks, List.of(), "");
    }

    @Test
    void riferimentiInUscitaEInEntrataConLaWhere() {
        TableInfo clienti = table("clienti", List.of(col("id", Types.INTEGER), col("nome", Types.VARCHAR)),
                List.of());
        TableInfo ordini = table("ordini", List.of(col("id", Types.INTEGER), col("cliente_id", Types.INTEGER)),
                List.of(new ForeignKeyDef("fk_cliente", List.of("cliente_id"), "s", "clienti", List.of("id"),
                        null, null)));
        List<String> opened = new ArrayList<>();
        TableInfoReferenceNavigator nav = new TableInfoReferenceNavigator(ordini, List.of(clienti, ordini),
                SqlLiterals.STANDARD_QUOTER, (ref, where) -> opened.add(ref.targetTable() + ": " + where));
        assertEquals(1, nav.outgoing().size());
        Reference out = nav.outgoing().getFirst();
        assertEquals(List.of("cliente_id"), out.columns());
        assertEquals("s.clienti", out.targetQualifiedName());
        assertEquals("\"id\" = 7", nav.where(out, List.of(7)));
        assertEquals(List.of(), nav.incoming());

        TableInfoReferenceNavigator fromClienti = new TableInfoReferenceNavigator(clienti, List.of(clienti, ordini),
                SqlLiterals.STANDARD_QUOTER, (ref, where) -> opened.add(ref.targetTable() + ": " + where));
        assertEquals(1, fromClienti.incoming().size());
        Reference in = fromClienti.incoming().getFirst();
        assertEquals(Reference.Direction.INCOMING, in.direction());
        assertEquals(List.of("id"), in.columns());
        assertEquals(List.of("cliente_id"), in.targetColumns());
        fromClienti.open(in, List.of(3));
        nav.open(out, Arrays.asList((Object) null));
        assertEquals(List.of("ordini: \"cliente_id\" = 3", "clienti: \"id\" IS NULL"), opened);
        assertThrows(IllegalArgumentException.class, () -> nav.where(out, List.of(1, 2)));
    }

    @Test
    void unaChiaveCompostaUsaTutteLeColonne() {
        TableInfo righe = table("righe", List.of(col("anno", Types.INTEGER), col("num", Types.VARCHAR)),
                List.of(new ForeignKeyDef("", List.of("anno", "num"), null, "fatture", List.of("anno", "numero"),
                        null, null)));
        TableInfo fatture = table("fatture", List.of(col("anno", Types.INTEGER), col("numero", Types.VARCHAR)),
                List.of());
        TableInfoReferenceNavigator nav = new TableInfoReferenceNavigator(righe, List.of(fatture),
                SqlLiterals.STANDARD_QUOTER, (r, w) -> {});
        assertEquals("\"anno\" = 2024 AND \"numero\" = 'A''1'",
                nav.where(nav.outgoing().getFirst(), List.of("2024", "A'1")));
    }
}
