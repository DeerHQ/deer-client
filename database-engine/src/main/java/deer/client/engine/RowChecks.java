package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.engine.trace.TraceMasking;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Le righe da modificare com'erano nella griglia, da confrontare con quelle del database subito prima di
 * scrivere: un altro client può averle cambiate, o averne messa un'altra con la stessa chiave.
 *
 * <p>Si rileggono nella stessa transazione della scrittura e con lo stesso lettore della griglia, così lo stesso
 * dato ha la stessa forma. Un {@code WHERE} con i valori di prima non basterebbe: decimali, date e testi lunghi
 * non si ritrovano in ogni motore. Una riga che non c'è più la dice il conteggio delle righe toccate.
 */
public final class RowChecks {
    /** Righe rilette con una sola query: con la rete lenta una query per riga raddoppierebbe l'attesa. */
    private static final int BATCH = 50;
    /** Caratteri di un valore nel messaggio. */
    private static final int SHOWN = 60;
    /** Il testo di un oggetto Java che non sa scriversi: cambia a ogni lettura. */
    private static final Pattern IDENTITY = Pattern.compile(
            "(?:\\[+[A-Z]|\\[*[\\w$]+(?:\\.[\\w$]+)+;?)@[0-9a-f]+");

    private final DatabasePlugin plugin;
    private final List<String> keys;
    private final List<Query> queries;

    /** Una lettura: la query, le colonne che legge e le righe attese. */
    private List<RowChecks> parts = List.of();

    /** I controlli di più tabelle, per un salvataggio in una sola transazione. */
    public static RowChecks all(List<RowChecks> parts) {
        RowChecks out = new RowChecks(parts.getFirst().plugin);
        out.parts = List.copyOf(parts);
        return out;
    }

    private RowChecks(DatabasePlugin plugin) {
        this.plugin = plugin;
        this.keys = List.of();
        this.queries = List.of();
    }

    private record Query(BoundStatement select, List<String> columns, List<Map<String, Object>> expected) {}

    /**
     * @param editor l'editor delle stesse modifiche
     * @param changes le modifiche; di {@code UPDATE} e {@code DELETE} si confrontano tutte le colonne in
     *     {@code keyValues}, con i valori letti
     * @throws DatabaseException se una riga non si può identificare
     */
    RowChecks(DataEditor editor, DatabasePlugin plugin, List<? extends RowChange> changes) throws DatabaseException {
        this.plugin = plugin;
        this.keys = editor.keyColumns();
        this.queries = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RowChange change : changes) {
            Map<String, Object> read = switch (change) {
                case RowChange.Update u -> u.keyValues();
                case RowChange.Delete d -> d.keyValues();
                case RowChange.Insert i -> Map.of();
            };
            // Con la sola chiave non c'è niente da confrontare.
            if (read.size() > keys.size()) {
                rows.add(read);
            }
        }
        for (int from = 0; from < rows.size(); from += BATCH) {
            List<Map<String, Object>> batch = rows.subList(from, Math.min(from + BATCH, rows.size()));
            List<String> columns = editor.table().columns().stream().map(ColumnDef::name)
                    .filter(batch.getFirst()::containsKey).toList();
            queries.add(new Query(editor.rowsQuery(columns, batch), columns, List.copyOf(batch)));
        }
    }

    /**
     * Rilegge le righe e le confronta.
     *
     * @param running riceve l'istruzione in corso, da poter fermare, e {@code null} quando è finita
     * @throws RowConflictException alla prima riga diversa
     */
    void run(Connection connection, Consumer<PreparedStatement> running) throws SQLException, DatabaseException {
        for (RowChecks part : parts) {
            part.run(connection, running);
        }
        for (Query query : queries) {
            try (PreparedStatement ps = connection.prepareStatement(query.select().sql())) {
                running.accept(ps);
                for (int p = 0; p < query.select().params().size(); p++) {
                    DataEditor.bind(ps, p + 1, query.select().params().get(p), plugin);
                }
                compare(query, read(ps, query));
            } finally {
                running.accept(null);
            }
        }
    }

    private List<List<Object>> read(PreparedStatement ps, Query query) throws SQLException {
        // Un LOB che la griglia non ha letto non si legge neanche qui: se ne confronta la dimensione.
        boolean lazy = query.expected().stream()
                .anyMatch(r -> r.values().stream().anyMatch(ValueFormatter.Lob.class::isInstance));
        List<List<Object>> rows = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            List<ColumnInfo> info = DatabaseSession.columns(rs.getMetaData(), plugin);
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 0; i < query.columns().size(); i++) {
                    row.add(ValueFormatter.readRowValue(rs, i + 1, ServerTemporal.readType(info.get(i), plugin), lazy,
                            plugin));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private void compare(Query query, List<List<Object>> now) throws RowConflictException {
        List<List<Object>> left = new ArrayList<>(now);
        List<Map<String, Object>> missing = new ArrayList<>();
        for (Map<String, Object> before : query.expected()) {
            List<Object> row = left.stream().filter(r -> keys.stream()
                    .allMatch(k -> same(before.get(k), r.get(query.columns().indexOf(k))))).findFirst().orElse(null);
            if (row == null) {
                missing.add(before);
                continue;
            }
            left.remove(row);
            for (int c = 0; c < query.columns().size(); c++) {
                String column = query.columns().get(c);
                if (!same(before.get(column), row.get(c))) {
                    throw new RowConflictException(Explanation.of(EngineProblem.ROW_CHANGED, keyText(before), column,
                            shown(column, before.get(column)), shown(column, row.get(c))));
                }
            }
        }
        if (!missing.isEmpty() && !left.isEmpty()) {
            // La chiave trova ancora una riga, ma scritta in un altro modo, come «ABC» e «abc».
            throw new RowConflictException(Explanation.of(EngineProblem.ROW_REPLACED, keyText(missing.getFirst())));
        }
    }

    private String keyText(Map<String, Object> row) {
        return String.join(", ", keys.stream().map(k -> k + " = " + shown(k, row.get(k))).toList());
    }

    /** Il valore per il messaggio: corto, e mai quello di una colonna di password. */
    private static String shown(String column, Object value) {
        if (value == null) {
            return "NULL";
        }
        if (TraceMasking.mentionsSecret(column)) {
            return "•••";
        }
        String text = value.toString();
        return text.codePointCount(0, text.length()) <= SHOWN ? text
                : text.substring(0, text.offsetByCodePoints(0, SHOWN)) + "…";
    }

    /** Vero se il valore è rimasto lo stesso, o se da ciò che la griglia ne ha letto non si può dire. */
    static boolean same(Object before, Object now) {
        if (before == null || now == null) {
            return before == now;
        }
        if (before instanceof ValueFormatter.Lob || now instanceof ValueFormatter.Lob) {
            return length(before) == length(now);
        }
        if (before instanceof ValueFormatter.Binary a && now instanceof ValueFormatter.Binary b) {
            int read = Math.min(a.head().length, b.head().length);
            return a.length() == b.length() && Arrays.equals(a.head(), 0, read, b.head(), 0, read);
        }
        if (before instanceof Float a && now instanceof Float b) {
            // Un server può dare meno cifre quando la query non ha parametri.
            return a.equals(b) || Math.abs(a - b) <= Math.abs(a) * 1e-5f;
        }
        if (before instanceof String a && now instanceof String b
                && ValueFormatter.isPreview(a) && ValueFormatter.isPreview(b)) {
            return a.equals(b) && TextFingerprints.same(a, b);
        }
        String a = text(before);
        String b = text(now);
        if (ValueFormatter.isPreview(before) != ValueFormatter.isPreview(now)) {
            int read = ValueFormatter.LOB_PREVIEW;
            return a.length() > read && b.length() > read && a.regionMatches(0, b, 0, read);
        }
        return a.equals(b) || IDENTITY.matcher(a).matches() && IDENTITY.matcher(b).matches();
    }

    private static long length(Object value) {
        return switch (value) {
            case ValueFormatter.Lob l -> l.length();
            case ValueFormatter.Binary b -> b.length();
            default -> value.toString().length();
        };
    }

    /**
     * Dove il tipo è del valore il driver legge una colonna secondo la prima riga del risultato: lo stesso
     * numero può arrivare come numero o come i byte del suo testo.
     */
    private static String text(Object value) {
        return value instanceof ValueFormatter.Binary b && !ValueFormatter.isPreview(b)
                ? new String(b.head(), java.nio.charset.StandardCharsets.UTF_8) : value.toString();
    }
}
