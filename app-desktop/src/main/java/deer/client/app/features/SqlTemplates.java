package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.app.sync.ThreeWay;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * I modelli SQL dell'utente, come i template di DBeaver: un'abbreviazione
 * ({@code sel}, {@code ins}, {@code cnt}...) si espande in un testo con le
 * variabili {@code ${table}}, {@code ${column}} e {@code ${cursor}}. Sono
 * salvati in {@value #FILE_NAME} nella cartella data; finché il file non c'è
 * valgono i predefiniti. Sicura tra
 * thread; le letture non aspettano una scrittura in corso.
 */
public final class SqlTemplates {
    /** Il nome del file nella cartella. */
    public static final String FILE_NAME = "sql-templates.json";
    /** La variabile che segna il cursore. */
    public static final String CURSOR = "cursor";

    private static final int FORMAT = 1;

    /** Il contenuto del file. */
    record Document(int format, List<SqlTemplate> templates) {}

    /**
     * Un segnaposto nel testo espanso: una variabile senza valore resta come
     * il suo nome, e l'editor può selezionarla.
     *
     * @param name nome della variabile
     * @param start inizio nel testo espanso
     * @param end fine (esclusa)
     */
    public record Placeholder(String name, int start, int end) {}

    /**
     * Un modello espanso.
     *
     * @param text il testo da inserire
     * @param cursor dove va il cursore, da 0; la fine del testo se il modello non lo dice
     * @param placeholders le variabili rimaste senza valore, in ordine
     */
    public record Expansion(String text, int cursor, List<Placeholder> placeholders) {
        /** Copia la lista. */
        public Expansion {
            placeholders = List.copyOf(placeholders);
        }
    }

    private final JsonFileStore<Document> store;
    /** {@code null}: i predefiniti, presi quando servono, nella lingua di quel momento. */
    private volatile List<SqlTemplate> templates;
    /** I modelli del file com'era quando è stato letto o scritto da qui. */
    private List<SqlTemplate> onDisk;

    /**
     * Legge i modelli dalla cartella; se il file non c'è o non si legge usa
     * i predefiniti.
     */
    public SqlTemplates(Path folder) {
        this.store = new JsonFileStore<>(folder.resolve(FILE_NAME), Document.class);
        List<SqlTemplate> read;
        try {
            read = read().orElse(null);
        } catch (IOException | RuntimeException e) {
            read = null;
        }
        this.templates = read;
        this.onDisk = all();
    }

    private Optional<List<SqlTemplate>> read() throws IOException {
        Optional<Document> document = store.read();
        if (document.map(Document::format).orElse(FORMAT) > FORMAT) {
            throw new IOException(I18n.t("snippets.newerFile"));
        }
        return document.map(Document::templates).map(List::copyOf);
    }

    /** Il file dei modelli. */
    public Path file() {
        return store.file();
    }

    /** Tutti i modelli, in ordine. */
    public List<SqlTemplate> all() {
        List<SqlTemplate> now = templates;
        return now == null ? defaults() : now;
    }

    /** Sostituisce tutti i modelli; non salva. */
    public void setAll(List<SqlTemplate> next) {
        templates = List.copyOf(next);
    }

    /** Torna ai predefiniti; non salva. */
    public void resetDefaults() {
        templates = defaults();
    }

    /**
     * Scrive i modelli nel file. Se intanto è cambiato da fuori, le modifiche
     * di qui si aggiungono a quelle; se non si legge o è di una versione più
     * recente resta com'è.
     */
    public synchronized void save() throws IOException {
        List<SqlTemplate> now;
        try {
            now = read().orElse(onDisk);
        } catch (IOException | RuntimeException e) {
            throw new IOException(I18n.t("snippets.fileKept", store.file(), e.getMessage()), e);
        }
        List<SqlTemplate> next = ThreeWay.list(onDisk, all(), now, t -> t.name().strip().toLowerCase(Locale.ROOT));
        store.write(new Document(FORMAT, next));
        templates = next;
        onDisk = next;
    }

    /** Il modello con questa abbreviazione, senza distinguere maiuscole. */
    public Optional<SqlTemplate> find(String abbreviation) {
        if (abbreviation == null) {
            return Optional.empty();
        }
        String a = abbreviation.strip();
        return all().stream().filter(t -> t.name().equalsIgnoreCase(a)).findFirst();
    }

    /** Espande l'abbreviazione: le variabili restano come segnaposto con il loro nome. */
    public Optional<Expansion> expand(String abbreviation) {
        return expand(abbreviation, Map.of());
    }

    /** Espande l'abbreviazione con i valori delle variabili che si conoscono, per esempio la tabella. */
    public Optional<Expansion> expand(String abbreviation, Map<String, String> variables) {
        return find(abbreviation).map(t -> expandText(t.text(), variables));
    }

    /**
     * Espande un testo: {@code ${cursor}} si toglie e ne resta la posizione;
     * ogni altra {@code ${nome}} diventa il suo valore, o il nome stesso se
     * non ce l'ha (e allora è un segnaposto). {@code $$} diventa {@code $}.
     */
    public static Expansion expandText(String text, Map<String, String> variables) {
        StringBuilder out = new StringBuilder();
        List<Placeholder> placeholders = new ArrayList<>();
        int cursor = -1;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '$') {
                out.append('$');
                i += 2;
                continue;
            }
            if (c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '{') {
                int close = text.indexOf('}', i + 2);
                if (close > 0) {
                    String name = text.substring(i + 2, close).strip();
                    if (name.equalsIgnoreCase(CURSOR)) {
                        if (cursor < 0) {
                            cursor = out.length();
                        }
                    } else {
                        String value = variables.get(name);
                        if (value == null) {
                            placeholders.add(new Placeholder(name, out.length(), out.length() + name.length()));
                            out.append(name);
                        } else {
                            out.append(value);
                        }
                    }
                    i = close + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return new Expansion(out.toString(), cursor < 0 ? out.length() : cursor, placeholders);
    }

    /** I problemi di un elenco di modelli (nomi vuoti, con spazi o ripetuti); vuota se va bene. */
    public static List<String> problems(List<SqlTemplate> list) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SqlTemplate t : list) {
            if (t.name().isEmpty() || t.name().chars().anyMatch(Character::isWhitespace)) {
                out.add(I18n.t("features.templates.problem.name", t.name()));
            } else if (!seen.add(t.name().toLowerCase(Locale.ROOT))) {
                out.add(I18n.t("features.templates.problem.duplicate", t.name()));
            }
        }
        return out;
    }

    /** I modelli predefiniti. */
    public static List<SqlTemplate> defaults() {
        return List.of(
                t("sel", I18n.t("features.templates.default.sel"),
                        "SELECT * FROM ${table}${cursor};"),
                t("selw", I18n.t("features.templates.default.selw"),
                        "SELECT * FROM ${table}\nWHERE ${column} = ${cursor};"),
                t("selc", I18n.t("features.templates.default.selc"),
                        "SELECT ${cursor}\nFROM ${table};"),
                t("dist", I18n.t("features.templates.default.dist"),
                        "SELECT DISTINCT ${column}\nFROM ${table}${cursor};"),
                t("ord", I18n.t("features.templates.default.ord"),
                        "SELECT * FROM ${table}\nORDER BY ${column}${cursor};"),
                t("cnt", I18n.t("features.templates.default.cnt"),
                        "SELECT COUNT(*) FROM ${table}${cursor};"),
                t("ins", I18n.t("features.templates.default.ins"),
                        "INSERT INTO ${table} (${column})\nVALUES (${cursor});"),
                t("upd", I18n.t("features.templates.default.upd"),
                        "UPDATE ${table}\nSET ${column} = ${cursor}\nWHERE ;"),
                t("del", I18n.t("features.templates.default.del"),
                        "DELETE FROM ${table}\nWHERE ${cursor};"),
                t("join", I18n.t("features.templates.default.join"),
                        "SELECT *\nFROM ${table} a\nJOIN ${table2} b ON b.${column} = a.${column}${cursor};"),
                t("ljoin", I18n.t("features.templates.default.ljoin"),
                        "SELECT *\nFROM ${table} a\nLEFT JOIN ${table2} b ON b.${column} = a.${column}${cursor};"),
                t("grp", I18n.t("features.templates.default.grp"),
                        "SELECT ${column}, COUNT(*)\nFROM ${table}\nGROUP BY ${column}\nORDER BY COUNT(*) DESC"
                        + "${cursor};"),
                t("cte", I18n.t("features.templates.default.cte"),
                        "WITH cte AS (\n    SELECT * FROM ${table}${cursor}\n)\nSELECT * FROM cte;"),
                t("case", I18n.t("features.templates.default.case"),
                        "CASE\n    WHEN ${cursor} THEN \n    ELSE \nEND"),
                t("exists", I18n.t("features.templates.default.exists"),
                        "SELECT * FROM ${table} a\nWHERE EXISTS (\n    SELECT 1 FROM ${table2} b\n"
                        + "    WHERE b.${column} = a.${column}${cursor}\n);"),
                t("in", I18n.t("features.templates.default.in"),
                        "SELECT * FROM ${table}\nWHERE ${column} IN (${cursor});"));
    }

    private static SqlTemplate t(String name, String description, String text) {
        return new SqlTemplate(name, description, text);
    }
}
