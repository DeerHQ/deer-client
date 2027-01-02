package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.SqlWrites;
import deer.client.sql.StatementKind;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I test delle routine: preparazione, chiamata, verifiche e pulizia nella
 * stessa transazione, che alla fine si annulla sempre. Nella chiamata
 * {@code :out_nome} è un valore in uscita e {@code :cursor_nome} un cursore
 * in uscita; {@code ${nome}} è una variabile del caso.
 */
public final class RoutineTests {
    /** Come si scrive un NULL fra i valori attesi. */
    public static final String NULL = "(null)";

    private static final int MAX_ROWS = 1000;
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Za-z0-9_]+)}");
    /** Stringhe, nomi citati e commenti si saltano; il resto sono i segnaposto. */
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "'(?:[^']|'')*'|\"[^\"]*\"|--[^\\n]*|/\\*.*?\\*/|:((?:out|cursor)_[A-Za-z0-9_]+)", Pattern.DOTALL);

    private RoutineTests() {}

    /**
     * Che cosa si verifica: il valore di una colonna della prima riga, le
     * righe di un risultato, le righe lette da una query (il contenuto di una
     * tabella) o l'errore atteso.
     */
    public enum CheckKind { VALUE, ROWS, TABLE, ERROR }

    /**
     * @param kind il tipo
     * @param target VALUE: {@code colonna} o {@code risultato.colonna}; ROWS: il numero del risultato;
     *        TABLE: la query; ERROR: vuoto
     * @param expected il valore; le righe una per riga, celle separate da tabulazione; per ERROR un
     *        pezzo del messaggio o lo SQLSTATE
     */
    public record Check(CheckKind kind, String target, String expected) {}

    /**
     * Un caso di prova.
     *
     * @param signature la firma della routine quando il caso è stato creato; vuota se non controllata
     * @param variables i valori delle variabili non riservate
     * @param secrets i nomi delle variabili riservate: il valore non si salva mai
     */
    public record Case(String name, String routine, String signature, String setup, String call, String cleanup,
            Map<String, String> variables, List<String> secrets, List<Check> checks) {
        public Case {
            name = text(name);
            routine = text(routine);
            signature = text(signature);
            setup = text(setup);
            call = text(call);
            cleanup = text(cleanup);
            variables = variables == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
            secrets = secrets == null ? List.of() : List.copyOf(secrets);
            checks = checks == null ? List.of() : List.copyOf(checks);
        }

        private static String text(String s) {
            return s == null ? "" : s;
        }
    }

    public enum Status { PASSED, FAILED, OUTDATED, ERROR, REFUSED }

    /** Perché un caso non si esegue. */
    public enum Refusal { READ_ONLY, PRODUCTION, TRANSACTION, SCHEMA, NOT_A_QUERY, NO_CALL, MISSING_VARIABLE,
        OPEN_TRANSACTION, PROTECTED }

    /** Un risultato della chiamata. */
    public record Table(List<String> columns, List<List<String>> rows) {}

    /** Una verifica non riuscita, con atteso e ottenuto. */
    public record Failure(Check check, String expected, String actual) {}

    /**
     * L'esito di un caso, con i valori riservati già coperti.
     *
     * @param refusal perché è stato rifiutato, o {@code null}
     * @param detail la variabile, l'istruzione o il messaggio d'errore
     * @param committed vero se la routine ha confermato la transazione: l'annullamento non è completo
     */
    public record Result(String name, Status status, Refusal refusal, String detail, List<Failure> failures,
            List<Table> tables, boolean committed) {}

    /** Sostituisce le variabili; un nome senza valore resta com'è. */
    static String replace(String text, Map<String, String> values) {
        Matcher m = VARIABLE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(values.getOrDefault(m.group(1), m.group())));
        }
        return m.appendTail(out).toString();
    }

    /** Copre i valori riservati. */
    public static String mask(String text, Case test, Map<String, String> values) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (String name : test.secrets()) {
            String value = values.getOrDefault(name, "");
            if (!value.isEmpty()) {
                out = out.replace(value, "***");
            }
        }
        return out;
    }

    /** Le righe come testo, per confrontarle e per salvarle come attese. */
    public static String text(List<List<String>> rows) {
        return String.join("\n", rows.stream().map(r -> String.join("\t", r)).toList());
    }

    private static Map<String, String> values(Case test, Map<String, String> secrets) {
        Map<String, String> all = new LinkedHashMap<>(test.variables());
        test.secrets().forEach(all::remove);
        all.putAll(secrets);
        return all;
    }

    private static List<String> script(DatabasePlugin plugin, String text) {
        return new SqlScriptSplitter(plugin.flavor()).split(text).stream().map(SqlStatement::text).toList();
    }

    /** Le istruzioni che il caso eseguirebbe, per le protezioni di chi lo lancia. */
    public static List<String> statements(DatabasePlugin plugin, Case test, Map<String, String> secrets) {
        Map<String, String> values = values(test, secrets);
        List<String> all = new ArrayList<>(script(plugin, replace(test.setup(), values)));
        all.add(replace(test.call(), values));
        all.addAll(script(plugin, replace(test.cleanup(), values)));
        return all;
    }

    private static Result refused(Case test, Refusal why, String detail) {
        return new Result(test.name(), Status.REFUSED, why, detail, List.of(), List.of(), false);
    }

    /**
     * Perché il caso non si può eseguire, se non si può. In produzione serve una scelta esplicita.
     */
    public static Optional<Result> refusal(DatabasePlugin plugin, ConnectionProfile profile, Case test,
            Map<String, String> secrets, boolean allowProduction) {
        if (deer.client.core.ReadOnlyMode.isOn() || profile.readOnly()) {
            return Optional.of(refused(test, Refusal.READ_ONLY, profile.name()));
        }
        if (profile.environment() == Environment.PROD && !allowProduction) {
            return Optional.of(refused(test, Refusal.PRODUCTION, profile.name()));
        }
        if (test.call().isBlank()) {
            return Optional.of(refused(test, Refusal.NO_CALL, ""));
        }
        Map<String, String> values = values(test, secrets);
        List<String> all = statements(plugin, test, secrets);
        List<String> texts = new ArrayList<>(all);
        for (Check check : test.checks()) {
            texts.add(replace(check.expected() == null ? "" : check.expected(), values));
            if (check.kind() == CheckKind.TABLE) {
                String query = replace(check.target(), values);
                texts.add(query);
                if (SqlClassifier.classify(query, plugin.flavor()) != StatementKind.QUERY
                        || SqlWrites.writes(query, plugin.flavor()) || script(plugin, query).size() != 1) {
                    return Optional.of(refused(test, Refusal.NOT_A_QUERY, mask(query, test, values)));
                }
            }
        }
        for (String s : texts) {
            Matcher m = VARIABLE.matcher(s);
            if (m.find()) {
                return Optional.of(refused(test, Refusal.MISSING_VARIABLE, m.group(1)));
            }
        }
        for (String sql : all) {
            if (SqlClassifier.classify(sql, plugin.flavor()) == StatementKind.TRANSACTION) {
                return Optional.of(refused(test, Refusal.TRANSACTION, DataChange.firstWord(sql)));
            }
            if (DataChange.changesSchema(sql) && !plugin.transactionalDdl()) {
                return Optional.of(refused(test, Refusal.SCHEMA, DataChange.firstWord(sql)));
            }
        }
        return Optional.empty();
    }

    /**
     * La firma della routine dal catalogo: nomi, tipi e direzioni dei parametri di ogni versione.
     * Vuota se la routine non si trova.
     *
     * @param name {@code routine}, {@code schema.routine} o {@code schema.package.routine}
     */
    public static CompletableFuture<String> signature(DatabaseSession session, String name) {
        return session.onConnection(c -> signature(c, name));
    }

    private static String signature(Connection c, String name) throws SQLException {
        DatabaseMetaData md = c.getMetaData();
        String[] parts = name.strip().split("\\.");
        boolean quoted = false;
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.length() > 1 && "\"`[".indexOf(p.charAt(0)) >= 0) {
                parts[i] = p.substring(1, p.length() - 1);
                quoted = true;
            }
        }
        // Prima come è scritto (il catalogo dà i nomi veri), poi con le maiuscole che usa il motore.
        String found = lookup(c, md, parts);
        if (found.isEmpty() && !quoted) {
            for (int i = 0; i < parts.length; i++) {
                if (md.storesUpperCaseIdentifiers()) {
                    parts[i] = parts[i].toUpperCase(Locale.ROOT);
                } else if (md.storesLowerCaseIdentifiers()) {
                    parts[i] = parts[i].toLowerCase(Locale.ROOT);
                }
            }
            found = lookup(c, md, parts);
        }
        return found;
    }

    private static String lookup(Connection c, DatabaseMetaData md, String[] parts) throws SQLException {
        String routine = parts[parts.length - 1];
        if (parts.length >= 3) {
            // Nei package il catalogo JDBC è il nome del package.
            return signature(md, parts[parts.length - 2], parts[parts.length - 3], routine);
        }
        if (parts.length == 2) {
            String found = signature(md, null, parts[0], routine);
            return found.isEmpty() ? signature(md, parts[0], null, routine) : found;
        }
        return signature(md, c.getCatalog(), c.getSchema(), routine);
    }

    private static String signature(DatabaseMetaData md, String catalog, String schema, String routine)
            throws SQLException {
        String escape = md.getSearchStringEscape();
        String pattern = escape(routine, escape);
        String schemaPattern = schema == null ? null : escape(schema, escape);
        boolean exists = false;
        try (ResultSet rs = md.getProcedures(catalog, schemaPattern, pattern)) {
            exists = rs.next();
        }
        try (ResultSet rs = md.getFunctions(catalog, schemaPattern, pattern)) {
            exists |= rs.next();
        } catch (SQLException e) {
            if (!exists) {
                throw e;
            }
        }
        if (!exists) {
            return "";
        }
        java.util.TreeSet<String> columns = new java.util.TreeSet<>();
        try (ResultSet rs = md.getProcedureColumns(catalog, schemaPattern, pattern, "%")) {
            read(rs, columns);
        }
        try (ResultSet rs = md.getFunctionColumns(catalog, schemaPattern, pattern, "%")) {
            read(rs, columns);
        } catch (SQLException e) {
            if (columns.isEmpty()) {
                throw e;
            }
        }
        return "(" + String.join(", ", columns) + ")";
    }

    private static void read(ResultSet rs, java.util.Set<String> columns) throws SQLException {
        while (rs.next()) {
            // SPECIFIC_NAME distingue le versioni ma cambia con la ricompilazione: non entra nella firma.
            columns.add(rs.getInt("ORDINAL_POSITION") + " " + rs.getString("COLUMN_NAME") + " "
                    + rs.getString("TYPE_NAME"));
        }
    }

    private static String escape(String name, String escape) {
        if (escape == null || escape.isEmpty()) {
            return name;
        }
        return name.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
    }

    /**
     * Esegue un caso e annulla.
     *
     * @param secrets i valori delle variabili riservate
     */
    public static CompletableFuture<Result> run(DatabaseSession session, Case test, Map<String, String> secrets,
            boolean allowProduction) {
        DatabasePlugin plugin = session.plugin();
        Optional<Result> refused = refusal(plugin, session.profile(), test, secrets, allowProduction);
        if (refused.isPresent()) {
            return CompletableFuture.completedFuture(refused.get());
        }
        Map<String, String> values = values(test, secrets);
        return session.onConnection(c -> {
            if (!c.getAutoCommit()) {
                return refused(test, Refusal.OPEN_TRANSACTION, "");
            }
            try {
                if (!test.signature().isEmpty() && !test.signature().equals(signature(c, test.routine()))) {
                    return new Result(test.name(), Status.OUTDATED, null, test.routine(), List.of(), List.of(), false);
                }
                return execute(session, c, test, values);
            } catch (SQLException e) {
                return new Result(test.name(), Status.ERROR, null, mask(e.getMessage(), test, values), List.of(),
                        List.of(), false);
            }
        });
    }

    /** Un lavoro di sola lettura, o che annulla da sé, sulla connessione della sessione. */
    public interface Work<T> {
        T apply(Connection c) throws SQLException;
    }

    public static <T> CompletableFuture<T> on(DatabaseSession session, Work<T> work) {
        return session.onConnection(work::apply);
    }

    /** Chi misura la chiamata di un caso: riceve la connessione e il modo di eseguirla. */
    public interface Measure<T> {
        T measure(Connection c, deer.client.db.RoutineProfiler.Body call) throws SQLException;
    }

    /**
     * Prepara i dati del caso, ne fa misurare la chiamata e annulla tutto. Valgono gli stessi rifiuti dei test.
     */
    public static <T> CompletableFuture<T> measure(DatabaseSession session, Case test, Map<String, String> secrets,
            boolean allowProduction, Measure<T> work) {
        DatabasePlugin plugin = session.plugin();
        Optional<Result> refused = refusal(plugin, session.profile(), test, secrets, allowProduction);
        if (refused.isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    refused.get().refusal() + " " + refused.get().detail()));
        }
        Map<String, String> values = values(test, secrets);
        return session.onConnection(c -> {
            if (!c.getAutoCommit()) {
                throw new SQLException(Refusal.OPEN_TRANSACTION.name());
            }
            c.setAutoCommit(false);
            try {
                for (String sql : script(plugin, replace(test.setup(), values))) {
                    statement(session, c, sql);
                }
                return work.measure(c, () -> call(session, c, replace(test.call(), values), new ArrayList<>()));
            } catch (SQLException e) {
                throw new SQLException(mask(e.getMessage(), test, values), e.getSQLState(), e.getErrorCode());
            } finally {
                try {
                    c.rollback();
                    for (String sql : script(plugin, replace(test.cleanup(), values))) {
                        statement(session, c, sql);
                    }
                    c.commit();
                } finally {
                    session.realignTransaction();
                    c.setAutoCommit(true);
                }
            }
        });
    }

    private static Result execute(DatabaseSession session, Connection c, Case test, Map<String, String> values)
            throws SQLException {
        DatabasePlugin plugin = session.plugin();
        c.setAutoCommit(false);
        List<Failure> failures = new ArrayList<>();
        List<Table> tables = new ArrayList<>();
        String problem = null;
        boolean committed = false;
        try {
            Savepoint start = savepoint(c);
            try {
                for (String sql : script(plugin, replace(test.setup(), values))) {
                    statement(session, c, sql);
                }
                Savepoint before = savepoint(c);
                SQLException error = null;
                try {
                    call(session, c, replace(test.call(), values), tables);
                } catch (SQLException e) {
                    error = e;
                    if (before != null) {
                        // Su alcuni motori dopo un errore la transazione si riusa solo tornando indietro.
                        c.rollback(before);
                    }
                }
                Optional<Check> wanted = test.checks().stream().filter(k -> k.kind() == CheckKind.ERROR).findFirst();
                if (error != null && wanted.isEmpty()) {
                    problem = error.getMessage();
                } else {
                    try {
                        for (Check check : test.checks()) {
                            verify(session, c, check, values, tables, error).ifPresent(failures::add);
                        }
                    } catch (SQLException e) {
                        // Non si esce: sotto va ancora controllato se la transazione è stata chiusa.
                        problem = e.getMessage();
                    }
                }
                // Se il savepoint è sparito dopo una chiamata riuscita, qualcuno ha chiuso la transazione.
                if (start != null) {
                    try {
                        c.rollback(start);
                    } catch (SQLException e) {
                        committed = error == null;
                    }
                }
            } catch (SQLException e) {
                problem = e.getMessage();
            } finally {
                if (!committed) {
                    c.rollback();
                }
                // Ciò che l'annullamento non può togliere lo toglie la pulizia del caso.
                for (String sql : script(plugin, replace(test.cleanup(), values))) {
                    try {
                        statement(session, c, sql);
                    } catch (SQLException e) {
                        problem = problem == null ? e.getMessage() : problem;
                        break;
                    }
                }
                if (committed) {
                    c.commit();
                } else {
                    c.rollback();
                }
            }
        } finally {
            session.realignTransaction();
            try {
                c.rollback();
            } finally {
                c.setAutoCommit(true);
            }
        }
        Status status = problem != null ? Status.ERROR : failures.isEmpty() ? Status.PASSED : Status.FAILED;
        return new Result(test.name(), status, null, mask(problem, test, values),
                failures.stream().map(f -> new Failure(f.check(), mask(f.expected(), test, values),
                        mask(f.actual(), test, values))).toList(),
                tables.stream().map(t -> new Table(t.columns(), t.rows().stream()
                        .map(r -> r.stream().map(v -> mask(v, test, values)).toList()).toList())).toList(),
                committed);
    }

    private static Savepoint savepoint(Connection c) {
        try {
            return c.setSavepoint();
        } catch (SQLException e) {
            return null;
        }
    }

    private static void statement(DatabaseSession session, Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            session.running(st);
            st.execute(session.plugin().serverText(sql));
        } finally {
            session.running(null);
        }
    }

    private static void call(DatabaseSession session, Connection c, String sql, List<Table> tables)
            throws SQLException {
        List<String> outs = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(sql);
        StringBuilder text = new StringBuilder();
        while (m.find()) {
            if (m.group(1) != null) {
                outs.add(m.group(1));
                m.appendReplacement(text, "?");
            } else {
                m.appendReplacement(text, Matcher.quoteReplacement(m.group()));
            }
        }
        m.appendTail(text);
        if (outs.isEmpty()) {
            try (Statement st = c.createStatement()) {
                session.running(st);
                results(st, st.execute(session.plugin().serverText(sql)), tables);
            } finally {
                session.running(null);
            }
            return;
        }
        try (CallableStatement st = c.prepareCall(text.toString())) {
            session.running(st);
            for (int i = 0; i < outs.size(); i++) {
                st.registerOutParameter(i + 1, outs.get(i).startsWith("cursor_") ? Types.REF_CURSOR : Types.VARCHAR);
            }
            results(st, ((PreparedStatement) st).execute(), tables);
            List<String> names = new ArrayList<>();
            List<String> row = new ArrayList<>();
            List<Table> cursors = new ArrayList<>();
            for (int i = 0; i < outs.size(); i++) {
                if (outs.get(i).startsWith("cursor_")) {
                    try (ResultSet rs = st.getObject(i + 1, ResultSet.class)) {
                        cursors.add(table(rs));
                    }
                } else {
                    names.add(outs.get(i).substring("out_".length()));
                    String value = st.getString(i + 1);
                    row.add(value == null ? NULL : value);
                }
            }
            if (!names.isEmpty()) {
                tables.add(new Table(names, List.of(row)));
            }
            tables.addAll(cursors);
        } finally {
            session.running(null);
        }
    }

    private static void results(Statement st, boolean rows, List<Table> tables) throws SQLException {
        boolean more = rows;
        for (int i = 0; i < 100; i++) {
            if (more) {
                try (ResultSet rs = st.getResultSet()) {
                    tables.add(table(rs));
                }
            } else if (st.getUpdateCount() == -1) {
                return;
            }
            more = st.getMoreResults();
        }
    }

    private static Table table(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            columns.add(md.getColumnLabel(i));
        }
        List<List<String>> rows = new ArrayList<>();
        while (rows.size() < MAX_ROWS && rs.next()) {
            List<String> row = new ArrayList<>(columns.size());
            for (int i = 1; i <= columns.size(); i++) {
                String value = rs.getString(i);
                row.add(value == null ? NULL : value);
            }
            rows.add(row);
        }
        return new Table(columns, rows);
    }

    private static Optional<Failure> verify(DatabaseSession session, Connection c, Check check,
            Map<String, String> values, List<Table> tables, SQLException error) throws SQLException {
        String expected = replace(check.expected() == null ? "" : check.expected(), values);
        String actual;
        switch (check.kind()) {
            case ERROR -> {
                actual = error == null ? "" : error.getSQLState() + " " + error.getMessage();
                boolean found = error != null
                        && actual.toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT));
                return found ? Optional.empty() : Optional.of(new Failure(check, expected, actual));
            }
            case VALUE -> actual = value(tables, check.target());
            case ROWS -> {
                int index = number(check.target());
                actual = index >= 1 && index <= tables.size() ? text(tables.get(index - 1).rows()) : null;
            }
            case TABLE -> {
                try (Statement st = c.createStatement()) {
                    session.running(st);
                    try (ResultSet rs = st.executeQuery(session.plugin()
                            .serverText(replace(check.target(), values)))) {
                        actual = text(table(rs).rows());
                    }
                } finally {
                    session.running(null);
                }
            }
            default -> throw new IllegalStateException(check.kind().name());
        }
        return expected.equals(actual) ? Optional.empty() : Optional.of(new Failure(check, expected, actual));
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** {@code colonna} o {@code risultato.colonna}, nella prima riga; {@code null} se non c'è. */
    private static String value(List<Table> tables, String target) {
        int index = 1;
        String column = target;
        Matcher m = Pattern.compile("(\\d+)\\.(.*)").matcher(target);
        if (m.matches()) {
            index = Integer.parseInt(m.group(1));
            column = m.group(2);
        }
        if (index < 1 || index > tables.size() || tables.get(index - 1).rows().isEmpty()) {
            return null;
        }
        Table table = tables.get(index - 1);
        for (int i = 0; i < table.columns().size(); i++) {
            if (table.columns().get(i).equalsIgnoreCase(column)) {
                return table.rows().getFirst().get(i);
            }
        }
        return null;
    }
}
