package deer.client.db;

import deer.client.core.Explanation;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Il DDL generico, scritto da una {@link TableInfo}: va bene per ogni
 * database che parla SQL standard, ma non conosce ciò che il catalogo JDBC
 * non descrive (vincoli CHECK, partizioni, opzioni di memorizzazione). I
 * plugin che possono chiedere il DDL al database lo fanno da sé.
 */
public final class DdlWriter {
    private DdlWriter() {}

    /**
     * {@code CREATE TABLE} con colonne, {@code NOT NULL}, {@code DEFAULT},
     * chiave primaria e chiavi esterne, seguito dai {@code CREATE INDEX} degli
     * indici che non coincidono con la chiave primaria e dai commenti.
     */
    public static String createTable(TableInfo info, DatabasePlugin plugin) {
        return createTable(info, List.of(), plugin);
    }

    /**
     * Come {@link #createTable(TableInfo, DatabasePlugin)}, con altri vincoli già scritti nel dialetto del motore:
     * chi li legge dal catalogo toglie da {@code info} la chiave e gli indici che riscrive qui.
     *
     * @param constraints i vincoli, uno per riga della tabella, senza virgola
     */
    public static String createTable(TableInfo info, List<String> constraints, DatabasePlugin plugin) {
        return createTable(info, constraints, plugin, index -> false);
    }

    /** Come {@link #createTable(TableInfo, DatabasePlugin)}, con gli indici unici selezionati come vincoli. */
    public static String createTable(TableInfo info, DatabasePlugin plugin, Predicate<IndexDef> inlineUnique) {
        return createTable(info, List.of(), plugin, inlineUnique);
    }

    private static String createTable(TableInfo info, List<String> constraints, DatabasePlugin plugin,
            Predicate<IndexDef> inlineUnique) {
        String table = plugin.qualified(info.table());
        List<String> lines = new ArrayList<>();
        for (ColumnDef c : info.columns()) {
            lines.add("    " + plugin.columnDefinition(c));
        }
        if (!info.primaryKey().isEmpty()) {
            lines.add("    PRIMARY KEY (" + columnList(info.primaryKey(), plugin) + ")");
        }
        for (String constraint : constraints) {
            lines.add("    " + constraint);
        }
        for (ForeignKeyDef fk : info.foreignKeys()) {
            lines.add("    " + foreignKeyClause(info.table(), fk, plugin));
        }
        StringBuilder indexes = new StringBuilder();
        for (IndexDef index : info.indexes()) {
            if (index.isPrimaryKey(info.primaryKey())) {
                continue;
            }
            if (index.unique() && inlineUnique.test(index)) {
                lines.add("    UNIQUE (" + columnList(index.columns(), plugin) + ")");
            } else {
                indexes.append('\n').append(createIndex(index, info.table(), plugin)).append('\n');
            }
        }
        StringBuilder out = new StringBuilder("CREATE TABLE ").append(table).append(" (\n")
                .append(String.join(",\n", lines)).append("\n);\n").append(indexes);
        if (!info.comment().isEmpty()) {
            out.append("\nCOMMENT ON TABLE ").append(table).append(" IS ").append(literal(info.comment()))
                    .append(";\n");
        }
        for (ColumnDef c : info.columns()) {
            if (!c.comment().isEmpty()) {
                out.append("COMMENT ON COLUMN ").append(table).append('.').append(plugin.quoteIdentifier(c.name()))
                        .append(" IS ").append(literal(c.comment())).append(";\n");
            }
        }
        return out.toString();
    }

    /**
     * {@code CREATE [UNIQUE] INDEX} di un indice della tabella, con la forma e
     * la condizione lette dal server. Se il motore di {@code plugin} non sa
     * scriverle, un commento che lo spiega: senza, l'indice imporrebbe
     * un'altra cosa.
     */
    public static String createIndex(IndexDef index, MetaNode table, DatabasePlugin plugin) {
        IndexDetail d = index.detail();
        if (d != null && !d.writableBy(plugin.id())) {
            return indexNotWritten(index, table.name());
        }
        return "CREATE " + (index.unique() ? "UNIQUE " : "") + (d == null || d.kind().isEmpty() ? "" : d.kind() + " ")
                + "INDEX " + plugin.quoteIdentifier(index.name()) + " ON " + plugin.qualified(table) + " "
                + (d == null || d.body().isEmpty() ? "(" + columnList(index.columns(), plugin) + ")" : d.body())
                + (index.predicate().isEmpty() ? "" : " WHERE " + index.predicate()) + ";";
    }

    /** Il commento al posto di un indice che il motore non può scrivere com'è. */
    public static String indexNotWritten(IndexDef index, String table) {
        return SqlComment.of(DdlNote.INDEX_NOT_WRITTEN, index.name(), table,
                (index.unique() ? "UNIQUE " : "") + index.description());
    }

    /** Il tipo della colonna con dimensione e scala, quando il tipo le prevede. */
    public static String typeOf(ColumnDef c) {
        String type = c.typeName();
        if (type.contains("(") || c.size() <= 0 || c.size() >= 1_000_000) {
            return type;
        }
        return switch (c.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.BINARY, Types.VARBINARY ->
                    type + "(" + c.size() + ")";
            case Types.DECIMAL, Types.NUMERIC -> type + "(" + c.size() + (c.scale() > 0 ? "," + c.scale() : "")
                    + ")";
            default -> type;
        };
    }

    /**
     * Il tipo di una colonna come si legge nel navigator: la lunghezza solo se
     * il tipo la prende, per esempio {@code varchar(80)} o {@code bit(8)}, con
     * la scala se c'è, {@code numeric(12,2)}. Il driver dà una dimensione a
     * ogni tipo, anche a {@code bool} e {@code timestamptz}, e una enorme a un
     * {@code numeric} senza limiti: decide il nome del tipo.
     */
    public static String shownType(ColumnDef c) {
        String type = c.typeName() == null ? "" : c.typeName();
        String name = type.toUpperCase(java.util.Locale.ROOT);
        boolean decimal = name.startsWith("DEC") || name.startsWith("NUM");
        boolean sized = decimal || name.contains("CHAR") && c.jdbcType() != Types.ARRAY || name.contains("BINARY") || name.equals("RAW")
                || name.equals("STRING") || name.equals("VARBIT") || name.equals("BIT") && c.size() > 1;
        // mssql-jdbc scrive «numeric() identity», con il posto della precisione vuoto.
        int hole = type.indexOf("()");
        if (hole < 0 && type.contains("(")) {
            return type;
        }
        // La precisione più grande è 1.000, di PostgreSQL; Oracle dà la scala -127 a un NUMBER senza limiti.
        if (!sized || c.size() <= 0 || c.size() >= (decimal ? 1_001 : 1_000_000)
                || name.equals("NUMBER") && c.scale() == -127) {
            return hole < 0 ? type : type.substring(0, hole) + type.substring(hole + 2);
        }
        String size = "(" + c.size() + (decimal && c.scale() != 0 ? "," + c.scale() : "") + ")";
        if (hole >= 0) {
            return type.substring(0, hole) + size + type.substring(hole + 2);
        }
        // MySQL vuole «DECIMAL(10,2) UNSIGNED».
        int unsigned = name.indexOf(" UNSIGNED");
        return unsigned < 0 ? type + size : type.substring(0, unsigned) + size + type.substring(unsigned);
    }

    /**
     * Un tipo dello standard SQL per un tipo JDBC, per creare una colonna in
     * un altro database: {@code VARCHAR(n)} fino a 4000 caratteri, oltre il
     * tipo dei testi lunghi; {@code DECIMAL(p,s)} con la precisione d'origine.
     *
     * @param longText il tipo dei testi lunghi del dialetto, per esempio {@code CLOB}
     * @param binary il tipo dei dati binari del dialetto, per esempio {@code BLOB}
     */
    public static String portableType(int jdbcType, int size, int scale, String longText, String binary) {
        return switch (jdbcType) {
            case Types.BIT, Types.BOOLEAN -> "BOOLEAN";
            case Types.TINYINT, Types.SMALLINT -> "SMALLINT";
            case Types.INTEGER -> "INTEGER";
            case Types.BIGINT -> "BIGINT";
            case Types.DECIMAL, Types.NUMERIC -> decimalType(size, scale, 38, 38, "DECIMAL(38,10)");
            case Types.REAL -> "REAL";
            // Per JDBC un FLOAT ha la precisione di un DOUBLE.
            case Types.FLOAT, Types.DOUBLE -> "DOUBLE PRECISION";
            case Types.CHAR, Types.NCHAR -> size > 0 && size <= 2000 ? "CHAR(" + size + ")" : longText;
            case Types.VARCHAR, Types.NVARCHAR -> size > 0 && size <= 4000 ? "VARCHAR(" + size + ")" : longText;
            case Types.DATE -> "DATE";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> "TIME";
            case Types.TIMESTAMP -> "TIMESTAMP";
            case Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP WITH TIME ZONE";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> binary;
            default -> longText;
        };
    }

    /**
     * {@code DECIMAL(p,s)} che tiene tutti i valori della colonna d'origine, se il motore ci arriva. Una
     * scala oltre la precisione, come in {@code NUMBER(3,5)}, o negativa, come in {@code NUMBER(5,-2)}, si
     * scrive con una precisione più grande. Oltre i limiti del motore restano prima le cifre intere, con almeno
     * dieci decimali se l'origine li ha: un valore che non ci sta lo ferma {@link DatabasePlugin#keepsValue}.
     *
     * @param maxPrecision la precisione più grande del motore
     * @param maxScale la scala più grande del motore
     * @param unlimited il tipo per una colonna senza precisione dichiarata
     */
    public static String decimalType(int size, int scale, int maxPrecision, int maxScale, String unlimited) {
        // Un numero senza precisione arriva come 0, o con una enorme che nessuna dichiarazione accetta.
        if (size <= 0 || size > Math.max(1_000, maxPrecision)) {
            return unlimited;
        }
        int s = Math.max(0, scale);
        int p = Math.max(size - Math.min(0, scale), s);
        if (p > maxPrecision || s > maxScale) {
            int integers = p - s;
            s = Math.min(Math.min(s, maxScale), Math.max(Math.min(s, 10), maxPrecision - integers));
            p = Math.min(maxPrecision, integers + s);
        }
        return "DECIMAL(" + p + "," + s + ")";
    }

    /** Un commento SQL che dice che il DDL di questo oggetto non è disponibile. */
    public static String unavailable(MetaNode node) {
        return SqlComment.of(DdlNote.UNAVAILABLE, node.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                node.qualifiedName()) + "\n";
    }

    /** Un commento SQL per un oggetto che non compare più nel catalogo con lo stesso nome. */
    public static String missingObject(MetaNode node) {
        return SqlComment.of(DdlNote.OBJECT_MISSING, node.qualifiedName()) + "\n";
    }

    /** Un commento SQL con le proprietà di una tabella che il DDL non sa scrivere. */
    public static String notRebuilt(MetaNode table, List<String> properties) {
        return SqlComment.of(DdlNote.NOT_REBUILT, table.qualifiedName(), String.join(", ", properties)) + "\n";
    }

    /** Un letterale stringa SQL, con gli apici raddoppiati. */
    public static String literal(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    /** Le colonne tra virgolette, separate da virgole. */
    public static String columnList(List<String> columns, DatabasePlugin plugin) {
        return String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList());
    }

    /**
     * La definizione di una colonna: nome tra virgolette, tipo con
     * {@link #typeOf}, {@code DEFAULT} se c'è e {@code NOT NULL} se la colonna
     * è obbligatoria.
     */
    public static String columnDefinition(ColumnDef c, DatabasePlugin plugin) {
        StringBuilder sb = new StringBuilder(plugin.quoteIdentifier(c.name())).append(' ').append(typeOf(c));
        if (c.defaultValue() != null && !c.defaultValue().isBlank()) {
            sb.append(" DEFAULT ").append(c.defaultValue().strip());
        }
        if (!c.nullable()) {
            sb.append(" NOT NULL");
        }
        return sb.toString();
    }

    /**
     * Il vincolo di una chiave esterna, senza virgola né punto e virgola:
     * {@code [CONSTRAINT n] FOREIGN KEY (...) REFERENCES t (...) [ON UPDATE ...] [ON DELETE ...]}.
     * La tabella puntata ha sempre il suo schema, anche quando è quello di {@code table}: un nome da solo si
     * cerca nello schema corrente della sessione, e può essere un'altra tabella.
     *
     * @param table la tabella che punta
     */
    public static String foreignKeyClause(MetaNode table, ForeignKeyDef fk, DatabasePlugin plugin) {
        StringBuilder sb = new StringBuilder();
        if (!fk.name().isEmpty()) {
            sb.append("CONSTRAINT ").append(plugin.quoteIdentifier(fk.name())).append(' ');
        }
        String schema = !plugin.qualifiesReferences() ? null
                : fk.refSchema() == null || fk.refSchema().isEmpty() ? table.schema() : fk.refSchema();
        MetaNode ref = new MetaNode(MetaKind.TABLE, fk.refTable(), null, schema, null, null, "", false);
        sb.append("FOREIGN KEY (").append(columnList(fk.columns(), plugin)).append(") REFERENCES ")
                .append(plugin.qualified(ref));
        // Senza colonne punta alla chiave primaria, come l'ha scritta chi l'ha dichiarata.
        if (!fk.refColumns().isEmpty()) {
            sb.append(" (").append(columnList(fk.refColumns(), plugin)).append(')');
        }
        if (!fk.onUpdate().equals("NO ACTION")) {
            sb.append(" ON UPDATE ").append(fk.onUpdate());
        }
        if (!fk.onDelete().equals("NO ACTION")) {
            sb.append(" ON DELETE ").append(fk.onDelete());
        }
        return sb.toString();
    }

    /**
     * Un commento SQL che spiega perché una modifica non si può scrivere nel
     * dialetto, con le parole di {@link SqlComment}: ogni riga comincia con {@code -- }.
     */
    public static String unsupported(Explanation reason) {
        return SqlComment.of(reason);
    }

    /** Come {@link #unsupported(Explanation)}, con il motivo e i suoi valori. */
    public static String unsupported(Explanation.Code reason, Object... args) {
        return SqlComment.of(reason, args);
    }

    /**
     * La stessa tabella senza commenti di tabella e colonne, per i dialetti
     * che non hanno {@code COMMENT ON}.
     */
    public static TableInfo withoutComments(TableInfo info) {
        List<ColumnDef> columns = info.columns().stream().map(c -> new ColumnDef(c.name(), c.typeName(),
                c.jdbcType(), c.size(), c.scale(), c.nullable(), c.defaultValue(), c.autoIncrement(), "",
                c.ordinal(), c.generated(), c.generation())).toList();
        return new TableInfo(info.table(), columns, info.primaryKey(), info.foreignKeys(), info.indexes(), "");
    }

    /**
     * Vero se le due colonne hanno lo stesso tipo, con dimensione e scala,
     * senza contare maiuscole e spazi, tranne che nei valori tra apici, per
     * esempio quelli di un {@code ENUM}.
     */
    public static boolean sameType(ColumnDef a, ColumnDef b) {
        return normalizedType(a).equals(normalizedType(b));
    }

    /** Vero se i due valori predefiniti sono uguali, contando assente e vuoto come la stessa cosa. */
    public static boolean sameDefault(String a, String b) {
        String x = a == null ? "" : a.strip();
        String y = b == null ? "" : b.strip();
        return x.equals(y);
    }

    private static String normalizedType(ColumnDef c) {
        // Le parti dispari stanno tra apici; un apice raddoppiato chiude e riapre, senza cambiare il conto.
        String[] parts = typeOf(c).split("'", -1);
        for (int i = 0; i < parts.length; i += 2) {
            parts[i] = parts[i].toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        }
        return String.join("'", parts);
    }
}
