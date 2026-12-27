package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ColumnInfo;
import deer.client.db.IdentityInsert;
import java.io.ByteArrayOutputStream;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Gli {@code INSERT} esportati senza le colonne che calcola il database. */
class ComputedColumnsTest {
    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
            new ColumnInfo("doppio", "INTEGER", Types.INTEGER), new ColumnInfo("qta", "INTEGER", Types.INTEGER));

    private static String export(ExportOptions options, Optional<Set<Integer>> computed) throws Exception {
        return export(options, new ComputedColumns(columns -> computed, "non si sa"));
    }

    private static String export(ExportOptions options, IdentityInsert insert) throws Exception {
        return export(options, new ComputedColumns(columns -> Optional.of(Set.of(1)), "non si sa",
                columns -> Set.of(0), insert, "non la accetta"));
    }

    private static String export(ExportOptions options, ComputedColumns computed) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, bytes, options.withTableName("cifre")
                .withComputedColumns(computed))) {
            w.start(COLUMNS);
            w.row(List.of(41, 10, 5));
            w.row(List.of(42, 12, 6));
            w.end();
        }
        return Samples.utf8(bytes.toByteArray());
    }

    @Test
    void leColonneCalcolateNonSiScrivono() throws Exception {
        assertEquals("""
                INSERT INTO "cifre" ("id", "qta") VALUES
                  (41, 5),
                  (42, 6);
                """, export(ExportOptions.defaults().withBatchSize(100), Optional.of(Set.of(1))));
    }

    @Test
    void unaChiaveIdentityRestaEIlFileSiRicarica() throws Exception {
        assertEquals("""
                INSERT INTO "cifre" ("id", "qta") OVERRIDING SYSTEM VALUE VALUES
                  (41, 5),
                  (42, 6);
                """, export(ExportOptions.defaults().withBatchSize(100), IdentityInsert.OVERRIDING));
        assertEquals("""
                SET IDENTITY_INSERT "cifre" ON;
                INSERT INTO "cifre" ("id", "qta") VALUES (41, 5);
                INSERT INTO "cifre" ("id", "qta") VALUES (42, 6);
                SET IDENTITY_INSERT "cifre" OFF;
                """, export(ExportOptions.defaults().withHeader(false), IdentityInsert.SWITCHED));
        assertEquals("""
                -- non la accetta
                INSERT INTO "cifre" ("id", "qta") VALUES (41, 5);
                INSERT INTO "cifre" ("id", "qta") VALUES (42, 6);
                """, export(ExportOptions.defaults(), IdentityInsert.REFUSED));
    }

    @Test
    void senzaIntestazioneLElencoDelleColonneCiVuoleComunque() throws Exception {
        assertEquals("""
                INSERT INTO "cifre" ("id", "qta") VALUES (41, 5);
                INSERT INTO "cifre" ("id", "qta") VALUES (42, 6);
                """, export(ExportOptions.defaults().withHeader(false), Optional.of(Set.of(1))));
        assertEquals("""
                INSERT INTO "cifre" VALUES (41, 10, 5);
                INSERT INTO "cifre" VALUES (42, 12, 6);
                """, export(ExportOptions.defaults().withHeader(false), Optional.of(Set.of())));
    }

    @Test
    void seNonSiSaQualiSonoUnCommentoLoDice() throws Exception {
        String all = """
                -- non si sa
                INSERT INTO "cifre" ("id", "doppio", "qta") VALUES (41, 10, 5);
                INSERT INTO "cifre" ("id", "doppio", "qta") VALUES (42, 12, 6);
                """;
        assertEquals(all, export(ExportOptions.defaults(), Optional.empty()));
        assertEquals(all, export(ExportOptions.defaults(), Optional.of(Set.of(0, 1, 2))));
    }
}
