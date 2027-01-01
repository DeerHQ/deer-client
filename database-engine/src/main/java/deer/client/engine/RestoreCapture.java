package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.DmlTarget;
import deer.client.sql.IdentifierCase;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** Legge, nella transazione dell'istruzione, le righe che un UPDATE o un DELETE toccano. */
final class RestoreCapture {
    /** Righe per lettura, quando si rileggono per chiave. */
    private static final int CHUNK = 200;

    private final DatabasePlugin plugin;
    private final Connection connection;
    private final TableInfo info;
    private final List<String> keys;
    private final List<String> columns = new ArrayList<>();
    private final List<Integer> types = new ArrayList<>();
    private final List<List<Object>> before = new ArrayList<>();

    private RestoreCapture(DatabasePlugin plugin, Connection connection, TableInfo info, List<String> keys) {
        this.plugin = plugin;
        this.connection = connection;
        this.info = info;
        this.keys = keys;
    }

    /** Perché le righe non si possono copiare: lo si dice prima di eseguire. */
    static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;
        final transient Explanation why;

        Refused(EngineProblem problem, Object... args) {
            this.why = Explanation.of(problem, args);
        }
    }

    /** La tabella scritta nell'istruzione, con la sua struttura. */
    static TableInfo table(DatabasePlugin plugin, Connection connection, String written) throws SQLException {
        var source = plugin.singleTableSource("SELECT * FROM " + written);
        if (source.isEmpty()) {
            return null;
        }
        var origin = plugin.locateTable(connection, source.get(), statement -> {}).orElse(null);
        if (origin == null) {
            return null;
        }
        var names = plugin.identifierCase();
        if (names == IdentifierCase.UNKNOWN) {
            var md = connection.getMetaData();
            names = md.storesUpperCaseIdentifiers() ? IdentifierCase.UPPER
                    : md.storesLowerCaseIdentifiers() ? IdentifierCase.LOWER : names;
        }
        Optional<String> table = names.stored(origin.table(), origin.tableQuoted());
        Optional<String> schema = origin.schema() == null ? Optional.empty()
                : names.stored(origin.schema(), origin.schemaQuoted());
        if (table.isEmpty()) {
            return null;
        }
        String catalog = origin.catalog() == null && plugin.usesCatalogs() ? connection.getCatalog()
                : origin.catalog();
        String inSchema = schema.orElse(plugin.usesSchemas() ? connection.getSchema() : null);
        TableInfo info = MetadataService.tableToEdit(plugin, connection,
                new MetaNode(MetaKind.TABLE, table.get(), catalog, inSchema, null, null, "", false));
        return info.columns().isEmpty() ? null : info;
    }

    /**
     * Copia le righe che l'istruzione toccherà.
     *
     * @param sql l'istruzione
     * @param params i parametri della condizione, per le istruzioni preparate
     * @param maxRows righe al massimo
     */
    static RestoreCapture before(DatabasePlugin plugin, Connection connection, String sql, List<Object> params,
            int maxRows) throws SQLException, Refused {
        DmlTarget target = DmlTarget.parse(sql, plugin.flavor())
                .orElseThrow(() -> new Refused(EngineProblem.RESTORE_NOT_SIMPLE));
        TableInfo info = table(plugin, connection, target.table());
        if (info == null) {
            throw new Refused(EngineProblem.RESTORE_NOT_SIMPLE);
        }
        List<String> keys = new DataEditor(plugin, info).keyColumns();
        if (keys.isEmpty()) {
            throw new Refused(EngineProblem.RESTORE_NO_KEY, target.table());
        }
        if (target.verb().equals("UPDATE") && assignsKey(plugin, sql, keys)) {
            throw new Refused(EngineProblem.RESTORE_KEY_CHANGED, target.table());
        }
        RestoreCapture capture = new RestoreCapture(plugin, connection, info, keys);
        String select = plugin.lockedQuery(target.selectSql());
        capture.read(select, params, capture.before, maxRows);
        return capture;
    }

    /** Le righe di adesso con le chiavi di quelle date. */
    static List<List<Object>> current(DatabasePlugin plugin, Connection connection, TableInfo info,
            RestoreCopy copy) throws SQLException {
        RestoreCapture capture = new RestoreCapture(plugin, connection, info, copy.keys());
        capture.columns.addAll(copy.columns());
        capture.types.addAll(copy.types());
        return capture.byKeys(copy.before());
    }

    /** La copia completa, dopo che l'istruzione è stata eseguita nella stessa transazione. */
    RestoreCopy after(String connectionId, String sql) throws SQLException {
        var table = info.table();
        return new RestoreCopy(RestoreCopy.newId(), connectionId, System.currentTimeMillis(), sql, table.catalog(),
                table.schema(), table.name(), columns, types, keys, before,
                before.isEmpty() ? List.of() : byKeys(before));
    }

    int rows() {
        return before.size();
    }

    /** Aggiunge le righe di un'altra istruzione sulla stessa tabella. */
    boolean merge(RestoreCapture other) {
        if (!other.info.table().qualifiedName().equals(info.table().qualifiedName())) {
            return false;
        }
        before.addAll(other.before);
        return true;
    }

    /** Lo spazio delle righe di prima. */
    long bytes() {
        var table = info.table();
        return new RestoreCopy("", "", 0, "", table.catalog(), table.schema(), table.name(), columns, types, keys,
                before, List.of()).encode().length;
    }

    private List<List<Object>> byKeys(List<List<Object>> rows) throws SQLException {
        List<Integer> positions = keys.stream().map(columns::indexOf).toList();
        List<List<Object>> out = new ArrayList<>();
        for (int from = 0; from < rows.size(); from += CHUNK) {
            List<String> conditions = new ArrayList<>();
            for (List<Object> row : rows.subList(from, Math.min(rows.size(), from + CHUNK))) {
                var key = new DataCompare.Result(columns, columns, types, positions, List.of(), List.of(), 0, 0, 0, 0,
                        0, 0, List.of(), false);
                conditions.add("(" + DataCompareScript.where(key, row, types, plugin) + ")");
            }
            read("SELECT * FROM " + plugin.qualified(info.table()) + " WHERE " + String.join(" OR ", conditions),
                    List.of(), out, Integer.MAX_VALUE);
        }
        return Collections.unmodifiableList(out);
    }

    private void read(String select, List<Object> params, List<List<Object>> into, int max) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(plugin.serverText(select))) {
            for (int i = 0; i < params.size(); i++) {
                DataEditor.bind(ps, i + 1, params.get(i), plugin);
            }
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                if (columns.isEmpty()) {
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        columns.add(md.getColumnLabel(i));
                        types.add(plugin.standardType(md.getColumnType(i)));
                    }
                }
                CopyReader reader = new CopyReader(rs, plugin);
                int read = 0;
                while (rs.next() && read++ <= max) {
                    List<Object> row = reader.row();
                    // Un tipo che non si rilegge uguale (array, oggetti del driver) si tiene come testo del server.
                    for (int i = 0; i < row.size(); i++) {
                        if (!RestoreCopy.supported(row.get(i))) {
                            row.set(i, rs.getString(i + 1));
                        }
                    }
                    into.add(row);
                }
            }
        }
    }

    /** Vero se il SET assegna una colonna della chiave: la riga dopo non si ritroverebbe. */
    static boolean assignsKey(DatabasePlugin plugin, String sql, List<String> keys) {
        List<Token> tokens = new SqlLexer(plugin.flavor()).tokenize(sql).stream().filter(Token::significant).toList();
        boolean set = false;
        int depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            String text = tokens.get(i).text();
            if (text.equals("(")) {
                depth++;
            } else if (text.equals(")")) {
                depth--;
            } else if (depth == 0 && text.equalsIgnoreCase("SET")) {
                set = true;
            } else if (depth == 0 && text.equalsIgnoreCase("WHERE")) {
                return false;
            } else if (set && depth == 0 && i + 1 < tokens.size() && tokens.get(i + 1).text().equals("=")) {
                String name = text.replaceAll("^[\"`\\[]|[\"`\\]]$", "");
                if (keys.stream().anyMatch(name::equalsIgnoreCase)) {
                    return true;
                }
            }
        }
        return false;
    }
}
