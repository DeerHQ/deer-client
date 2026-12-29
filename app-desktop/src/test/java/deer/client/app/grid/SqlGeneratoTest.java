package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.IdentityInsert;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlGeneratoTest {
    private static final List<ColumnInfo> COLS = List.of(new ColumnInfo("id", "integer", Types.INTEGER),
            new ColumnInfo("nome", "varchar", Types.VARCHAR), new ColumnInfo("foto", "blob", Types.BLOB));
    private static final List<List<Object>> ROWS = List.of(Arrays.asList(1, "O'Hara", null),
            Arrays.asList(2, null, new byte[] {1}));

    private static SqlGenerator gen(List<String> keys) {
        return new SqlGenerator("\"s\".\"t\"", COLS, keys, SqlLiterals.STANDARD_QUOTER);
    }

    @Test
    void selectConLaChiaveRitrovaLeRighe() {
        assertEquals("SELECT * FROM \"s\".\"t\"\nWHERE (\"id\" = 1)\n   OR (\"id\" = 2);\n",
                gen(List.of("id")).generate(SqlGenerator.Kind.SELECT, ROWS));
        assertEquals("SELECT * FROM \"s\".\"t\" WHERE \"id\" = 1;\n",
                gen(List.of("id")).generate(SqlGenerator.Kind.SELECT, ROWS.subList(0, 1)));
    }

    @Test
    void senzaChiaveSiUsanoTutteLeColonneTranneIBinari() {
        assertEquals("DELETE FROM \"s\".\"t\" WHERE \"id\" = 2 AND \"nome\" IS NULL;\n",
                gen(List.of()).generate(SqlGenerator.Kind.DELETE, ROWS.subList(1, 2)));
    }

    @Test
    void insertEUpdateScrivonoLetteraliSicuri() {
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"nome\", \"foto\") VALUES (1, 'O''Hara', NULL);\n",
                gen(List.of("id")).generate(SqlGenerator.Kind.INSERT, ROWS.subList(0, 1)));
        assertEquals("UPDATE \"s\".\"t\" SET \"nome\" = NULL, \"foto\" = X'01' WHERE \"id\" = 2;\n",
                gen(List.of("id")).generate(SqlGenerator.Kind.UPDATE, ROWS.subList(1, 2)));
    }

    @Test
    void leColonneCalcolateSiLeggonoMaNonSiScrivono() {
        SqlGenerator g = gen(List.of("id")).withComputedColumns(java.util.Set.of(1));
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\", \"foto\") VALUES (1, NULL);\n",
                g.generate(SqlGenerator.Kind.INSERT, ROWS.subList(0, 1)));
        assertEquals("UPDATE \"s\".\"t\" SET \"foto\" = NULL WHERE \"id\" = 1;\n",
                g.generate(SqlGenerator.Kind.UPDATE, ROWS.subList(0, 1)));
        assertEquals("DELETE FROM \"s\".\"t\" WHERE \"id\" = 1 AND \"nome\" = 'O''Hara';\n",
                gen(List.of()).withComputedColumns(java.util.Set.of(1)).generate(SqlGenerator.Kind.DELETE,
                        ROWS.subList(0, 1)));
        SqlGenerator all = gen(List.of("id")).withComputedColumns(java.util.Set.of(0, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> all.generate(SqlGenerator.Kind.INSERT, ROWS));
        assertThrows(IllegalArgumentException.class, () -> all.generate(SqlGenerator.Kind.UPDATE, ROWS));
    }

    @Test
    void unaChiaveIdentitySiInserisceMaNonSiAggiorna() {
        java.util.function.Function<IdentityInsert, SqlGenerator> with = insert -> gen(List.of())
                .withComputedColumns(java.util.Set.of(1, 2)).withIdentityColumns(java.util.Set.of(0), insert);
        String values = "VALUES (1);\n";
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\") OVERRIDING SYSTEM VALUE " + values,
                with.apply(IdentityInsert.OVERRIDING).generate(SqlGenerator.Kind.INSERT, ROWS.subList(0, 1)));
        assertEquals("SET IDENTITY_INSERT \"s\".\"t\" ON;\nINSERT INTO \"s\".\"t\" (\"id\") " + values
                        + "SET IDENTITY_INSERT \"s\".\"t\" OFF;\n",
                with.apply(IdentityInsert.SWITCHED).generate(SqlGenerator.Kind.INSERT, ROWS.subList(0, 1)));
        assertEquals("INSERT INTO \"s\".\"t\" (\"id\") " + values,
                with.apply(IdentityInsert.REFUSED).generate(SqlGenerator.Kind.INSERT, ROWS.subList(0, 1)));
        assertEquals("UPDATE \"s\".\"t\" SET \"foto\" = NULL WHERE \"id\" = 1 AND \"nome\" = 'O''Hara';\n",
                gen(List.of()).withComputedColumns(java.util.Set.of(1))
                        .withIdentityColumns(java.util.Set.of(0), IdentityInsert.SWITCHED)
                        .generate(SqlGenerator.Kind.UPDATE, ROWS.subList(0, 1)));
    }

    @Test
    void senzaTabellaSiUsaUnSegnaposto() {
        String sql = new SqlGenerator(null, COLS, List.of("id"), SqlLiterals.STANDARD_QUOTER)
                .generate(SqlGenerator.Kind.DELETE, ROWS.subList(0, 1));
        assertTrue(sql.startsWith("DELETE FROM " + SqlGenerator.PLACEHOLDER_TABLE + " "), sql);
    }

    @Test
    void unBinarioTroncatoNonSiScrive() {
        List<List<Object>> rows = List.of(Arrays.asList(3, "x",
                new deer.client.engine.ValueFormatter.Binary(new byte[] {1}, 99)));
        assertThrows(IllegalArgumentException.class, () -> gen(List.of("id")).generate(SqlGenerator.Kind.INSERT,
                rows));
    }

    @Test
    void unTestoTroncatoNonSiScrive() {
        List<List<Object>> rows = List.of(Arrays.asList(3,
                "x".repeat(deer.client.engine.ValueFormatter.LOB_PREVIEW) + "…", null));
        assertThrows(IllegalArgumentException.class, () -> gen(List.of("id")).generate(SqlGenerator.Kind.INSERT,
                rows));
    }

    @Test
    void loScriptGeneratoUsaIlLetteraleDelMotore() {
        SqlLiterals.Dialect backslash = new SqlLiterals.Dialect(
                (s, jdbcType) -> "'" + s.replace("\\", "\\\\").replace("'", "''") + "'",
                SqlLiterals.Dialect.STANDARD.booleans());
        List<deer.client.db.ColumnInfo> cols = List.of(new deer.client.db.ColumnInfo("k", "VARCHAR",
                java.sql.Types.VARCHAR));
        List<List<Object>> rows = List.of(List.<Object>of("x\\' OR 1=1 -- "));
        String sql = new SqlGenerator("t", cols, List.of("k"), SqlLiterals.STANDARD_QUOTER, backslash)
                .generate(SqlGenerator.Kind.DELETE, rows);
        org.junit.jupiter.api.Assertions.assertEquals("DELETE FROM t WHERE \"k\" = 'x\\\\'' OR 1=1 -- ';\n", sql);
    }

    /** Le date della griglia sono testo: chi scrive il letterale sa in che colonna vanno. */
    @Test
    void unTestoSiScriveSecondoIlTipoDellaColonna() {
        deer.client.db.DatabasePlugin sqlServer = sqlServer();
        String text = "2026-03-04 10:11:12";
        List<ColumnInfo> cols = List.of(new ColumnInfo("id", "int", java.sql.Types.INTEGER),
                new ColumnInfo("quando", "datetime", java.sql.Types.TIMESTAMP),
                new ColumnInfo("nota", "varchar", java.sql.Types.VARCHAR));
        List<List<Object>> rows = List.of(List.of(1, text, text));
        SqlGenerator generator = new SqlGenerator("t", cols, List.of("id"), sqlServer::quoteIdentifier,
                SqlLiterals.Dialect.of(sqlServer));
        assertEquals("INSERT INTO t ([id], [quando], [nota]) VALUES (1, '2026-03-04T10:11:12', '" + text + "');\n",
                generator.generate(SqlGenerator.Kind.INSERT, rows));
        assertEquals("UPDATE t SET [quando] = '2026-03-04T10:11:12', [nota] = '" + text + "' WHERE [id] = 1;\n",
                generator.generate(SqlGenerator.Kind.UPDATE, rows));
        assertEquals("[quando] = '2026-03-04T10:11:12'",
                new CellFilter("quando", 1, java.sql.Types.TIMESTAMP, CellFilter.Operator.EQUAL, List.of(text)).toSql(
                        sqlServer::quoteIdentifier, SqlLiterals.Dialect.of(sqlServer)));
    }

    private static deer.client.db.DatabasePlugin sqlServer() {
        return java.util.ServiceLoader.load(deer.client.db.DatabasePlugin.class).stream()
                .map(java.util.ServiceLoader.Provider::get).filter(p -> p.id().equals("sqlserver"))
                .findFirst().orElseThrow();
    }

    /** SQL Server legge {@code TRUE} come il nome di una colonna: se c'è, il DELETE toglie un'altra riga. */
    @Test
    void unBooleanoSiScriveComeVuoleIlMotore() {
        deer.client.db.DatabasePlugin sqlServer = sqlServer();
        SqlLiterals.Dialect dialect = SqlLiterals.Dialect.of(sqlServer);
        List<ColumnInfo> cols = List.of(new ColumnInfo("attivo", "bit", Types.BIT),
                new ColumnInfo("TRUE", "bit", Types.BIT));
        List<List<Object>> rows = List.of(List.of(true, false));
        SqlGenerator generator = new SqlGenerator("t", cols, List.of("attivo"), sqlServer::quoteIdentifier, dialect);
        assertEquals("SELECT * FROM t WHERE [attivo] = 1;\n", generator.generate(SqlGenerator.Kind.SELECT, rows));
        assertEquals("DELETE FROM t WHERE [attivo] = 1;\n", generator.generate(SqlGenerator.Kind.DELETE, rows));
        assertEquals("UPDATE t SET [TRUE] = 0 WHERE [attivo] = 1;\n",
                generator.generate(SqlGenerator.Kind.UPDATE, rows));
        assertEquals("INSERT INTO t ([attivo], [TRUE]) VALUES (1, 0);\n",
                generator.generate(SqlGenerator.Kind.INSERT, rows));
        assertEquals("([attivo] IN (1, 0) OR [attivo] IS NULL)", new CellFilter("attivo", 0, Types.BIT,
                CellFilter.Operator.IN, Arrays.asList(true, false, null)).toSql(sqlServer::quoteIdentifier, dialect));
    }

    /** Un'area di testo toglie questi caratteri e l'editor li cambia: la chiave diventerebbe un'altra. */
    @Test
    void iCaratteriDiControlloSiScrivonoSecondoIlMotore() {
        java.util.Map<String, String> expected = new java.util.TreeMap<>();
        for (String id : List.of("postgresql", "cockroachdb", "duckdb")) {
            expected.put(id, "E'l''\\\\\\x0D\nfine\\x01'");
        }
        for (String id : List.of("clickhouse", "snowflake")) {
            expected.put(id, "'l''\\\\\\x0D\nfine\\x01'");
        }
        for (String id : List.of("h2", "trino")) {
            expected.put(id, "U&'l''\\\\\\000D\nfine\\0001'");
        }
        for (String id : List.of("mysql", "mariadb")) {
            expected.put(id, "CONCAT(_utf8mb4'l''', CHAR(92 USING utf8mb4), CHAR(13 USING utf8mb4), _utf8mb4'\nfine', "
                    + "CHAR(1 USING utf8mb4))");
        }
        expected.put("sqlite", "'l''\\' || char(13) || '\nfine' || char(1)");
        expected.put("oracle", "'l''\\' || CHR(13) || '\nfine' || CHR(1)");
        expected.put("sqlserver", "'l''\\' + CHAR(13) + '\nfine' + CHAR(1)");
        String text = "l'\\\r\nfine\u0001";

        java.util.Map<String, String> written = new java.util.TreeMap<>();
        for (deer.client.db.DatabasePlugin p : java.util.ServiceLoader.load(deer.client.db.DatabasePlugin.class)) {
            if (p.id().equals("generic")) {
                // Di un motore che non si conosce non si offre un comando che forse tocca un'altra riga.
                assertThrows(IllegalArgumentException.class, () -> p.shownTextLiteral(text, java.sql.Types.VARCHAR));
            } else {
                written.put(p.id(), p.shownTextLiteral(text, java.sql.Types.VARCHAR));
                assertEquals(written.get(p.id()), p.shownLiteral(text, java.sql.Types.VARCHAR));
            }
            // Ciò che un'area di testo conserva resta com'è.
            assertEquals(p.textLiteral("a\n\tè", java.sql.Types.VARCHAR),
                    p.shownTextLiteral("a\n\tè", java.sql.Types.VARCHAR));
        }
        assertEquals(expected, written);
    }

    /** Il log della transazione e le anteprime si scrivono anche dove il comando non si può offrire. */
    @Test
    void conIlDriverGenericoUnElencoDiventaUnCommento() {
        for (deer.client.db.DatabasePlugin p : java.util.ServiceLoader.load(deer.client.db.DatabasePlugin.class)) {
            String shown = deer.client.db.ControlCharacters.statement(p, literals -> "DELETE FROM t WHERE k = "
                    + literals.apply("l'\r\nfine", java.sql.Types.VARCHAR) + " AND v IS "
                    + literals.apply(null, java.sql.Types.VARCHAR));
            assertEquals(p.id().equals("generic") ? "-- DELETE FROM t WHERE k = 'l''\\u000D\n-- fine' AND v IS NULL"
                    : "DELETE FROM t WHERE k = " + p.shownLiteral("l'\r\nfine", java.sql.Types.VARCHAR)
                            + " AND v IS NULL", shown);
        }
    }

    /** SQL Server ferma un'unione a 8.000 byte senza dirlo, e SQLite non legge più di 1.000 operatori in fila. */
    @Test
    void unTestoLungoNonSiPerdeNellUnione() {
        java.util.Map<String, deer.client.db.DatabasePlugin> plugins = new java.util.HashMap<>();
        java.util.ServiceLoader.load(deer.client.db.DatabasePlugin.class).forEach(p -> plugins.put(p.id(), p));
        String text = "riga\r\n".repeat(1500);
        String sqlServer = plugins.get("sqlserver").shownTextLiteral(text, java.sql.Types.VARCHAR);
        assertEquals(1500, sqlServer.split("CAST\\(CHAR\\(13\\) AS varchar\\(max\\)\\)", -1).length - 1);
        String sqlite = plugins.get("sqlite").shownTextLiteral(text, java.sql.Types.VARCHAR);
        for (String group : sqlite.split("[()]{2,}|\\) \\|\\| \\(")) {
            assertTrue(group.split(" \\|\\| ").length <= 200, group);
        }
    }

    @Test
    void iBinariHannoIlLetteraleDelMotore() {
        List<ColumnInfo> cols = List.of(new ColumnInfo("d", "bytea", java.sql.Types.BINARY));
        String sql = new SqlGenerator("t", cols, List.of(), SqlLiterals.STANDARD_QUOTER, SqlLiterals.Dialect.STANDARD,
                b -> "'\\x" + java.util.HexFormat.of().formatHex(b) + "'").generate(SqlGenerator.Kind.INSERT,
                        List.of(List.of(new deer.client.engine.ValueFormatter.Binary(new byte[] {1}, 1))));
        assertEquals("INSERT INTO t (\"d\") VALUES ('\\x01');\n", sql);
    }

    @Test
    void iValoriPassanoDalTipoDellaColonnaNeiValoriENellaCondizione() {
        List<ColumnInfo> cols = List.of(new ColumnInfo("giorno", "date", Types.DATE),
                new ColumnInfo("tag", "array(integer)", Types.ARRAY));
        SqlGenerator generator = new SqlGenerator("t", cols, List.of("giorno"), SqlLiterals.STANDARD_QUOTER)
                .withColumnLiterals((text, column) -> column.typeName() + ":" + text);
        assertEquals("INSERT INTO t (\"giorno\", \"tag\") VALUES (date:2026-03-04, array(integer):{1});\n",
                generator.generate(SqlGenerator.Kind.INSERT, List.of(List.of("2026-03-04", "{1}"))));
        assertEquals("UPDATE t SET \"tag\" = array(integer):{1} WHERE \"giorno\" = date:2026-03-04;\n",
                generator.generate(SqlGenerator.Kind.UPDATE, List.of(List.of("2026-03-04", "{1}"))));
    }

    @Test
    void unBinarioTroppoLungoVaNelBloccoDellaSuaIstruzione() {
        List<ColumnInfo> cols = List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
                new ColumnInfo("d", "BLOB", Types.BLOB));
        SqlGenerator generator = new SqlGenerator("t", cols, List.of("id"), SqlLiterals.STANDARD_QUOTER)
                .withLongBinaries(new deer.client.db.LongBinaries() {
            @Override
            public boolean tooLong(byte[] value) {
                return value.length > 1;
            }

            @Override
            public String name(int index) {
                return "b" + index;
            }

            @Override
            public String block(List<byte[]> values, String statement) {
                return "[" + values.size() + " " + statement + "]";
            }

            @Override
            public String terminator() {
                return "\n/";
            }
        });
        List<List<Object>> rows = List.of(List.of(1, new byte[2]), List.of(2, new byte[1]));
        assertEquals("[1 INSERT INTO t (\"id\", \"d\") VALUES (1, b0)]\n/\n"
                + "INSERT INTO t (\"id\", \"d\") VALUES (2, X'00');\n",
                generator.generate(SqlGenerator.Kind.INSERT, rows));
        assertEquals("[1 UPDATE t SET \"d\" = b0 WHERE \"id\" = 1]\n/\nUPDATE t SET \"d\" = X'00' WHERE \"id\" = 2;\n",
                generator.generate(SqlGenerator.Kind.UPDATE, rows));
    }
}
