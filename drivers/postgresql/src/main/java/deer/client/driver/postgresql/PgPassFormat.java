package deer.client.driver.postgresql;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.Secret;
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

/**
 * Il file delle password di libpq ({@code ~/.pgpass}, su Windows
 * {@code %APPDATA%\\postgresql\\pgpass.conf}): una riga per voce,
 * {@code server:porta:database:utente:password}. {@code \\:} e
 * {@code \\\\} sono i due escape; {@code *} in uno dei primi quattro campi vale
 * per tutti; le righe che iniziano con {@code #} sono commenti. Le password
 * restano solo in memoria, in un {@link Secret}.
 */
final class PgPassFormat implements ConnectionFileFormat {
    /** Oltre questa lunghezza una riga non è una voce di pgpass: si salta. */
    static final int MAX_LINE = 16 * 1024;
    /** Oltre questa dimensione il file non è un pgpass. */
    static final int MAX_CONTENT = 4 * 1024 * 1024;

    private final String pluginId;

    PgPassFormat(String pluginId) {
        this.pluginId = pluginId;
    }

    @Override
    public String id() {
        return "pgpass";
    }

    @Override
    public String displayName() {
        return "File delle password di PostgreSQL (.pgpass)";
    }

    @Override
    public Kind kind() {
        return Kind.PASSWORDS;
    }

    @Override
    public List<String> filePatterns() {
        return List.of(".pgpass", "pgpass.conf", "*.pgpass");
    }

    /**
     * {@code PGPASSFILE} se è impostata; altrimenti {@code home/.pgpass}, o su
     * Windows {@code %APPDATA%\\postgresql\\pgpass.conf} (con {@code APPDATA}
     * assente, {@code home\\AppData\\Roaming}).
     */
    @Override
    public Optional<Path> defaultLocation(Path home) {
        return defaultLocation(home, System.getProperty("os.name", ""), System::getenv);
    }

    static Optional<Path> defaultLocation(Path home, String osName, UnaryOperator<String> env) {
        String explicit = env.apply("PGPASSFILE");
        if (explicit != null && !explicit.isBlank()) {
            return Optional.of(Path.of(explicit.strip()));
        }
        if (osName.toLowerCase(Locale.ROOT).startsWith("windows")) {
            String appData = env.apply("APPDATA");
            Path base = appData == null || appData.isBlank() ? home.resolve("AppData").resolve("Roaming")
                    : Path.of(appData.strip());
            return Optional.of(base.resolve("postgresql").resolve("pgpass.conf"));
        }
        return Optional.of(home.resolve(".pgpass"));
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        if (content.length() > MAX_CONTENT) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGPASS_TOO_LARGE));
        }
        if (content.indexOf('\0') >= 0) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGPASS_BINARY));
        }
        List<ImportedConnection> out = new ArrayList<>();
        List<Explanation> skipped = new ArrayList<>();
        String[] lines = content.split("\\r?\\n|\\r", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int number = i + 1;
            if (line.length() > MAX_LINE) {
                skipped.add(Explanation.of(PgImportProblem.LINE_TOO_LONG, number));
                continue;
            }
            List<String> fields = split(line);
            if (fields.size() < 5) {
                skipped.add(Explanation.of(PgImportProblem.LINE_FIELDS, number));
                continue;
            }
            String host = fields.get(0);
            String portText = fields.get(1).strip();
            int port;
            if (ImportedConnection.wildcard(portText)) {
                port = -1;
            } else {
                try {
                    port = Integer.parseInt(portText);
                } catch (NumberFormatException e) {
                    port = -2;
                }
                if (port < 1 || port > 65_535) {
                    // Il valore non si ripete: in una riga spostata può essere la password, anche numerica.
                    skipped.add(Explanation.of(PgImportProblem.LINE_PORT, number));
                    continue;
                }
            }
            String database = fields.get(2);
            String user = fields.get(3);
            String password = fields.get(4);
            if (host.isBlank() || database.isBlank() || user.isBlank()) {
                skipped.add(Explanation.of(PgImportProblem.LINE_EMPTY_FIELDS, number));
                continue;
            }
            String name = user + "@" + host + ":" + (port < 0 ? "*" : String.valueOf(port)) + "/" + database;
            out.add(new ImportedConnection(name, pluginId, "postgresql", host, port, database, user, "", Map.of(),
                    "", null, List.of(), Secret.of(password)));
        }
        if (out.isEmpty() && !skipped.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGPASS_NO_ENTRIES, skipped.getFirst()));
        }
        return withNotes(out, skipped);
    }

    /**
     * I campi della riga, con gli escape tolti. Come libpq, la password finisce
     * al primo {@code :} senza escape: il resto della riga si ignora.
     */
    static List<String> split(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) {
                current.append(line.charAt(++i));
            } else if (c == ':') {
                fields.add(current.toString());
                current.setLength(0);
                if (fields.size() == 5) {
                    return fields;
                }
            } else {
                current.append(c);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    /** Le voci saltate si dicono nelle note della prima voce importata. */
    static List<ImportedConnection> withNotes(List<ImportedConnection> list, List<Explanation> notes) {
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

    static String shorten(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
