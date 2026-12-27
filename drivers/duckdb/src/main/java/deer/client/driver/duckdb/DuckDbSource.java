package deer.client.driver.duckdb;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Il sorgente di macro e viste: quello di una macro si ricostruisce, perché il catalogo ne dà solo
 * nomi, tipi e corpo; al salvataggio il nome si lega a catalogo e schema dell'oggetto, perché un nome nudo
 * va in quelli attivi e sostituirebbe un omonimo.
 */
final class DuckDbSource {
    private static final String CANDIDATES = "Candidate macros:";

    /** Una delle forme di una macro; il tipo di un parametro è {@code null} se non è dichiarato. */
    record Form(List<String> names, List<String> types, String body) {}

    private DuckDbSource() {}

    // ------------------------------------------------------------ lettura

    /**
     * Le istruzioni che creano la macro: più di una solo se una scalare e una di tabella hanno lo stesso
     * nome e il nodo non dice quale. Un commento se i valori predefiniti non si leggono.
     */
    static List<String> macros(Connection connection, DatabasePlugin plugin, MetaNode node, String owner)
            throws SQLException {
        List<String> out = new ArrayList<>();
        for (String type : List.of("macro", "table_macro")) {
            if (List.of("macro", "table_macro").contains(node.detail()) && !node.detail().equals(type)) {
                continue;
            }
            List<Form> forms = new ArrayList<>();
            String catalog = null;
            String schema = null;
            String name = node.name();
            try (PreparedStatement ps = connection.prepareStatement("SELECT database_name, schema_name, function_name, "
                    + "parameters, parameter_types, macro_definition FROM duckdb_functions() WHERE " + owner
                    + " AND function_name = ? AND NOT internal AND function_type = ?")) {
                ps.setString(1, node.catalog());
                ps.setString(2, node.schema());
                ps.setString(3, node.name());
                ps.setString(4, type);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        catalog = rs.getString(1);
                        schema = rs.getString(2);
                        name = rs.getString(3);
                        forms.add(new Form(strings(rs.getArray(4)), strings(rs.getArray(5)), rs.getString(6)));
                    }
                }
            }
            if (!forms.isEmpty()) {
                MetaNode found = new MetaNode(MetaKind.FUNCTION, name, catalog, schema, null, null, "", false);
                boolean table = type.equals("table_macro");
                out.add(defaults(connection, plugin, found, forms, table)
                        .map(d -> create(plugin, found, forms, d, table))
                        .orElseGet(() -> SqlComment.of(DuckDbNote.MACRO_DEFAULTS, found.qualifiedName())));
            }
        }
        return out;
    }

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        return Collections.unmodifiableList(Arrays.stream((Object[]) array.getArray())
                .map(o -> o == null ? null : o.toString()).toList());
    }

    static String create(DatabasePlugin plugin, MetaNode macro, List<Form> forms, List<List<String>> defaults,
            boolean table) {
        List<String> written = new ArrayList<>();
        for (int f = 0; f < forms.size(); f++) {
            Form form = forms.get(f);
            List<String> parameters = new ArrayList<>();
            for (int i = 0; i < form.names().size(); i++) {
                String type = form.types().get(i);
                String value = defaults.get(f).get(i);
                parameters.add(plugin.quoteIdentifier(form.names().get(i)) + (type == null ? "" : " " + type)
                        + (value == null ? "" : " := " + value));
            }
            written.add("(" + String.join(", ", parameters) + ") AS "
                    + (table ? "TABLE (" + form.body() + ")" : form.body()));
        }
        return "CREATE MACRO " + plugin.quoteIdentifier(macro.schema()) + "." + plugin.quoteIdentifier(macro.name())
                + String.join(",\n", written) + ";";
    }

    /**
     * I valori predefiniti, che nel catalogo non ci sono: li scrive l'errore di una chiamata con un argomento
     * di troppo, che si prepara soltanto. In DuckDB quell'errore annulla la transazione aperta, quindi si
     * prepara su una connessione gemella; ciò che non è confermato da lì non si vede.
     *
     * @return per ogni forma un valore per parametro, {@code null} se non ne ha; vuoto se non si leggono
     */
    private static Optional<List<List<String>>> defaults(Connection connection, DatabasePlugin plugin, MetaNode macro,
            List<Form> forms, boolean table) throws SQLException {
        int most = forms.stream().mapToInt(f -> f.names().size()).max().orElse(0);
        if (most == 0) {
            return Optional.of(forms.stream().map(f -> List.<String>of()).toList());
        }
        String call = "SELECT " + (table ? "* FROM " : "") + plugin.qualified(macro) + "("
                + String.join(", ", Collections.nCopies(most + 1, "NULL")) + ")";
        try (Connection twin = twin(connection)) {
            try {
                twin.prepareStatement(call).close();
                return Optional.empty();
            } catch (SQLException e) {
                return defaults(e.getMessage(), plugin, macro.name(), forms);
            }
        }
    }

    /** {@code DuckDBConnection.duplicate()}: il driver si scarica, quindi si chiama per nome. */
    private static Connection twin(Connection connection) throws SQLException {
        try {
            Connection real = connection.isWrapperFor(Connection.class) ? connection.unwrap(Connection.class)
                    : connection;
            return (Connection) real.getClass().getMethod("duplicate").invoke(real);
        } catch (ReflectiveOperationException e) {
            throw new SQLException(e.getCause() == null ? e : e.getCause());
        }
    }

    /** I valori predefiniti dall'elenco delle forme nell'errore; vuoto se qualcosa non torna con il catalogo. */
    static Optional<List<List<String>>> defaults(String message, DatabasePlugin plugin, String name,
            List<Form> forms) {
        int at = message == null ? -1 : message.indexOf(CANDIDATES);
        if (at < 0) {
            return Optional.empty();
        }
        at += CANDIDATES.length();
        List<List<String>> all = new ArrayList<>();
        for (Form form : forms) {
            while (at < message.length() && Character.isWhitespace(message.charAt(at))) {
                at++;
            }
            // Il nome ha le virgolette solo se servono; quelli dei parametri mai.
            String quoted = plugin.quoteIdentifier(name) + "(";
            String head = message.startsWith(quoted, at) ? quoted : name + "(";
            if (!message.startsWith(head, at)) {
                return Optional.empty();
            }
            at += head.length();
            List<String> values = new ArrayList<>();
            for (int i = 0; i < form.names().size(); i++) {
                String type = form.types().get(i);
                String parameter = (i == 0 ? "" : ", ") + form.names().get(i) + (type == null ? "" : " " + type);
                if (!message.startsWith(parameter, at)) {
                    return Optional.empty();
                }
                at += parameter.length();
                if (message.startsWith(" := ", at)) {
                    int end = valueEnd(message, at + 4);
                    if (end < 0) {
                        return Optional.empty();
                    }
                    values.add(message.substring(at + 4, end));
                    at = end;
                } else {
                    values.add(null);
                }
            }
            if (!message.startsWith(")", at)) {
                return Optional.empty();
            }
            at++;
            all.add(Collections.unmodifiableList(values));
        }
        return Optional.of(all);
    }

    /** Dove finisce un'espressione: alla virgola o alla parentesi che non sono sue; -1 se non finisce. */
    private static int valueEnd(String text, int from) {
        int depth = 0;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'' || c == '"') {
                // Un apice raddoppiato chiude e riapre: non cambia dove finisce.
                i = text.indexOf(c, i + 1);
                if (i < 0) {
                    return -1;
                }
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (depth == 0 && (c == ',' || c == ')')) {
                return i;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            }
        }
        return -1;
    }

    // -------------------------------------------------------- salvataggio

    /**
     * Il testo con catalogo e schema dell'oggetto davanti al nome; il resto non si tocca.
     *
     * @throws ExplainedArgumentException se l'intestazione non si legge o nomina un altro oggetto
     */
    static String bind(DatabasePlugin plugin, MetaNode node, String source) {
        String text = source == null ? "" : source;
        List<Token> tokens = new SqlLexer(SqlFlavor.POSTGRESQL).tokenize(text).stream().filter(Token::significant)
                .limit(16).toList();
        boolean view = node.kind() == MetaKind.VIEW;
        int i = 0;
        boolean read = is(tokens, i++, "CREATE");
        if (is(tokens, i, "OR")) {
            read &= is(tokens, i + 1, "REPLACE");
            i += 2;
        }
        if (view && is(tokens, i, "RECURSIVE")) {
            i++;
        }
        read &= view ? is(tokens, i, "VIEW") : is(tokens, i, "MACRO") || is(tokens, i, "FUNCTION");
        i++;
        // «IF NOT EXISTS» non sostituisce niente: si ferma sul nome.
        List<String> names = new ArrayList<>();
        int first = i;
        while (read && names.size() < 3 && isName(tokens, i)) {
            names.add(DuckDbPlugin.unquote(tokens.get(i).text()));
            i++;
            if (!is(tokens, i, ".")) {
                break;
            }
            i++;
        }
        boolean ended = !names.isEmpty() && !is(tokens, i, ".") && !is(tokens, i - 1, ".")
                && (view ? is(tokens, i, "AS") || is(tokens, i, "(") : is(tokens, i, "("));
        if (!read || !ended) {
            throw refuse(DuckDbProblem.SOURCE_UNREADABLE, view ? "VIEW" : "MACRO");
        }
        List<String> target = new ArrayList<>();
        if (node.schema() != null && !node.schema().isEmpty()) {
            if (node.catalog() != null && !node.catalog().isEmpty()) {
                target.add(node.catalog());
            }
            target.add(node.schema());
        }
        List<String> owner = names.subList(0, names.size() - 1);
        List<String> expected = target.subList(Math.max(0, target.size() - owner.size()), target.size());
        if (!same(String.join(".", owner), String.join(".", expected))) {
            throw refuse(DuckDbProblem.SOURCE_OTHER_SCHEMA, String.join(".", owner), String.join(".", target));
        }
        if (!same(names.getLast(), node.name())) {
            throw refuse(DuckDbProblem.SOURCE_OTHER_NAME, names.getLast(), node.name());
        }
        String prefix = String.join("", target.stream().map(n -> plugin.quoteIdentifier(n) + ".").toList());
        // Si riscrive solo ciò che sta davanti al nome.
        return text.substring(0, tokens.get(first).start()) + prefix + text.substring(tokens.get(i - 1).start());
    }

    /** DuckDB non guarda le maiuscole, nemmeno tra virgolette. */
    private static boolean same(String a, String b) {
        return a.equalsIgnoreCase(b);
    }

    private static boolean is(List<Token> tokens, int i, String text) {
        return i >= 0 && i < tokens.size() && tokens.get(i).text().equalsIgnoreCase(text);
    }

    private static boolean isName(List<Token> tokens, int i) {
        return i < tokens.size() && switch (tokens.get(i).type()) {
            case IDENTIFIER, QUOTED_IDENTIFIER, KEYWORD -> true;
            default -> false;
        };
    }

    private static ExplainedArgumentException refuse(DuckDbProblem problem, Object... args) {
        return new ExplainedArgumentException(Explanation.of(problem, args));
    }
}
