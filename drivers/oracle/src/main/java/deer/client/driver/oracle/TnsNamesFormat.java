package deer.client.driver.oracle;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Il file {@code tnsnames.ora} di Oracle Net: voci
 * {@code ALIAS[, ALTRO] = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = h)(PORT = 1521))
 * (CONNECT_DATA = (SERVICE_NAME = s)))}, con commenti {@code #}. Di ogni voce
 * si prende il primo indirizzo TCP (o TCPS), anche dentro
 * {@code DESCRIPTION_LIST} e {@code ADDRESS_LIST}; il database è il
 * {@code SERVICE_NAME} o, se manca, il {@code SID}, che si segna con la
 * proprietà {@code deer.oracle.sid=true} come fa la finestra di connessione.
 * Una voce malformata si salta e lo si dice nelle note della prima voce
 * importata; un file senza voci valide dà {@link IOException}.
 */
final class TnsNamesFormat implements ConnectionFileFormat {
    /** Oltre questa dimensione il file non è un tnsnames.ora. */
    static final int MAX_CONTENT = 8 * 1024 * 1024;
    /** Le parentesi di una voce vera non vanno oltre qualche livello. */
    static final int MAX_DEPTH = 32;
    private static final Pattern ALIAS = Pattern.compile("[\\p{L}\\p{M}0-9_.$\\-]+");
    private static final Pattern NAMES = Pattern.compile(ALIAS.pattern() + "(?:\\s*,\\s*" + ALIAS.pattern() + ")*");

    @Override
    public String id() {
        return "tnsnames";
    }

    @Override
    public String displayName() {
        return "Oracle Net (tnsnames.ora)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("tnsnames.ora", "*.ora");
    }

    /**
     * {@code $TNS_ADMIN/tnsnames.ora} se la variabile è impostata, altrimenti
     * {@code $ORACLE_HOME/network/admin/tnsnames.ora}; senza nessuna delle due
     * la posizione non si può sapere dalla sola cartella dell'utente, e il
     * risultato è vuoto.
     */
    @Override
    public Optional<Path> defaultLocation(Path home) {
        return defaultLocation(System::getenv);
    }

    static Optional<Path> defaultLocation(UnaryOperator<String> env) {
        String tnsAdmin = env.apply("TNS_ADMIN");
        if (tnsAdmin != null && !tnsAdmin.isBlank()) {
            return Optional.of(Path.of(tnsAdmin.strip()).resolve("tnsnames.ora"));
        }
        String oracleHome = env.apply("ORACLE_HOME");
        if (oracleHome != null && !oracleHome.isBlank()) {
            return Optional.of(Path.of(oracleHome.strip()).resolve("network").resolve("admin")
                    .resolve("tnsnames.ora"));
        }
        return Optional.empty();
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        if (content.length() > MAX_CONTENT) {
            throw new ExplainedIOException(Explanation.of(TnsProblem.TOO_LARGE));
        }
        if (content.indexOf('\0') >= 0) {
            throw new ExplainedIOException(Explanation.of(TnsProblem.BINARY));
        }
        Parser parser = new Parser(stripComments(content));
        List<ImportedConnection> out = new ArrayList<>();
        List<Explanation> skipped = new ArrayList<>();
        while (parser.skipBlank()) {
            int start = parser.pos;
            try {
                Entry entry = parser.entry();
                if (entry == null) {
                    continue;
                }
                out.add(connection(entry));
            } catch (Malformed e) {
                skipped.add(skippedEntry(parser.text, start, e.reason));
                parser.recover(start);
            }
        }
        if (out.isEmpty() && !skipped.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(TnsProblem.NO_VALID_ENTRY, skipped.getFirst()));
        }
        return withNotes(out, skipped);
    }

    /** Toglie i commenti da un {@code #} non protetto a fine riga e decodifica i cancelletti protetti. */
    static String stripComments(String content) {
        StringBuilder sb = new StringBuilder(content.length());
        boolean comment = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n' || c == '\r') {
                comment = false;
                sb.append(c);
            } else if (comment) {
                continue;
            } else if (c != '#') {
                sb.append(c);
            } else {
                int start = i;
                while (start > 0 && content.charAt(start - 1) == '\\') {
                    start--;
                }
                int backslashes = i - start;
                if (backslashes == 0) {
                    comment = true;
                } else {
                    // Davanti al cancelletto Oracle Net conserva una barra per ogni coppia.
                    sb.setLength(sb.length() - (backslashes + 1) / 2);
                    sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    /**
     * La nota di una voce saltata, con il suo nome solo se è un nome seguito da {@code =}: di un file che
     * non è un tnsnames.ora non si ripete il testo, che può contenere una password, ma la riga.
     */
    private static Explanation skippedEntry(String text, int start, Explanation reason) {
        int end = start;
        while (end < text.length() && end - start < 40 && text.charAt(end) != '=' && text.charAt(end) != '\n'
                && text.charAt(end) != '(') {
            end++;
        }
        String name = text.substring(start, end).strip();
        if (end < text.length() && text.charAt(end) == '=' && NAMES.matcher(name).matches()) {
            return Explanation.of(TnsProblem.ENTRY_SKIPPED, name, reason);
        }
        long line = text.substring(0, start).chars().filter(c -> c == '\n').count() + 1;
        return Explanation.of(TnsProblem.ENTRY_AT_LINE_SKIPPED, line, reason);
    }

    private static ImportedConnection connection(Entry entry) throws Malformed {
        Node description = entry.value.find("DESCRIPTION");
        Node root = description != null ? description : entry.value;
        List<Node> addresses = new ArrayList<>();
        root.collect("ADDRESS", addresses);
        // Con DESCRIPTION_LIST si usa la prima DESCRIPTION; le altre contano solo per la nota.
        List<Node> all = new ArrayList<>();
        entry.value.collect("ADDRESS", all);
        Node address = null;
        for (Node a : addresses) {
            String protocol = a.childValue("PROTOCOL").toUpperCase(Locale.ROOT);
            if (protocol.equals("TCP") || protocol.equals("TCPS")) {
                address = a;
                break;
            }
        }
        if (address == null) {
            throw new Malformed(TnsProblem.NO_TCP_ADDRESS);
        }
        List<Explanation> notes = new ArrayList<>();
        if (entry.aliases.size() > 1) {
            notes.add(Explanation.of(TnsProblem.OTHER_NAMES,
                    String.join(", ", entry.aliases.subList(1, entry.aliases.size()))));
        }
        if (all.size() > 1) {
            notes.add(Explanation.of(TnsProblem.SEVERAL_ADDRESSES, all.size()));
        }
        String host = address.childValue("HOST");
        if (host.isEmpty()) {
            throw new Malformed(TnsProblem.NO_HOST);
        }
        int port = 0;
        String portText = address.childValue("PORT");
        if (!portText.isEmpty()) {
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException e) {
                port = -1;
            }
            if (port < 1 || port > 65_535) {
                throw new Malformed(TnsProblem.BAD_PORT, shorten(portText));
            }
        }
        if (address.childValue("PROTOCOL").equalsIgnoreCase("TCPS")) {
            notes.add(Explanation.of(TnsProblem.TCPS));
        }
        Node connectData = root.find("CONNECT_DATA");
        String service = connectData == null ? "" : connectData.childValue("SERVICE_NAME");
        String sid = connectData == null ? "" : connectData.childValue("SID");
        Map<String, String> properties = Map.of();
        String database;
        if (!service.isEmpty()) {
            database = service;
        } else if (!sid.isEmpty()) {
            database = sid;
            properties = Map.of(OraclePlugin.SID_PROPERTY, "true");
        } else {
            throw new Malformed(TnsProblem.NO_SERVICE);
        }
        return new ImportedConnection(entry.aliases.getFirst(), "oracle", "oracle", host, port, database, "", "",
                properties, "", null, notes, null);
    }

    /** Le voci saltate si dicono nelle note della prima voce importata. */
    private static List<ImportedConnection> withNotes(List<ImportedConnection> list, List<Explanation> notes) {
        if (notes.isEmpty() || list.isEmpty()) {
            return List.copyOf(list);
        }
        List<ImportedConnection> out = new ArrayList<>(list);
        ImportedConnection first = out.getFirst();
        List<Explanation> all = new ArrayList<>(first.notes());
        all.addAll(notes);
        out.set(0, new ImportedConnection(first.name(), first.pluginId(), first.driverHint(), first.host(),
                first.port(), first.database(), first.user(), first.url(), first.properties(), first.folder(),
                first.ssh(), all, first.password()));
        return List.copyOf(out);
    }

    private static String shorten(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }

    /** Un errore di forma in una voce: la voce si salta. */
    static final class Malformed extends Exception {
        private static final long serialVersionUID = 1L;

        private final transient Explanation reason;

        Malformed(TnsProblem problem, Object... args) {
            super(problem.italian(), null, false, false);
            this.reason = Explanation.of(problem, args);
        }
    }

    /** Una voce: i nomi prima di {@code =} e l'albero tra parentesi. */
    record Entry(List<String> aliases, Node value) {}

    /** {@code (NOME = valore)} o {@code (NOME = (figlio)(figlio))}. */
    record Node(String name, String value, List<Node> children) {
        /** Il primo nodo con quel nome, questo compreso, in profondità. */
        Node find(String wanted) {
            if (name.equals(wanted)) {
                return this;
            }
            for (Node c : children) {
                Node f = c.find(wanted);
                if (f != null) {
                    return f;
                }
            }
            return null;
        }

        void collect(String wanted, List<Node> out) {
            if (name.equals(wanted)) {
                out.add(this);
                return;
            }
            for (Node c : children) {
                c.collect(wanted, out);
            }
        }

        /** Il valore del primo figlio diretto con quel nome, vuoto se non c'è. */
        String childValue(String wanted) {
            for (Node c : children) {
                if (c.name.equals(wanted)) {
                    return c.value;
                }
            }
            return "";
        }
    }

    /** Un lettore a discesa ricorsiva, che non va mai oltre la fine del testo. */
    static final class Parser {
        final String text;
        int pos;

        Parser(String text) {
            this.text = text;
        }

        /** Salta gli spazi; falso a fine testo. */
        boolean skipBlank() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
            return pos < text.length();
        }

        /**
         * Una voce dalla posizione corrente. {@code null} per una voce che non
         * è una connessione ({@code IFILE = ...}), già saltata.
         */
        Entry entry() throws Malformed {
            int eq = pos;
            while (eq < text.length() && text.charAt(eq) != '=') {
                char c = text.charAt(eq);
                if (c == '(' || c == ')') {
                    throw new Malformed(TnsProblem.PAREN_BEFORE_EQUALS);
                }
                eq++;
            }
            if (eq >= text.length()) {
                throw new Malformed(TnsProblem.NO_EQUALS);
            }
            List<String> aliases = new ArrayList<>();
            for (String a : text.substring(pos, eq).split(",")) {
                String alias = a.strip();
                if (!ALIAS.matcher(alias).matches()) {
                    throw new Malformed(TnsProblem.BAD_NAME);
                }
                aliases.add(alias);
            }
            pos = eq + 1;
            skipBlank();
            if (pos >= text.length() || text.charAt(pos) != '(') {
                // IFILE = percorso, o un valore semplice: non è una connessione.
                int end = text.indexOf('\n', pos);
                pos = end < 0 ? text.length() : end + 1;
                if (aliases.getFirst().equalsIgnoreCase("IFILE")) {
                    throw new Malformed(TnsProblem.IFILE);
                }
                throw new Malformed(TnsProblem.NOT_PARENTHESIZED);
            }
            Node value = node(0);
            return new Entry(List.copyOf(aliases), value);
        }

        /** Un nodo tra parentesi, dalla {@code (} corrente. */
        Node node(int depth) throws Malformed {
            if (depth > MAX_DEPTH) {
                throw new Malformed(TnsProblem.TOO_DEEP);
            }
            pos++; // (
            int eq = pos;
            while (eq < text.length() && text.charAt(eq) != '=' && text.charAt(eq) != '(' && text.charAt(eq) != ')') {
                eq++;
            }
            if (eq >= text.length() || text.charAt(eq) != '=') {
                throw new Malformed(TnsProblem.NO_EQUALS_AFTER_PAREN);
            }
            String name = text.substring(pos, eq).strip().toUpperCase(Locale.ROOT);
            if (name.isEmpty()) {
                throw new Malformed(TnsProblem.NO_PARAMETER_NAME);
            }
            pos = eq + 1;
            skipBlank();
            if (pos >= text.length()) {
                throw new Malformed(TnsProblem.UNCLOSED);
            }
            List<Node> children = new ArrayList<>();
            String value = "";
            if (text.charAt(pos) == '(') {
                while (true) {
                    if (!skipBlank()) {
                        throw new Malformed(TnsProblem.UNCLOSED);
                    }
                    char c = text.charAt(pos);
                    if (c == ')') {
                        pos++;
                        break;
                    }
                    if (c != '(') {
                        throw new Malformed(TnsProblem.UNEXPECTED_TEXT, name);
                    }
                    children.add(node(depth + 1));
                }
            } else {
                value = value();
            }
            return new Node(name, value, List.copyOf(children));
        }

        /** Un valore fino alla {@code )}, anche tra virgolette. */
        private String value() throws Malformed {
            StringBuilder sb = new StringBuilder();
            boolean quoted = false;
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == '"') {
                    quoted = !quoted;
                } else if (!quoted && c == ')') {
                    pos++;
                    return sb.toString().strip();
                } else if (!quoted && (c == '(' || c == '=')) {
                    throw new Malformed(TnsProblem.UNEXPECTED_IN_VALUE, c);
                } else {
                    sb.append(c);
                }
                pos++;
            }
            throw new Malformed(TnsProblem.UNCLOSED);
        }

        /**
         * Dopo un errore riparte dalla prossima riga che inizia in prima
         * colonna con un nome, dopo l'inizio della voce sbagliata.
         */
        void recover(int start) {
            int i = text.indexOf('\n', start);
            while (i >= 0 && i + 1 < text.length()) {
                int c = text.codePointAt(i + 1);
                if (Character.isLetterOrDigit(c) || c == '_') {
                    pos = i + 1;
                    return;
                }
                i = text.indexOf('\n', i + 1);
            }
            pos = text.length();
        }
    }
}
