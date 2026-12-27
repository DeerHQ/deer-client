package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.db.IdentityInsert;
import deer.client.db.LongBinaries;
import deer.client.engine.ValueFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Genera istruzioni SQL dalle righe selezionate nella griglia: {@code SELECT}
 * con una {@code WHERE} che le ritrova, {@code INSERT}, {@code UPDATE} e
 * {@code DELETE}. Le righe si identificano con le colonne chiave; senza
 * chiave, con tutte le colonne che si possono scrivere come letterale. Le
 * colonne che calcola il database non si scrivono. I
 * valori sono letterali sicuri ({@link SqlLiterals}): il testo serve da
 * vedere e copiare, non si esegue da solo.
 */
public final class SqlGenerator {
    /** Il nome usato quando la griglia non sa da quale tabella vengono le righe. */
    public static final String PLACEHOLDER_TABLE = "nome_tabella";

    /** Le istruzioni che si possono generare. */
    public enum Kind {
        /** {@code SELECT * … WHERE}. */
        SELECT,
        /** {@code INSERT INTO … VALUES}. */
        INSERT,
        /** {@code UPDATE … SET … WHERE}. */
        UPDATE,
        /** {@code DELETE FROM … WHERE}. */
        DELETE
    }

    private final String table;
    private final List<ColumnInfo> columns;
    private final List<String> keyColumns;
    private final UnaryOperator<String> quoter;
    private final SqlLiterals.Dialect dialect;
    private final Function<byte[], String> binaries;
    private LongBinaries longBinaries = LongBinaries.NONE;
    private Set<Integer> computed = Set.of();
    private Set<Integer> identity = Set.of();
    private IdentityInsert identityInsert = IdentityInsert.OVERRIDING;
    private BiFunction<String, ColumnInfo, String> columnStrings;

    /**
     * @param table il nome della tabella già quotato e qualificato, o {@code null} per un segnaposto
     * @param columns le colonne del risultato, nell'ordine delle righe
     * @param keyColumns le colonne chiave; vuota per usare tutte le colonne
     * @param quoter quota un identificatore
     */
    public SqlGenerator(String table, List<ColumnInfo> columns, List<String> keyColumns,
            UnaryOperator<String> quoter) {
        this(table, columns, keyColumns, quoter, SqlLiterals.Dialect.STANDARD);
    }

    /**
     * @param table il nome della tabella già quotato e qualificato, o {@code null} per un segnaposto
     * @param columns le colonne del risultato, nell'ordine delle righe
     * @param keyColumns le colonne chiave; vuota per usare tutte le colonne
     * @param quoter quota un identificatore
     * @param dialect come il motore scrive stringhe e booleani
     */
    public SqlGenerator(String table, List<ColumnInfo> columns, List<String> keyColumns,
            UnaryOperator<String> quoter, SqlLiterals.Dialect dialect) {
        this(table, columns, keyColumns, quoter, dialect, SqlLiterals::literal);
    }

    /**
     * Come sopra, con i valori binari di {@code INSERT} e {@code UPDATE} scritti da {@code binaries}.
     *
     * @param binaries scrive un letterale binario: di solito {@code DatabasePlugin::valueLiteral}
     */
    public SqlGenerator(String table, List<ColumnInfo> columns, List<String> keyColumns,
            UnaryOperator<String> quoter, SqlLiterals.Dialect dialect,
            Function<byte[], String> binaries) {
        this.dialect = dialect;
        this.columnStrings = (text, column) -> dialect.strings().apply(text, column.jdbcType());
        this.binaries = binaries;
        this.table = table == null || table.isBlank() ? PLACEHOLDER_TABLE : table;
        this.columns = List.copyOf(columns);
        this.keyColumns = keyColumns == null ? List.of() : List.copyOf(keyColumns);
        this.quoter = quoter;
    }

    /** Gli indici delle colonne calcolate dal database, che {@code INSERT} e {@code UPDATE} non scrivono. */
    public SqlGenerator withComputedColumns(Set<Integer> indexes) {
        computed = Set.copyOf(indexes);
        return this;
    }

    /** Scrive i valori tenuti come testo sapendo il tipo della colonna: di solito {@code DatabasePlugin::shownColumnLiteral}. */
    public SqlGenerator withColumnLiterals(BiFunction<String, ColumnInfo, String> literals) {
        columnStrings = literals;
        return this;
    }

    /** Come {@code INSERT} e {@code UPDATE} scrivono i binari troppo lunghi per un letterale. */
    public SqlGenerator withLongBinaries(LongBinaries value) {
        longBinaries = value;
        return this;
    }

    /**
     * Gli indici delle chiavi a cui il numero lo dà il server ({@code GENERATED ALWAYS AS IDENTITY}): un
     * {@code INSERT} le scrive nel modo dato, un {@code UPDATE} le lascia stare.
     */
    public SqlGenerator withIdentityColumns(Set<Integer> indexes, IdentityInsert insert) {
        identity = Set.copyOf(indexes);
        identityInsert = insert;
        return this;
    }

    /**
     * Le istruzioni del tipo dato per le righe, una per riga (per {@code SELECT}
     * una sola), ciascuna terminata da punto e virgola.
     *
     * @throws IllegalArgumentException se un valore non si può scrivere come letterale
     */
    public String generate(Kind kind, List<List<Object>> rows) {
        if (kind == Kind.SELECT) {
            return select(rows);
        }
        boolean chosen = kind == Kind.INSERT && !identity.isEmpty() && !rows.isEmpty();
        StringBuilder out = new StringBuilder(chosen ? identityInsert.before(table) : "");
        for (List<Object> row : rows) {
            LongBinaries.Statement statement = new LongBinaries.Statement(longBinaries, binaries);
            out.append(statement.script(switch (kind) {
                case INSERT -> insert(row, statement);
                case UPDATE -> update(row, statement);
                case DELETE -> "DELETE FROM " + table + " WHERE " + where(row);
                case SELECT -> throw new IllegalStateException();
            })).append('\n');
        }
        return out.append(chosen ? identityInsert.after(table) : "").toString();
    }

    private String select(List<List<Object>> rows) {
        List<String> conditions = new ArrayList<>();
        for (List<Object> row : rows) {
            conditions.add(where(row));
        }
        String sql = "SELECT * FROM " + table;
        if (conditions.size() == 1) {
            sql += " WHERE " + conditions.getFirst();
        } else if (!conditions.isEmpty()) {
            sql += "\nWHERE (" + String.join(")\n   OR (", conditions) + ")";
        }
        return sql + ";\n";
    }

    private String insert(List<Object> row, LongBinaries.Statement statement) {
        List<String> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            if (computed.contains(i)) {
                continue;
            }
            names.add(quoter.apply(columns.get(i).label()));
            values.add(literal(value(row, i), columns.get(i), statement));
        }
        if (names.isEmpty()) {
            throw new IllegalArgumentException(I18n.t("grid.sql.nothingToInsert"));
        }
        return "INSERT INTO " + table + " (" + String.join(", ", names) + ")"
                + (identity.isEmpty() ? "" : identityInsert.clause()) + " VALUES (" + String.join(", ", values) + ")";
    }

    private String update(List<Object> row, LongBinaries.Statement statement) {
        List<String> sets = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            if (computed.contains(i) || identity.contains(i) || keyColumns.contains(columns.get(i).label())) {
                continue;
            }
            sets.add(quoter.apply(columns.get(i).label()) + " = "
                    + literal(value(row, i), columns.get(i), statement));
        }
        if (sets.isEmpty()) {
            throw new IllegalArgumentException(I18n.t("grid.sql.nothingToUpdate"));
        }
        return "UPDATE " + table + " SET " + String.join(", ", sets) + " WHERE " + where(row);
    }

    /** La condizione che identifica la riga. */
    String where(List<Object> row) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo col = columns.get(i);
            Object v = value(row, i);
            if (keyColumns.isEmpty()) {
                // Senza chiave: tutte le colonne, salvo i binari che non si confrontano.
                if (GridValues.isBinary(v) || GridValues.isBinaryType(col.jdbcType())) {
                    continue;
                }
            } else if (!keyColumns.contains(col.label())) {
                continue;
            }
            CellFilter f = new CellFilter(col.label(), i, col.jdbcType(), CellFilter.Operator.EQUAL,
                    java.util.Collections.singletonList(v));
            parts.add(f.toSql(quoter, dialect(col)));
        }
        if (parts.isEmpty()) {
            throw new IllegalArgumentException(I18n.t("grid.sql.noKey"));
        }
        return String.join(" AND ", parts);
    }

    private String literal(Object value, ColumnInfo column, LongBinaries.Statement statement) {
        byte[] bytes = value instanceof byte[] b ? b
                : value instanceof ValueFormatter.Binary b && b.length() == b.head().length ? b.head() : null;
        return bytes != null ? statement.literal(bytes)
                : SqlLiterals.literal(value, column.jdbcType(), dialect(column));
    }

    /** Come il motore scrive i valori di quella colonna. */
    private SqlLiterals.Dialect dialect(ColumnInfo column) {
        return new SqlLiterals.Dialect((text, type) -> columnStrings.apply(text, column), dialect.booleans());
    }

    private static Object value(List<Object> row, int i) {
        return i < row.size() ? row.get(i) : null;
    }
}
