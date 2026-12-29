package deer.client.driver.postgresql;

import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.IdentityInsert;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlNames;
import deer.client.db.TableInfo;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le colonne calcolate e quelle che prendono il valore da una sequenza propria,
 * per il confronto di schemi. Il {@code DEFAULT nextval(…)} di un {@code serial} nomina
 * la sequenza di quello schema: copiato in un altro, prende i numeri dalla
 * sequenza sbagliata. Qui {@link ColumnDef#generation()} dice invece che cosa
 * serve per rifarla:
 *
 * <ul>
 *   <li>{@code SERIAL}: una sequenza della colonna ({@code OWNED BY}) con i
 *       parametri di partenza;</li>
 *   <li>{@code SERIAL (AS … INCREMENT BY …)}: lo stesso, con altri parametri;</li>
 *   <li>{@code GENERATED … AS IDENTITY}, con i parametri se non sono quelli di
 *       partenza;</li>
 *   <li>{@code GENERATED ALWAYS AS (…) STORED}, o {@code VIRTUAL}: una colonna
 *       calcolata. Per il driver la formula è un predefinito, e scritta così
 *       diventerebbe un valore qualunque.</li>
 * </ul>
 *
 * <p>Una sequenza che non appartiene alla colonna resta un predefinito
 * qualunque.
 */
final class PostgresGeneration {
    private static final String SERIAL = "SERIAL";
    private static final String IDENTITY = "GENERATED ";
    private static final String BY_DEFAULT = IDENTITY + "BY DEFAULT AS IDENTITY";
    private static final String COMPUTED = "GENERATED ALWAYS AS (";
    private static final String VIRTUAL = ") VIRTUAL";
    private static final String STANDARD = " INCREMENT BY 1 NO MINVALUE NO MAXVALUE START WITH 1 CACHE 1 NO CYCLE";
    private static final Pattern NEXTVAL = Pattern.compile("nextval\\(E?'(.*)'::regclass\\)", Pattern.DOTALL);
    private static final Pattern OPTION = Pattern.compile(
            "INCREMENT BY|NO MINVALUE|MINVALUE|NO MAXVALUE|MAXVALUE|START WITH|CACHE|NO CYCLE|CYCLE");
    /** La lunghezza massima di un nome, in byte. */
    private static final int MAX_NAME = 63;

    /** Le colonne identity (quelle di una partizione non hanno una sequenza loro) e quelle con la propria sequenza. */
    private static final String OWN_SEQUENCES = """
            SELECT t.relname, a.attname, a.attidentity::text, q.seqstart IS NULL OR (q.seqtypid = a.atttypid
                   AND q.seqstart = 1 AND q.seqincrement = 1 AND q.seqmin = 1
                   AND q.seqmax = CASE q.seqtypid WHEN 'smallint'::regtype THEN 32767
                       WHEN 'integer'::regtype THEN 2147483647 ELSE 9223372036854775807 END
                   AND q.seqcache = 1 AND NOT q.seqcycle),
                   format_type(q.seqtypid, NULL), q.seqincrement, q.seqmin, q.seqmax, q.seqstart, q.seqcache,
                   q.seqcycle
            FROM pg_catalog.pg_class t
            JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
            JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid AND a.attnum > 0 AND NOT a.attisdropped
            LEFT JOIN pg_catalog.pg_attrdef ad ON ad.adrelid = t.oid AND ad.adnum = a.attnum
            LEFT JOIN (pg_catalog.pg_depend d
                JOIN pg_catalog.pg_sequence q ON q.seqrelid = d.objid)
                ON d.classid = 'pg_catalog.pg_class'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass
                AND d.refobjid = t.oid AND d.refobjsubid = a.attnum
                AND d.deptype = CASE a.attidentity WHEN '' THEN 'a'::"char" ELSE 'i'::"char" END
            WHERE n.nspname = ? AND t.relkind IN ('r', 'p') AND (a.attidentity <> ''
                OR pg_get_expr(ad.adbin, ad.adrelid)
                    = 'nextval(' || quote_literal(d.objid::regclass::text) || '::regclass)')
            """;

    private static final String ALWAYS_IDENTITY = """
            SELECT a.attname
            FROM pg_catalog.pg_class t
            JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
            JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid
            WHERE n.nspname = ? AND t.relname = ? AND a.attnum > 0 AND NOT a.attisdropped AND a.attidentity = 'a'
            """;

    private PostgresGeneration() {}

    /** Le {@code GENERATED ALWAYS AS IDENTITY}, su un server che le ha. */
    static AssignedColumns assigned(Connection connection, TableInfo table) throws SQLException {
        return AssignedColumns.read(connection, table, ALWAYS_IDENTITY, IdentityInsert.OVERRIDING);
    }

    // ------------------------------------------------------------------ lettura

    /** Le tabelle con {@link ColumnDef#generation()}; come sono se il server non è un PostgreSQL dalla 10. */
    static List<TableInfo> read(Connection connection, List<TableInfo> tables) throws SQLException {
        String schema = tables.isEmpty() ? null : tables.getFirst().table().schema();
        if (schema == null || !supported(connection)) {
            return tables;
        }
        Map<String, Map<String, String>> generations = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(OWN_SEQUENCES)) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    generations.computeIfAbsent(rs.getString(1), t -> new HashMap<>())
                            .put(rs.getString(2), generation(rs));
                }
            }
        }
        if (connection.getMetaData().getDatabaseMajorVersion() >= 18
                && tables.stream().flatMap(t -> t.columns().stream()).anyMatch(ColumnDef::generated)) {
            readVirtual(connection, schema, generations);
        }
        Map<String, Map<String, String>> collations = collations(connection, schema);
        return tables.stream().map(t -> with(t, generations.getOrDefault(t.table().name(), Map.of()),
                collations.getOrDefault(t.table().name(), Map.of()))).toList();
    }

    /** Le colonne con una regola di confronto diversa da quella del loro tipo; il driver non la dice. */
    private static Map<String, Map<String, String>> collations(Connection connection, String schema)
            throws SQLException {
        Map<String, Map<String, String>> out = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT t.relname, a.attname,"
                + " quote_ident(cn.nspname) || '.' || quote_ident(l.collname) FROM pg_catalog.pg_attribute a"
                + " JOIN pg_catalog.pg_class t ON t.oid = a.attrelid"
                + " JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace"
                + " JOIN pg_catalog.pg_type y ON y.oid = a.atttypid"
                + " JOIN pg_catalog.pg_collation l ON l.oid = a.attcollation"
                + " JOIN pg_catalog.pg_namespace cn ON cn.oid = l.collnamespace"
                + " WHERE n.nspname = ? AND t.relkind IN ('r', 'p') AND a.attnum > 0 AND NOT a.attisdropped"
                + " AND a.attcollation <> y.typcollation")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString(1), t -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
                }
            }
        }
        return out;
    }

    /** Dalla 18 una colonna calcolata può non essere salvata nella tabella; il driver non lo dice. */
    private static void readVirtual(Connection connection, String schema, Map<String, Map<String, String>> out)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT t.relname, a.attname,"
                + " pg_get_expr(d.adbin, d.adrelid) FROM pg_catalog.pg_attribute a"
                + " JOIN pg_catalog.pg_class t ON t.oid = a.attrelid"
                + " JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace"
                + " JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum"
                + " WHERE n.nspname = ? AND a.attgenerated = 'v' AND NOT a.attisdropped")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString(1), t -> new HashMap<>())
                            .put(rs.getString(2), COMPUTED + rs.getString(3) + VIRTUAL);
                }
            }
        }
    }

    static boolean supported(Connection connection) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        if (md.getDatabaseMajorVersion() < 10) {
            return false;
        }
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT version()")) {
            return rs.next() && PostgresPlugin.isPostgres(rs.getString(1));
        }
    }

    private static String generation(ResultSet rs) throws SQLException {
        String identity = rs.getString(3);
        boolean serial = identity.isEmpty();
        String kind = serial ? SERIAL
                : IDENTITY + (identity.equals("a") ? "ALWAYS" : "BY DEFAULT") + " AS IDENTITY";
        if (rs.getBoolean(4)) {
            return kind;
        }
        return kind + " (" + (serial ? "AS " + rs.getString(5) + " " : "") + "INCREMENT BY " + rs.getLong(6)
                + " MINVALUE " + rs.getLong(7) + " MAXVALUE " + rs.getLong(8) + " START WITH " + rs.getLong(9)
                + " CACHE " + rs.getLong(10) + (rs.getBoolean(11) ? " CYCLE)" : " NO CYCLE)");
    }

    private static TableInfo with(TableInfo t, Map<String, String> generations, Map<String, String> collations) {
        List<ColumnDef> columns = t.columns().stream().map(PostgresPlugin::numericTypeForDdl)
                .map(c -> new ColumnDef(c.name(), collated(c, collations.get(c.name())), c.jdbcType(), c.size(),
                        c.scale(), c.nullable(), c.defaultValue(), c.autoIncrement(), c.comment(), c.ordinal(),
                        c.generated(), generations.getOrDefault(c.name(), computed(c) ? formula(c) : "")))
                .toList();
        return new TableInfo(t.table(), columns, t.primaryKey(), t.foreignKeys(), t.indexes(), t.comment(),
                t.binaryTextOrder(), t.primaryKeyName());
    }

    /**
     * Il tipo con la sua {@code COLLATE}, che così si confronta e si scrive insieme a lui. La lunghezza va
     * messa prima: {@link DdlWriter#typeOf} la aggiungerebbe in fondo.
     */
    private static String collated(ColumnDef c, String collation) {
        String type = storedType(c);
        if (collation == null) {
            return type;
        }
        return DdlWriter.typeOf(new ColumnDef(c.name(), type, c.jdbcType(), c.size(), c.scale(), c.nullable(), null,
                false, "", c.ordinal())) + " COLLATE " + collation;
    }

    /** Il tipo memorizzato, con i parametri che pgJDBC riporta a parte. */
    private static String storedType(ColumnDef column) {
        String type = column.typeName();
        return switch (type) {
            // pgJDBC chiama serial ogni intero con un nextval, anche di una sequenza condivisa.
            case "smallserial" -> "int2";
            case "serial" -> "int4";
            case "bigserial" -> "int8";
            // Senza parametro PostgreSQL usa sei decimali, anche se (6) è dichiarato esplicitamente.
            case "time", "timetz", "timestamp", "timestamptz" ->
                    column.scale() >= 0 && column.scale() < 6 ? type + "(" + column.scale() + ")" : type;
            case "bit" -> column.size() > 1 ? type + "(" + column.size() + ")" : type;
            // Per varbit senza limite il driver restituisce Integer.MAX_VALUE.
            case "varbit" -> column.size() > 0 && column.size() < Integer.MAX_VALUE
                    ? type + "(" + column.size() + ")" : type;
            default -> type;
        };
    }

    // ------------------------------------------------------------------ generazione chiesta, o letta dal solo driver

    /**
     * Vero se di una colonna si sa soltanto che il valore lo genera il database: è un intero senza predefinito, e
     * basta una identity. Con un {@code nextval} il valore arriva già dal predefinito.
     */
    static boolean becomesIdentity(ColumnDef c) {
        return c.autoIncrement() && !c.generated() && c.generation().isEmpty()
                && (c.defaultValue() == null || c.defaultValue().isBlank())
                && switch (c.typeName().strip().toLowerCase(Locale.ROOT)) {
                    case "smallint", "int2", "integer", "int", "int4", "bigint", "int8" -> true;
                    default -> false;
                };
    }

    /** La colonna con la sua identity, che non accetta {@code NULL}, se {@link #becomesIdentity}; altrimenti com'è. */
    static ColumnDef withAutoIncrement(ColumnDef c) {
        return !becomesIdentity(c) ? c : new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size(), c.scale(),
                false, null, true, c.comment(), c.ordinal(), BY_DEFAULT);
    }

    /** Chi toglie la generazione a una colonna con un {@code nextval}, e lascia il resto, toglie quel predefinito. */
    static ColumnDef withoutSequence(ColumnDef current, ColumnDef wanted) {
        String value = wanted.defaultValue();
        return current.autoIncrement() && !wanted.autoIncrement() && !wanted.generated()
                && wanted.generation().isEmpty() && value != null && value.strip().startsWith("nextval(")
                && DdlWriter.sameDefault(current.defaultValue(), value) ? withDefault(wanted, null) : wanted;
    }

    // ------------------------------------------------------------------ colonne calcolate

    /** Vero se la colonna è calcolata e se ne sa la formula. */
    static boolean computed(ColumnDef c) {
        return c.generated() && (c.generation().startsWith(COMPUTED)
                || c.generation().isEmpty() && c.defaultValue() != null && !c.defaultValue().isBlank());
    }

    /** La formula com'è nel DDL; se la colonna è stata letta dal solo driver, il predefinito è la formula. */
    private static String formula(ColumnDef c) {
        return c.generation().isEmpty() ? COMPUTED + c.defaultValue().strip() + ") STORED" : c.generation();
    }

    /**
     * Vero se la colonna va tolta e rifatta. PostgreSQL non ha un {@code ALTER}
     * che renda calcolata una colonna, cambia una formula solo dalla 17, non
     * converte una colonna virtuale, e non cambia il tipo di una colonna che
     * una formula usa.
     */
    static boolean recreates(ColumnDef current, ColumnDef wanted, java.util.Collection<String> retyped) {
        if (!computed(wanted)) {
            return computed(current) && formula(current).endsWith(VIRTUAL);
        }
        return !computed(current) || !formula(current).equals(formula(wanted))
                || retyped.stream().anyMatch(name -> SqlNames.mentions(formula(wanted), name));
    }

    // ------------------------------------------------------------------ istruzioni

    /** La definizione di una colonna calcolata, o che {@code serial} o {@code identity} bastano a rifare. */
    static String definition(PostgresPlugin plugin, ColumnDef c) {
        String type = DdlWriter.typeOf(c);
        return plugin.quoteIdentifier(c.name()) + " " + (computed(c) ? type + " " + formula(c)
                : identity(c) ? type + " " + c.generation() : serialType(type)) + (c.nullable() ? "" : " NOT NULL");
    }

    static String createTable(PostgresPlugin plugin, TableInfo table) {
        List<ColumnDef> columns = new ArrayList<>();
        StringBuilder before = new StringBuilder();
        StringBuilder after = new StringBuilder();
        for (ColumnDef c : table.columns()) {
            if (needsSequence(c)) {
                before.append(createSequence(plugin, table.table(), c)).append('\n');
                after.append(ownSequence(plugin, table.table(), c)).append('\n');
                columns.add(withNextval(plugin, table.table(), c));
            } else {
                columns.add(c);
            }
        }
        return before + DdlWriter.createTable(new TableInfo(table.table(), columns, table.primaryKey(),
                table.foreignKeys(), table.indexes(), table.comment()), plugin) + after;
    }

    static String addColumn(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        boolean sequence = needsSequence(c);
        String add = "ALTER TABLE " + plugin.qualified(table) + " ADD COLUMN "
                + plugin.columnDefinition(sequence ? withNextval(plugin, table, c) : c) + ";";
        return sequence ? createSequence(plugin, table, c) + "\n" + add + "\n" + ownSequence(plugin, table, c) : add;
    }

    /**
     * Come {@link PostgresPlugin#alterColumnSql}, quando almeno una delle due colonne è calcolata o ha una
     * sequenza propria.
     */
    static String alterColumn(PostgresPlugin plugin, MetaNode table, ColumnDef current, ColumnDef wanted) {
        if (!computed(wanted) && computed(current) && formula(current).endsWith(VIRTUAL)) {
            return keepValues(plugin, table, current, wanted);
        }
        if (recreates(current, wanted, List.of())) {
            return plugin.dropColumnSql(table, current.name()) + "\n" + plugin.addColumnSql(table, wanted);
        }
        String alter = "ALTER TABLE " + plugin.qualified(table) + " ALTER COLUMN ";
        if (computed(wanted)) {
            // Il tipo di una colonna calcolata non vuole USING: il valore lo dà la formula.
            String type = DdlWriter.sameType(current, wanted) ? "" : alter + plugin.quoteIdentifier(wanted.name())
                    + " TYPE " + DdlWriter.typeOf(wanted) + ";";
            String nullable = current.nullable() == wanted.nullable() ? "" : plugin.setNullableSql(table, wanted);
            return (type + "\n" + nullable).strip();
        }
        if (computed(current)) {
            return (alter + plugin.quoteIdentifier(current.name()) + " DROP EXPRESSION;\n"
                    + alterColumn(plugin, table, withDefault(current, null), wanted)).strip();
        }
        boolean sameGeneration = current.generation().equals(wanted.generation());
        String column = alter + plugin.quoteIdentifier(wanted.name());
        List<String> out = new ArrayList<>();
        List<String> after = new ArrayList<>();
        ColumnDef from = identity(current) ? withDefault(current, null) : current;
        ColumnDef to = wanted;
        if (identity(current) && !identity(wanted)) {
            out.add(alter + plugin.quoteIdentifier(current.name()) + " DROP IDENTITY;");
        }
        if (identity(wanted)) {
            to = withDefault(wanted, null);
            if (serial(current)) {
                after.add("ALTER SEQUENCE " + currentSequence(plugin, table, current) + " OWNED BY NONE;");
            }
            if (!identity(current)) {
                after.add(column + " ADD " + wanted.generation() + ";");
                after.add(startAfterRows(plugin, table, wanted, "pg_get_serial_sequence("
                        + DdlWriter.literal(plugin.qualified(table)) + ", " + DdlWriter.literal(wanted.name()) + ")"));
            } else if (!sameGeneration) {
                after.add(column + " SET " + wanted.generation().replaceFirst(" AS IDENTITY.*", "") + " "
                        + OPTION.matcher(options(wanted)).replaceAll("SET $0") + ";");
            }
        } else if (serial(wanted) && serial(current)) {
            to = withDefault(wanted, current.defaultValue());
            // Cambiare il tipo della colonna non cambia quello della sua sequenza.
            if (!sameGeneration || !DdlWriter.sameType(current, wanted)) {
                after.add("ALTER SEQUENCE " + currentSequence(plugin, table, current) + " " + options(wanted) + ";");
            }
        } else if (serial(wanted)) {
            out.add(createSequence(plugin, table, wanted));
            to = withNextval(plugin, table, wanted);
            after.add(ownSequence(plugin, table, wanted));
            after.add(startAfterRows(plugin, table, wanted, DdlWriter.literal(sequence(plugin, table, wanted))));
        }
        out.add(plugin.plainAlterColumn(table, from, to));
        out.addAll(after);
        return String.join("\n", out.stream().filter(s -> !s.isEmpty()).toList());
    }

    /**
     * Una colonna virtuale diventa normale. {@code DROP EXPRESSION} non vale, perché nella tabella i valori non ci
     * sono: si salvano in una colonna nuova, che poi prende il suo nome. Con {@code USING} e non con un
     * {@code UPDATE}, che farebbe scattare i trigger.
     */
    private static String keepValues(PostgresPlugin plugin, MetaNode table, ColumnDef current, ColumnDef wanted) {
        String name = fitting(current.name(), "_new");
        String alter = "ALTER TABLE " + plugin.qualified(table) + " ";
        String type = DdlWriter.typeOf(wanted);
        ColumnDef saved = new ColumnDef(wanted.name(), wanted.typeName(), wanted.jdbcType(), wanted.size(),
                wanted.scale(), true, null, false, "", wanted.ordinal());
        return (alter + "ADD COLUMN " + plugin.quoteIdentifier(name) + " " + type + ";\n"
                + alter + "ALTER COLUMN " + plugin.quoteIdentifier(name) + " TYPE " + type + " USING "
                + plugin.quoteIdentifier(current.name()) + "::" + type + ";\n"
                + plugin.dropColumnSql(table, current.name()) + "\n"
                + plugin.renameColumnSql(table, name, wanted.name()) + "\n"
                + alterColumn(plugin, table, saved, wanted)).strip();
    }

    private static boolean identity(ColumnDef c) {
        return !c.generated() && c.generation().startsWith(IDENTITY);
    }

    static boolean alwaysIdentity(ColumnDef c) {
        return identity(c) && c.generation().startsWith(IDENTITY + "ALWAYS ");
    }

    private static boolean serial(ColumnDef c) {
        return c.generation().startsWith(SERIAL);
    }

    /** Vero se il tipo {@code serial} non basta: altri parametri, o una colonna che accetta {@code NULL}. */
    private static boolean needsSequence(ColumnDef c) {
        return serial(c) && (c.nullable() || !c.generation().equals(SERIAL));
    }

    private static String serialType(String type) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "int2", "smallint" -> "smallserial";
            case "int8", "bigint" -> "bigserial";
            default -> "serial";
        };
    }

    /** I parametri della sequenza, tutti: servono anche a togliere quelli di prima. */
    private static String options(ColumnDef c) {
        int open = c.generation().indexOf('(');
        if (open >= 0) {
            return c.generation().substring(open + 1, c.generation().length() - 1);
        }
        return identity(c) ? STANDARD.strip() : "AS " + switch (serialType(DdlWriter.typeOf(c))) {
            case "smallserial" -> "smallint";
            case "bigserial" -> "bigint";
            default -> "integer";
        } + STANDARD;
    }

    private static String createSequence(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        return "CREATE SEQUENCE " + sequence(plugin, table, c) + " " + options(c) + ";";
    }

    private static String ownSequence(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        return "ALTER SEQUENCE " + sequence(plugin, table, c) + " OWNED BY " + plugin.qualified(table) + "."
                + plugin.quoteIdentifier(c.name()) + ";";
    }

    /** Se la tabella ha già righe, la sequenza nuova riparte dopo il numero più alto. */
    private static String startAfterRows(PostgresPlugin plugin, MetaNode table, ColumnDef c, String sequence) {
        if (options(c).contains("INCREMENT BY -")) {
            return "";
        }
        String max = "MAX(" + plugin.quoteIdentifier(c.name()) + ")";
        return "SELECT setval(" + sequence + ", " + max + "::bigint) FROM " + plugin.qualified(table) + " HAVING "
                + max + " > 0;";
    }

    /** Il nome qualificato della sequenza della colonna, come la chiamerebbe {@code serial}. */
    private static String sequence(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        return plugin.qualified(new MetaNode(MetaKind.SEQUENCE, sequenceName(table.name(), c.name()),
                table.catalog(), table.schema(), null, null, "", false));
    }

    /** {@code tabella_colonna_seq}; se è troppo lungo si accorcia il più lungo dei due nomi, come fa il server. */
    static String sequenceName(String table, String column) {
        String t = table;
        String c = column;
        while (bytes(t) + bytes(c) + "__seq".length() > MAX_NAME) {
            if (bytes(t) > bytes(c)) {
                t = t.substring(0, t.offsetByCodePoints(t.length(), -1));
            } else {
                c = c.substring(0, c.offsetByCodePoints(c.length(), -1));
            }
        }
        return t + "_" + c + "_seq";
    }

    /** Il nome con {@code end} in fondo, accorciato se serve. */
    private static String fitting(String name, String end) {
        String out = name;
        while (bytes(out) + bytes(end) > MAX_NAME) {
            out = out.substring(0, out.offsetByCodePoints(out.length(), -1));
        }
        return out + end;
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    /** La sequenza che la colonna usa adesso, come la scrive il suo predefinito. */
    private static String currentSequence(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        Matcher m = NEXTVAL.matcher(c.defaultValue() == null ? "" : c.defaultValue());
        return m.matches() ? m.group(1).replace("''", "'") : sequence(plugin, table, c);
    }

    private static ColumnDef withNextval(PostgresPlugin plugin, MetaNode table, ColumnDef c) {
        return withDefault(c, "nextval(" + DdlWriter.literal(sequence(plugin, table, c)) + "::regclass)");
    }

    /** La colonna con un predefinito scritto, senza {@link ColumnDef#generation()}. */
    private static ColumnDef withDefault(ColumnDef c, String value) {
        return new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size(), c.scale(), c.nullable(), value,
                c.autoIncrement(), c.comment(), c.ordinal());
    }
}
