package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.engine.MigrationScript;
import deer.client.engine.PluginRegistry;
import deer.client.engine.SchemaDiff;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** I commenti del SQL generato seguono la lingua dell'interfaccia; le istruzioni no. */
class CommentiSqlTradottiTest {

    @BeforeEach
    void comeAllAvvio() {
        SqlComment.setWords(ExplanationTexts::text);
    }

    @AfterEach
    void ripristina() {
        SqlComment.setWords(Explanation::message);
        I18n.init("it");
    }

    private static DatabasePlugin plugin(String id) {
        return PluginRegistry.load().byId(id).orElseThrow();
    }

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, null, null, null, null, "", false);
    }

    private static ColumnDef column(String name, String type, boolean nullable) {
        return new ColumnDef(name, type, Types.OTHER, 0, 0, nullable, null, false, "", 1);
    }

    /** Ogni DDL che un motore può rifiutare con un commento, con il nome dato alla tabella e alle colonne. */
    private static Map<String, String> ddl(DatabasePlugin p, String name) {
        MetaNode table = node(MetaKind.TABLE, name);
        ForeignKeyDef unnamed = new ForeignKeyDef("", List.of(name), null, "clienti", List.of("id"), "NO ACTION",
                "NO ACTION");
        TableInfo before = new TableInfo(table, List.of(column("a", "INTEGER", true)), List.of("a"), List.of(unnamed),
                List.of(), "");
        TableInfo after = new TableInfo(table, List.of(column("a", "TEXT", false), column("b", "TEXT", false)),
                List.of("b"), List.of(), List.of(), "");
        Map<String, Supplier<String>> calls = new LinkedHashMap<>();
        calls.put("colonna nuova", () -> p.addColumnSql(table, column(name, "TEXT", false)));
        calls.put("tipo", () -> p.alterColumnTypeSql(table, column(name, "TEXT", true)));
        calls.put("obbligatoria", () -> p.setNullableSql(table, column(name, "TEXT", false)));
        calls.put("facoltativa", () -> p.setNullableSql(table, column(name, "TEXT", true)));
        calls.put("predefinito", () -> p.setDefaultSql(table, column(name, "TEXT", true)));
        calls.put("chiave primaria", () -> p.addPrimaryKeySql(table, List.of(name)));
        calls.put("senza chiave primaria", () -> p.dropPrimaryKeySql(table, ""));
        calls.put("chiave esterna", () -> p.addForeignKeySql(table, unnamed));
        calls.put("senza chiave esterna", () -> p.dropForeignKeySql(table, unnamed));
        calls.put("togli", () -> p.dropSql(node(MetaKind.COLUMN, name), false));
        calls.put("rinomina", () -> p.renameSql(node(MetaKind.PROCEDURE, name), "nuovo"));
        calls.put("schema", () -> p.createSchemaSql(name));
        calls.put("sequenza", () -> p.createSequenceSql(null, name, 1, 1));
        calls.put("merge", () -> p.mergeSql(table, List.of("id", "a"), List.of("id"), List.of("1", "2")));
        calls.put("non disponibile", () -> DdlWriter.unavailable(table));
        calls.put("migrazione", () -> MigrationScript.generate(SchemaDiff.compare(List.of(after), List.of(before)), p));
        Map<String, String> out = new LinkedHashMap<>();
        calls.forEach((what, sql) -> {
            try {
                out.put(what, sql.get());
            } catch (UnsupportedOperationException | IllegalArgumentException e) {
                // Un motore senza SQL non ha DDL.
                out.put(what, "");
            }
        });
        return out;
    }

    private static String statements(String sql) {
        return sql.lines().filter(l -> !l.startsWith("--")).collect(Collectors.joining("\n"));
    }

    private static String comments(String sql) {
        return sql.lines().filter(l -> l.startsWith("--")).collect(Collectors.joining("\n"));
    }

    @Test
    void ilDdlCheIlMotoreNonSaScrivereLoSpiegaNellaLingua() {
        DatabasePlugin sqlite = plugin("sqlite");
        MetaNode t = node(MetaKind.TABLE, "ordini");
        ColumnDef c = column("importo", "TEXT", true);
        I18n.init("en");
        assertEquals("""
                -- SQLite cannot change the type of the column «importo» to TEXT with ALTER TABLE.
                -- Rebuild the table "ordini": CREATE TABLE for a new table with the structure you want,
                -- INSERT INTO ... SELECT for the data, DROP TABLE "ordini", ALTER TABLE ... RENAME TO "ordini",
                -- then the indexes and triggers again; with PRAGMA foreign_keys = OFF during the rebuild.""",
                sqlite.alterColumnTypeSql(t, c));
        I18n.init("de");
        assertTrue(sqlite.alterColumnTypeSql(t, c).startsWith(
                "-- Das kann SQLite mit ALTER TABLE nicht: den Typ der Spalte „importo“ in TEXT ändern."),
                "lo stesso plugin segue il cambio di lingua");
        I18n.init("fr");
        assertEquals("-- MySQL n'a pas de séquences ici : utilisez AUTO_INCREMENT.",
                plugin("mysql").createSequenceSql(null, "s", 1, 1));
        I18n.init("it");
        assertTrue(sqlite.alterColumnTypeSql(t, c).startsWith(
                "-- SQLite non sa cambiare il tipo della colonna «importo» in TEXT con ALTER TABLE.\n"
                        + "-- Ricostruisci la tabella \"ordini\": "));
    }

    @Test
    void fuoriDaiCommentiIlSqlEUgualeNelleSeiLingue() {
        List<String> translated = new ArrayList<>();
        for (DatabasePlugin p : PluginRegistry.load().all()) {
            I18n.init("it");
            Map<String, String> italian = ddl(p, "ordini");
            for (String lang : I18n.LANGUAGES) {
                I18n.init(lang);
                ddl(p, "ordini").forEach((what, sql) -> {
                    String where = p.id() + ", " + what + ", " + lang;
                    String it = italian.get(what);
                    assertEquals(statements(it), statements(sql), where);
                    assertEquals(comments(it).lines().count(), comments(sql).lines().count(), where);
                    if (!lang.equals("it") && !comments(it).isEmpty()) {
                        assertNotEquals(comments(it), comments(sql), where);
                        translated.add(where);
                    }
                });
            }
        }
        assertTrue(translated.contains("sqlite, tipo, pt") && translated.contains("duckdb, chiave esterna, es"),
                translated.toString());
    }

    @Test
    void unNomeConUnACapoRestaNelCommentoInOgniLingua() {
        String name = "x\rDROP TABLE clienti;\n\u2028DROP TABLE ordini;";
        for (DatabasePlugin p : PluginRegistry.load().all()) {
            Map<String, String> plain = ddl(p, "ordini");
            for (String lang : I18n.LANGUAGES) {
                I18n.init(lang);
                ddl(p, name).forEach((what, sql) -> {
                    // Solo dove il motore risponde con un commento e basta: altrove il nome è tra virgolette.
                    if (!plain.get(what).isBlank() && statements(plain.get(what)).isBlank()) {
                        for (String line : sql.strip().split("\\R")) {
                            // Una riga vuota separa le parti dello script di migrazione.
                            assertTrue(line.isBlank() || line.startsWith("--"),
                                    p.id() + ", " + what + ", " + lang + ": " + line);
                        }
                    }
                });
            }
        }
    }

    @Test
    void senzaLeParoleDellApplicazioneIlCommentoRestaItaliano() {
        SqlComment.setWords(Explanation::message);
        I18n.init("en");
        assertEquals("-- Trino non ha sequenze.", plugin("trino").createSequenceSql(null, "s", 1, 1));
        assertFalse(I18n.t("reason.trino.NO_SEQUENCES").contains("sequenze"));
    }
}
