package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.DatabaseException;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.driver.h2.H2Plugin;
import deer.client.driver.sqlite.SqlitePlugin;
import deer.client.sql.SqlFlavor;
import java.math.BigDecimal;
import java.sql.JDBCType;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DataEditorTest {
    private static final MetaNode TABLE = new MetaNode(MetaKind.TABLE, "t", null, "s", null, null, "", false);

    private static ColumnDef col(String name, int type, boolean nullable, int ordinal) {
        return new ColumnDef(name, JDBCType.valueOf(type).getName(), type, 0, 0, nullable, null, false, "", ordinal);
    }

    private static TableInfo info(List<String> pk, List<IndexDef> indexes) {
        return new TableInfo(TABLE, List.of(col("id", Types.INTEGER, false, 1), col("nome", Types.VARCHAR, true, 2),
                col("nato", Types.DATE, true, 3), col("codice", Types.VARCHAR, false, 4)), pk, List.of(), indexes, "");
    }

    /** Un plugin generico, con date vere e i comportamenti predefiniti di {@link DatabasePlugin}. */
    private static final DatabasePlugin GENERIC = new Generic();

    private static class Generic implements DatabasePlugin {
        @Override
        public String id() {
            return "generico";
        }

        @Override
        public String displayName() {
            return "Generico";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return false;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.POSTGRESQL;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("x");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:x:";
        }
    }

    private static DataEditor editor(TableInfo info) {
        return new DataEditor(GENERIC, info);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void lAggiornamentoUsaLaChiavePrimariaEParametri() throws Exception {
        DataEditor e = editor(info(List.of("id"), List.of()));
        BoundStatement st = e.statement(new RowChange.Update(map("id", 7, "nome", "vecchio"),
                map("nato", "2001-02-03", "nome", "O'Hara")));
        assertEquals("UPDATE \"s\".\"t\" SET \"nome\" = ?, \"nato\" = ? WHERE \"id\" = ?", st.sql());
        assertEquals(List.of("O'Hara", LocalDate.of(2001, 2, 3), 7), st.params());
        assertEquals("UPDATE \"s\".\"t\" SET \"nome\" = 'O''Hara', \"nato\" = DATE '2001-02-03' WHERE \"id\" = 7;\n",
                DataEditor.preview(List.of(st)));
    }

    @Test
    void inserimentoECancellazioneSonoParametrizzati() throws Exception {
        DataEditor e = editor(info(List.of("id"), List.of()));
        BoundStatement ins = e.statement(new RowChange.Insert(map("nome", "x", "id", "5", "nato", null)));
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"nome\", \"nato\") VALUES (?, ?, ?)", ins.sql());
        assertEquals(5, ins.params().get(0), "la stringa per una colonna intera diventa un intero");
        assertInstanceOf(BoundStatement.Typed.class, ins.params().get(2), "un NULL porta con sé il tipo");
        BoundStatement del = e.statement(new RowChange.Delete(map("id", 5, "nome", "ignorato")));
        assertEquals("DELETE FROM \"s\".\"t\" WHERE \"id\" = ?", del.sql());
        assertEquals(List.of(5), del.params());
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"nome\", \"nato\") VALUES (5, 'x', NULL);\n"
                + "DELETE FROM \"s\".\"t\" WHERE \"id\" = 5;\n", DataEditor.preview(List.of(ins, del)));
    }

    @Test
    void senzaChiavePrimariaSiUsaUnIndiceUniqueSuColonneNotNull() throws Exception {
        DataEditor e = editor(info(List.of(), List.of(new IndexDef("su_nome", true, List.of("nome")),
                new IndexDef("su_codice", true, List.of("codice")))));
        assertEquals(List.of("codice"), e.keyColumns(), "l'indice su una colonna che accetta NULL non basta");
        IndexDef partial = new IndexDef("attivi", true, List.of("codice"),
                new deer.client.db.IndexDetail("postgresql", "", "", "attivo"));
        assertEquals(List.of(), editor(info(List.of(), List.of(partial))).keyColumns(),
                "fuori dalla condizione due righe possono avere lo stesso codice");
        BoundStatement st = e.statement(new RowChange.Delete(map("codice", "A1")));
        assertEquals("DELETE FROM \"s\".\"t\" WHERE \"codice\" = ?", st.sql());
    }

    @Test
    void unValoreNullNellaChiaveDiventaIsNull() throws Exception {
        DataEditor e = editor(info(List.of("id", "nome"), List.of()));
        BoundStatement st = e.statement(new RowChange.Update(map("id", 1, "nome", null), map("codice", "z")));
        assertEquals("UPDATE \"s\".\"t\" SET \"codice\" = ? WHERE \"id\" = ? AND \"nome\" IS NULL", st.sql());
        assertEquals(List.of("z", 1), st.params());
    }

    @Test
    void senzaChiaveAggiornareECancellareSiRifiuta() throws Exception {
        DataEditor e = editor(info(List.of(), List.of()));
        assertFalse(e.canUpdateRows());
        var ex = assertThrows(DatabaseException.class,
                () -> e.statement(new RowChange.Delete(map("id", 1))));
        assertTrue(ex.getMessage().contains("chiave primaria"), ex.getMessage());
        e.statement(new RowChange.Insert(map("id", 1)));
    }

    @Test
    void unaColonnaSconosciutaOUnaChiaveMancanteSonoErrori() {
        DataEditor e = editor(info(List.of("id"), List.of()));
        assertThrows(DatabaseException.class, () -> e.statement(new RowChange.Insert(map("manca", 1))));
        assertThrows(DatabaseException.class, () -> e.statement(new RowChange.Delete(map("nome", "x"))));
        assertThrows(DatabaseException.class, () -> e.statement(new RowChange.Update(map("id", 1), map())));
    }

    @Test
    void ilTestoDiUnArrayViaggiaSenzaTipoPerchéLoLeggaIlServer() throws Exception {
        Object bound = DataEditor.bindable("{1,2}", col("numeri", Types.ARRAY, true, 1), false);
        BoundStatement.Typed typed = (BoundStatement.Typed) bound;
        assertEquals("{1,2}", typed.value());
        assertEquals(Types.OTHER, typed.jdbcType(), "come stringa il server lo rifiuta: non è un varchar");
    }

    @Test
    void leDateSoloDelServerPassanoComeTestoDoveIlServerLeRilegge() throws Exception {
        DatabasePlugin server = new Generic() {
            @Override
            public boolean exactTemporalText() {
                return true;
            }
        };
        Map<String, Integer> special = Map.of("infinity", Types.DATE, "-infinity", Types.TIMESTAMP,
                "0044-03-15 BC", Types.DATE, "0044-03-15 10:00:00+00:49:56 BC", Types.TIMESTAMP,
                "12026-01-31 10:11:12.0", Types.TIMESTAMP, "24:00:00", Types.TIME);
        for (var e : special.entrySet()) {
            ColumnDef column = col("a", e.getValue(), true, 1);
            var typed = (BoundStatement.Typed) DataEditor.bindable(e.getKey(), column, server);
            assertEquals(e.getKey(), typed.value());
            assertEquals(Types.OTHER, typed.jdbcType(), "il tipo lo sceglie il server");
            // Gli altri motori rifiutano come prima.
            assertThrows(DatabaseException.class, () -> DataEditor.bindable(e.getKey(), column, GENERIC));
        }
        // Un valore comune resta una data vera, e uno sbagliato resta un errore.
        assertEquals(java.time.LocalTime.of(10, 11, 12, 345_678_000),
                DataEditor.bindable("10:11:12.345678", col("a", Types.TIME, true, 1), server));
        assertThrows(DatabaseException.class,
                () -> DataEditor.bindable("domani", col("a", Types.DATE, true, 1), server));
        assertThrows(DatabaseException.class,
                () -> DataEditor.bindable("infinity", col("a", Types.TIME, true, 1), server));
    }

    @Test
    void laConversioneSegueIlTipoDellaColonna() {
        DataEditor e = editor(info(List.of("id"), List.of()));
        assertEquals(42, e.coerce("42", col("a", Types.INTEGER, true, 1)));
        assertEquals(5_000_000_000L, e.coerce("5000000000", col("a", Types.INTEGER, true, 1)));
        assertEquals(new BigDecimal("1.50"), e.coerce("1.50", col("a", Types.NUMERIC, true, 1)));
        assertEquals(2.5, e.coerce("2.5", col("a", Types.DOUBLE, true, 1)));
        assertEquals(Boolean.TRUE, e.coerce("sì", col("a", Types.BOOLEAN, true, 1)));
        assertEquals(Boolean.FALSE, e.coerce("0", col("a", Types.BIT, true, 1)));
        assertEquals(LocalDateTime.of(2024, 3, 1, 13, 45), e.coerce("2024-03-01 13:45:00",
                col("a", Types.TIMESTAMP, true, 1)));
        for (String hex : List.of("0xCAFE", "\\xcafe")) {
            assertArrayEquals(new byte[] {(byte) 0xca, (byte) 0xfe}, (byte[]) e.coerce(hex,
                    col("a", Types.VARBINARY, true, 1)));
        }
        assertThrows(ExplainedArgumentException.class, () -> e.coerce("\\xcaf", col("a", Types.BINARY, true, 1)));
        assertThrows(ExplainedArgumentException.class, () -> e.coerce("0xZZ", col("a", Types.BINARY, true, 1)));
        assertNull(e.coerce(DataEditor.NULL_MARKER, col("a", Types.VARCHAR, true, 1)));
        assertNull(e.coerce("", col("a", Types.INTEGER, true, 1)));
        assertEquals("", e.coerce("", col("a", Types.VARCHAR, true, 1)));
        assertEquals("{\"a\":1}", e.coerce("{\"a\":1}", col("a", Types.OTHER, true, 1)));
        var ex = assertThrows(IllegalArgumentException.class, () -> e.coerce("dodici",
                col("eta", Types.INTEGER, true, 1)));
        assertTrue(ex.getMessage().contains("eta"), ex.getMessage());
    }

    @Test
    void conLeDateComeTestoIlValoreSiControllaEResta() {
        DataEditor e = new DataEditor(new SqlitePlugin(), info(List.of("id"), List.of()));
        assertEquals("2024-03-01", e.coerce("2024-03-01", col("a", Types.DATE, true, 1)));
        assertThrows(IllegalArgumentException.class, () -> e.coerce("01/03/2024", col("a", Types.DATE, true, 1)));
    }

    @Test
    void laPrevisioneNonToccaIPuntiInterrogativiNegliIdentificatori() {
        var st = new BoundStatement("UPDATE \"chi?\" SET \"a\" = ? WHERE \"b\" = ?", java.util.Arrays.asList(
                "x?", null));
        assertEquals("UPDATE \"chi?\" SET \"a\" = 'x?' WHERE \"b\" = NULL;\n", DataEditor.preview(List.of(st)));
        Map<String, Object> conNull = new HashMap<>();
        conNull.put("a", null);
        assertNull(new RowChange.Insert(conNull).values().get("a"));
    }

    /** In più motori {@code TIMESTAMP '…'} perde lo scostamento: li scrive il plugin. */
    @Test
    void lAnteprimaScriveIValoriConLaSintassiDelMotore() {
        var st = new BoundStatement("UPDATE t SET a = ?, b = ?, c = ?, d = ?, e = ? WHERE id = ?", java.util.Arrays.asList(
                OffsetDateTime.parse("2026-03-30T10:11:12.123456+05:30"), OffsetTime.parse("10:11:12.123456-04:00"),
                new byte[] {1, 0x23, (byte) 0xff}, Double.NaN,
                new BoundStatement.Typed(null, Types.TIMESTAMP_WITH_TIMEZONE, "timestamptz"), 1));
        assertEquals("UPDATE t SET a = TIMESTAMP WITH TIME ZONE '2026-03-30 10:11:12.123456+05:30', "
                + "b = TIME WITH TIME ZONE '10:11:12.123456-04:00', c = X'0123ff', d = 'NaN', e = NULL WHERE id = 1;\n",
                DataEditor.preview(List.of(st), new H2Plugin()::valueLiteral));
        assertEquals("UPDATE t SET a = '2026-03-30 10:11:12.123456+05:30', b = '10:11:12.123456-04:00', c = X'0123ff', "
                + "d = 'NaN', e = NULL WHERE id = 1;\n",
                DataEditor.preview(List.of(st), new SqlitePlugin()::valueLiteral));
    }

    @Test
    void ilMarcatoreDefaultDiventaLaParolaChiaveDefault() throws Exception {
        DataEditor e = editor(info(List.of("id"), List.of()));
        BoundStatement ins = e.statement(new RowChange.Insert(map("id", "5", "nome", DataEditor.DEFAULT_MARKER,
                "nato", DataEditor.DEFAULT_MARKER)));
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"nome\", \"nato\") VALUES (?, DEFAULT, DEFAULT)", ins.sql());
        assertEquals(List.of(5), ins.params());
        BoundStatement upd = e.statement(new RowChange.Update(map("id", 7), map("nome", DataEditor.DEFAULT_MARKER,
                "codice", "x")));
        assertEquals("UPDATE \"s\".\"t\" SET \"nome\" = DEFAULT, \"codice\" = ? WHERE \"id\" = ?", upd.sql());
        assertEquals(List.of("x", 7), upd.params());
        assertEquals("UPDATE \"s\".\"t\" SET \"nome\" = DEFAULT, \"codice\" = 'x' WHERE \"id\" = 7;\n",
                DataEditor.preview(List.of(upd)));
        assertTrue(DataEditor.isDefault(DataEditor.DEFAULT_MARKER));
        assertFalse(DataEditor.isDefault("DEFAULT"));
        assertThrows(DatabaseException.class, () -> e.statement(new RowChange.Delete(map("id",
                DataEditor.DEFAULT_MARKER))));
    }

    /** I testi uguali ai marcatori, letti da una riga, sono dati. */
    @Test
    void unTestoUgualeAlMarcatoreRestaTesto() throws Exception {
        DataEditor e = editor(info(List.of("id"), List.of()));
        assertFalse(DataEditor.isDefault("[DEFAULT]"));
        BoundStatement ins = e.statement(new RowChange.Insert(map("id", 5, "nome", "[DEFAULT]", "codice", "[NULL]")));
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"nome\", \"codice\") VALUES (?, ?, ?)", ins.sql());
        assertEquals(List.of(5, "[DEFAULT]", "[NULL]"), ins.params());
    }

    @Test
    void diUnaColonnaCalcolataNonSiScriveNemmenoDefault() throws Exception {
        TableInfo t = new TableInfo(TABLE, List.of(col("id", Types.INTEGER, false, 1), new ColumnDef("doppio",
                "int", Types.INTEGER, 0, 0, true, null, false, "", 2, true)), List.of("id"), List.of(), List.of(), "");
        Object d = DataEditor.DEFAULT_MARKER;
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\") VALUES (DEFAULT)", editor(t).statement(
                new RowChange.Insert(map("id", d, "doppio", d))).sql());
        // Dove DEFAULT tra i valori non c'è, le colonne non si nominano.
        assertEquals("INSERT INTO \"s\".\"t\" DEFAULT VALUES", new DataEditor(new SqlitePlugin(), t).statement(
                new RowChange.Insert(map("id", d, "doppio", d))).sql());
    }

    @Test
    void chiaviNonVincolantiConsentonoSoloInserimenti() throws Exception {
        DatabasePlugin plugin = new Generic() {
            @Override
            public boolean enforcesRowKeys() {
                return false;
            }
        };
        DataEditor e = new DataEditor(plugin, info(List.of("id"), List.of()));
        assertFalse(e.canUpdateRows());
        assertThrows(DatabaseException.class, () -> e.statement(new RowChange.Delete(map("id", 1))));
        assertThrows(DatabaseException.class,
                () -> e.statement(new RowChange.Update(map("id", 1), map("nome", "nuovo"))));
        assertTrue(e.statement(new RowChange.Insert(map("id", 1))).sql().startsWith("INSERT"));
    }
}
