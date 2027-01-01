package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.features.ObjectComparison.Options;
import deer.client.app.features.ObjectComparison.Side;
import deer.client.app.features.ObjectComparison.Source;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class ObjectComparisonTest {
    private static final Options ALL = new Options(true, true, true, true);

    private static Side side(String schema, String... nameAndText) {
        List<Source> out = new java.util.ArrayList<>();
        for (int i = 0; i < nameAndText.length; i += 2) {
            out.add(new Source(new MetaNode(MetaKind.VIEW, nameAndText[i], null, schema, null, null, "", true),
                    nameAndText[i + 1]));
        }
        return new Side(schema, SqlFlavor.STANDARD, out, List.of());
    }

    @Test
    void spaziCommentiESchemaNonContanoMaITestiFraApiciSi() {
        var equal = ObjectComparison.compare(side("a", "v", "create view a.v as select  'x y' -- nota\n"),
                side("b", "v", "create view b.v as\nselect 'x y'"), ALL, () -> false);
        assertEquals(Change.SAME, equal.objects().getFirst().change());
        var different = ObjectComparison.compare(side("a", "v", "select 'x y'"), side("b", "v", "select 'x  y'"),
                ALL, () -> false);
        assertEquals(Change.CHANGED, different.objects().getFirst().change());
    }

    @Test
    void chiEUsatoVienePrima() {
        var r = ObjectComparison.compare(side("a", "alta", "select * from base", "base", "select 1"), side("b"), ALL,
                () -> false);
        var order = ObjectComparison.order(r.differences(), SqlFlavor.STANDARD);
        assertEquals(List.of("base", "alta"), order.objects().stream().map(d -> d.name()).toList());
    }
}
