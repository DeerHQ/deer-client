package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.analysis.model.ModelSchema;
import deer.client.db.ColumnDef;
import deer.client.db.LogicalType;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableLimit;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.sql.SqlScriptSplitter;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Lo script di un modello eseguito sul motore vero: ogni istruzione passa, ciò che il motore non ha è già
 * stato detto, e le colonne create tengono i valori come sono.
 */
@Tag(LiveEngine.TAG)
class LiveModelTest {
    private static final String AUTHORS = "dc_modello_autori";
    private static final String BOOKS = "dc_modello_libri";

    private static DataModel model() {
        Entity authors = new Entity(AUTHORS, "Chi scrive l'opera", 0, 0, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                new Attribute("nome", "text(80)", true, "", "Nome e cognome"),
                Attribute.of("foto", LogicalType.of(LogicalType.Kind.BINARY), false),
                Attribute.of("vita", LogicalType.text(0), false)), List.of("id"),
                List.of(new DataModel.Unique("uq_dc_modello_autori", List.of("nome"))), List.of());
        Entity books = new Entity(BOOKS, "", 0, 0, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.BIGINT), true),
                Attribute.of("autore_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                new Attribute("copie", "integer", true, "0", ""),
                Attribute.of("prezzo", LogicalType.decimal(10, 2), false),
                Attribute.of("peso", LogicalType.of(LogicalType.Kind.DOUBLE), false),
                Attribute.of("in_stampa", LogicalType.of(LogicalType.Kind.BOOLEAN), false),
                Attribute.of("uscita", LogicalType.of(LogicalType.Kind.DATE), false),
                Attribute.of("creato", LogicalType.of(LogicalType.Kind.TIMESTAMP), false),
                Attribute.of("codice", LogicalType.of(LogicalType.Kind.UUID), false),
                Attribute.of("dettagli", LogicalType.of(LogicalType.Kind.JSON), false)), List.of("id"),
                List.of(), List.of(new DataModel.Index("ix_dc_modello_libri", false, List.of("autore_id"))));
        return new DataModel(DataModel.FORMAT, "Biblioteca", List.of(books, authors), List.of(Relationship.oneToMany(
                "fk_dc_modello_libri", BOOKS, List.of("autore_id"), AUTHORS, List.of("id"))), List.of());
    }

    @Test
    void loScriptDelModelloCreaTutteLeTabelleEITipiTengonoIValori() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            MetaNode authors = node(engine, AUTHORS);
            MetaNode books = node(engine, BOOKS);
            drop(s, books, authors);
            try {
                String ddl = ModelSchema.ddl(model(), s.plugin(), engine.catalog(), engine.schema());
                run(s, ddl);
                TableInfo a = s.metadata().tableInfo(authors).join();
                TableInfo b = s.metadata().tableInfo(books).join();
                assertEquals(List.of("id", "nome", "foto", "vita"), names(a));
                assertEquals(List.of("id", "autore_id", "copie", "prezzo", "peso", "in_stampa", "uscita", "creato",
                        "codice", "dettagli"), names(b));
                assertEquals(List.of("id", "nome"), a.columns().stream().filter(c -> !c.nullable())
                        .map(ColumnDef::name).toList());
                // Ciò che il motore ha tolto è ciò che era stato annunciato, tabella per tabella.
                Set<Object> announced = new HashSet<>();
                ModelSchema.limits(model(), s.plugin()).forEach(x -> announced.add(x.code() + " " + x.args().get(0)));
                assertEquals(announced.contains(TableLimit.PRIMARY_KEY + " " + AUTHORS), a.primaryKey().isEmpty(), ddl);
                assertEquals(announced.contains(TableLimit.PRIMARY_KEY + " " + BOOKS), b.primaryKey().isEmpty(), ddl);

                byte[] photo = {0, 1, (byte) 0xC3, 0x28, (byte) 0xFF, '\'', '\n', 0};
                String name = "Zoë Žižek 李 🦊";
                String life = "«perché» l'œuvre\n" + "ß漢字🎈 ".repeat(1500).strip();
                insert(engine, s, a, Map.of("id", "1", "nome", name, "foto", photo, "vita", life));
                List<Object> author = row(s, a);
                assertEquals(name, author.get(1).toString());
                if (!engine.id().equals("clickhouse")) { // Tiene i byte in una String, che il driver legge come testo.
                    assertEquals("0x" + HexFormat.of().formatHex(photo), hex(author.get(2)));
                }
                assertEquals(life, author.get(3).toString());

                String code = "0b9f8c1e-6b1d-4c4e-9f3a-2f5d1c7e8a90";
                insert(engine, s, b, Map.of("id", "9007199254740993", "autore_id", "1", "copie", "3",
                        "prezzo", "12345678.90", "codice", code, "dettagli", "{\"titolo\": \"Žižek 李 🦊\"}"));
                List<Object> book = row(s, b);
                assertEquals("9007199254740993", book.get(0).toString());
                assertEquals(0, new BigDecimal("12345678.90").compareTo(new BigDecimal(book.get(3).toString())));
                assertEquals(code, book.get(8).toString().toLowerCase(Locale.ROOT));
                if (!engine.id().equals("h2")) { // Il suo driver legge una colonna JSON come byte.
                    assertTrue(book.get(9).toString().contains("Žižek 李 🦊"), book.get(9).toString());
                }
            } finally {
                drop(s, books, authors);
            }
        }
    }

    /** Dove ogni istruzione si conferma da sola i valori stanno nel testo, come in uno script. */
    private static void insert(LiveEngine engine, DatabaseSession s, TableInfo table, Map<String, Object> values)
            throws Exception {
        var statements = new DataEditor(s.plugin(), table).statements(List.of(new RowChange.Insert(values)));
        if (engine.hasTransactions()) {
            assertEquals(1, s.apply(statements, ExecutionOptions.DEFAULT).join());
        } else {
            run(s, DataEditor.preview(statements, s.plugin()::valueLiteral));
        }
    }

    private static List<Object> row(DatabaseSession s, TableInfo table) {
        List<List<Object>> rows = LiveEngine.rows(s, "SELECT " + String.join(", ", names(table).stream()
                .map(s.plugin()::quoteIdentifier).toList()) + " FROM " + s.plugin().qualified(table.table()));
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private static String hex(Object value) {
        return value instanceof byte[] b ? "0x" + HexFormat.of().formatHex(b) : value.toString();
    }

    private static List<String> names(TableInfo t) {
        return t.columns().stream().map(ColumnDef::name).toList();
    }

    private static MetaNode node(LiveEngine engine, String name) {
        return new MetaNode(MetaKind.TABLE, name, engine.catalog(), engine.schema(), null, null, "", false);
    }

    private static void drop(DatabaseSession s, MetaNode... tables) {
        for (MetaNode t : tables) {
            LiveEngine.attempt(s, s.plugin().dropTableSql(t).replace(";", ""));
        }
    }

    private static void run(DatabaseSession s, String script) {
        for (var st : new SqlScriptSplitter(s.plugin().flavor()).split(script)) {
            if (!st.text().lines().allMatch(l -> l.isBlank() || l.strip().startsWith("--"))) {
                s.execute(st.text(), ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }
}
