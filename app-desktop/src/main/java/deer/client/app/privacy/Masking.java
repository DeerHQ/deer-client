package deer.client.app.privacy;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.ColumnInfo;
import deer.client.engine.TextRows;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il mascheramento dei dati sensibili. Per ogni connessione l'utente segna
 * le colonne da non mostrare: {@code tabella.colonna}, oppure un modello con
 * {@code *} e {@code ?} sul nome della colonna ({@code *email*},
 * {@code *iban*}, {@code clienti.*}). I valori di quelle colonne diventano
 * {@link #MASK} nella griglia, nel pannello del valore, nella copia,
 * nell'export (salvo la scelta esplicita «includi dati sensibili») e nelle
 * righe d'esempio mandate all'assistente AI.
 *
 * <p>Con la modalità presentazione accesa si mascherano anche le colonne
 * che sembrano sensibili dal nome ({@link #SENSITIVE_PATTERNS}), anche se
 * l'utente non le ha segnate.
 *
 * <p>Le regole stanno in {@code masking.json}, nella cartella dei dati.
 * Ogni vista può chiedere con {@link #apply}.
 */
public final class Masking {
    private static final Logger LOG = LoggerFactory.getLogger(Masking.class);
    /** Il segno al posto di un valore mascherato. */
    public static final String MASK = "•••";

    /** I nomi di colonna che fanno pensare a un dato personale o segreto: i suggerimenti. */
    public static final List<String> SENSITIVE_PATTERNS = List.of("*email*", "*e_mail*", "*iban*",
            "*codice_fiscale*", "*fiscal_code*", "*tax_id*", "*ssn*", "*partita_iva*", "*vat_number*", "*phone*",
            "*telefono*", "*cellulare*", "*password*", "*passwd*", "*secret*", "*token*", "*card_number*",
            "*carta_credito*", "*cvv*", "*birth*", "*nascita*", "*address*", "*indirizzo*");

    /**
     * Il file delle regole.
     *
     * @param format versione del formato
     * @param connections identificativo della connessione → modelli
     */
    public record Rules(int format, Map<String, List<String>> connections) {}

    private static volatile Map<String, List<String>> rules = Map.of();
    private static volatile JsonFileStore<Rules> store;
    /** Una scrittura alla volta, senza fermare chi legge o cambia le regole. */
    private static final Object WRITING = new Object();

    private Masking() {}

    /** Legge le regole dalla cartella dei dati; senza, non si maschera nulla (salvo in presentazione). */
    public static synchronized void init(Path dataDir) {
        store = new JsonFileStore<>(dataDir.resolve("masking.json"), Rules.class);
        try {
            Rules r = store.read().orElse(new Rules(1, Map.of()));
            rules = copy(r.connections());
        } catch (IOException | RuntimeException e) {
            LOG.warn("masking.json illeggibile, nessuna regola di mascheramento: {}", e.getMessage());
            rules = Map.of();
        }
    }

    private static Map<String, List<String>> copy(Map<String, List<String>> in) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (in != null) {
            in.forEach((k, v) -> {
                if (k != null && v != null) {
                    List<String> clean = clean(v);
                    if (!clean.isEmpty()) {
                        out.put(k, clean);
                    }
                }
            });
        }
        return Map.copyOf(out);
    }

    /** I modelli senza spazi, vuoti e doppioni, in minuscolo. */
    static List<String> clean(Collection<String> patterns) {
        Set<String> out = new LinkedHashSet<>();
        for (String p : patterns) {
            if (p != null && !p.isBlank()) {
                out.add(p.strip().toLowerCase(Locale.ROOT));
            }
        }
        return List.copyOf(out);
    }

    /** I modelli segnati per una connessione. */
    public static List<String> patterns(String connectionId) {
        return rules.getOrDefault(connectionId, List.of());
    }

    /** Cambia i modelli di una connessione e li salva. Non sul thread JavaFX: lì {@link #keep} e {@link #save}. */
    public static void setPatterns(String connectionId, List<String> patterns) throws IOException {
        keep(connectionId, patterns);
        save();
    }

    /** Cambia i modelli di una connessione, in memoria: valgono subito, e il file non si aspetta. */
    public static synchronized void keep(String connectionId, List<String> patterns) {
        Map<String, List<String>> next = new LinkedHashMap<>(rules);
        List<String> clean = clean(patterns);
        if (clean.isEmpty()) {
            next.remove(connectionId);
        } else {
            next.put(connectionId, clean);
        }
        rules = Map.copyOf(next);
    }

    /** Scrive il file con le regole in memoria. */
    static void save() throws IOException {
        synchronized (WRITING) {
            JsonFileStore<Rules> to = store;
            if (to != null) {
                to.write(new Rules(1, rules));
            }
        }
    }

    /** Fa scrivere le regole a un altro thread; un errore si mostra. */
    public static void saveLater(WriteBehind writes) {
        JsonFileStore<Rules> to = store;
        if (to != null) {
            Fx.on(FileTurns.submit(writes, to.file(), () -> {
                save();
                return null;
            }), done -> { }, e -> Fx.error(I18n.t("masking.title"), e));
        }
    }

    /** Vero se il modello vale per la colonna. {@code table} può avere lo schema davanti, o essere vuota. */
    public static boolean matches(String pattern, String table, String column) {
        if (pattern == null || column == null) {
            return false;
        }
        String p = pattern.strip().toLowerCase(Locale.ROOT);
        String col = column.toLowerCase(Locale.ROOT);
        int dot = p.lastIndexOf('.');
        if (dot < 0) {
            return glob(p).matcher(col).matches();
        }
        if (!glob(p.substring(dot + 1)).matcher(col).matches()) {
            return false;
        }
        String t = table == null ? "" : table.toLowerCase(Locale.ROOT);
        String bare = t.contains(".") ? t.substring(t.lastIndexOf('.') + 1) : t;
        Pattern tp = glob(p.substring(0, dot));
        return !t.isEmpty() && (tp.matcher(bare).matches() || tp.matcher(t).matches());
    }

    private static Pattern glob(String g) {
        StringBuilder re = new StringBuilder();
        for (char c : g.toCharArray()) {
            switch (c) {
                case '*' -> re.append(".*");
                case '?' -> re.append('.');
                default -> re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(re.toString());
    }

    /** Vero se i valori della colonna vanno mascherati. */
    public static boolean isSensitive(ConnectionProfile profile, String table, String column) {
        if (Presentation.isOn()) {
            for (String p : SENSITIVE_PATTERNS) {
                if (matches(p, table, column)) {
                    return true;
                }
            }
        }
        if (profile == null) {
            return false;
        }
        for (String p : patterns(profile.id())) {
            if (matches(p, table, column)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Il valore da mostrare: {@link #MASK} se la colonna è sensibile, il
     * valore com'è altrimenti. {@code NULL} resta {@code NULL}: non dice nulla.
     */
    public static Object apply(ConnectionProfile profile, String table, String column, Object value) {
        return value != null && isSensitive(profile, table, column) ? MASK : value;
    }

    /** Le righe di un risultato con i valori delle colonne sensibili mascherati; le stesse se non ce ne sono. */
    public static List<List<Object>> rows(ConnectionProfile profile, List<ColumnInfo> columns,
            List<List<Object>> rows) {
        boolean[] mask = new boolean[columns.size()];
        boolean any = false;
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            mask[i] = isSensitive(profile, c.sourceTable(), c.label());
            any |= mask[i];
        }
        if (!any) {
            return rows;
        }
        List<List<Object>> out = new ArrayList<>(rows.size());
        for (List<Object> r : rows) {
            out.add(row(mask, r));
        }
        return out;
    }

    /**
     * La maschera di un risultato per chi scrive riga per riga: ogni riga torna con i valori delle colonne
     * sensibili mascherati. Quali colonne lo sono si decide qui, una volta, e non a ogni riga.
     */
    public static UnaryOperator<List<Object>> rowMask(ConnectionProfile profile, List<ColumnInfo> columns) {
        boolean[] mask = new boolean[columns.size()];
        boolean any = false;
        for (int i = 0; i < columns.size(); i++) {
            mask[i] = isSensitive(profile, columns.get(i).sourceTable(), columns.get(i).label());
            any |= mask[i];
        }
        return any ? row -> row(mask, row) : UnaryOperator.identity();
    }

    private static List<Object> row(boolean[] mask, List<Object> r) {
        List<Object> copy = new ArrayList<>(r);
        for (int i = 0; i < copy.size() && i < mask.length; i++) {
            if (mask[i] && copy.get(i) != null) {
                copy.set(i, MASK);
            }
        }
        return copy;
    }

    /** Vero se almeno una colonna del risultato è sensibile. */
    public static boolean anySensitive(ConnectionProfile profile, List<ColumnInfo> columns) {
        for (ColumnInfo c : columns) {
            if (isSensitive(profile, c.sourceTable(), c.label())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Vero se per mascherare un risultato di questa connessione serve sapere
     * da quale tabella viene ogni colonna: cioè se una regola nomina una
     * tabella ({@code tabella.colonna}, {@code clienti.*}). Le altre regole,
     * e quelle della modalità presentazione, guardano solo il nome della
     * colonna ({@link #matches}). Chi esegue una query lo chiede per decidere
     * se la prima pagina può arrivare prima della tabella d'origine
     * ({@code ExecutionOptions.withDeferredOrigin}): con una regola per
     * tabella no, perché la maschera non deve arrivare dopo i valori.
     */
    public static boolean needsSourceTable(ConnectionProfile profile) {
        if (needsTable(SENSITIVE_PATTERNS)) {
            return true;
        }
        return profile != null && needsTable(patterns(profile.id()));
    }

    private static boolean needsTable(List<String> patterns) {
        for (String p : patterns) {
            if (p.indexOf('.') >= 0) {
                return true;
            }
        }
        return false;
    }

    /** Vero se la connessione ha regole, o se la presentazione è accesa: l'export deve chiedere. */
    public static boolean active(ConnectionProfile profile) {
        return Presentation.isOn() || (profile != null && !patterns(profile.id()).isEmpty());
    }

    /** Le righe in testo di una tabella (righe d'esempio per l'AI) con le colonne sensibili mascherate. */
    public static TextRows textRows(ConnectionProfile profile, String table, TextRows rows) {
        boolean[] mask = new boolean[rows.columns().size()];
        boolean any = false;
        for (int i = 0; i < mask.length; i++) {
            mask[i] = isSensitive(profile, table, rows.columns().get(i));
            any |= mask[i];
        }
        if (!any) {
            return rows;
        }
        List<List<String>> out = new ArrayList<>();
        for (List<String> r : rows.rows()) {
            List<String> copy = new ArrayList<>(r);
            for (int i = 0; i < copy.size() && i < mask.length; i++) {
                if (mask[i] && copy.get(i) != null) {
                    copy.set(i, MASK);
                }
            }
            out.add(copy);
        }
        return new TextRows(rows.columns(), out);
    }

    /**
     * Vero se la colonna di un risultato di cui non si conosce la tabella
     * (una query qualunque) va mascherata: basta che un modello valga per il
     * nome della colonna, qualunque sia la sua tabella. Più prudente di
     * {@link #isSensitive}, per chi manda le righe fuori dall'applicazione.
     */
    public static boolean isSensitiveAnyTable(ConnectionProfile profile, String column) {
        if (column == null) {
            return false;
        }
        List<String> all = new ArrayList<>();
        if (Presentation.isOn()) {
            all.addAll(SENSITIVE_PATTERNS);
        }
        if (profile != null) {
            all.addAll(patterns(profile.id()));
        }
        String col = column.toLowerCase(Locale.ROOT);
        for (String p : all) {
            String g = p.strip().toLowerCase(Locale.ROOT);
            if (glob(g.substring(g.lastIndexOf('.') + 1)).matcher(col).matches()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Le righe in testo di una query qualunque (server MCP, strumenti AI) con
     * le colonne sensibili mascherate secondo {@link #isSensitiveAnyTable}.
     */
    public static TextRows queryRows(ConnectionProfile profile, TextRows rows) {
        return queryRows(profile, null, rows);
    }

    /**
     * Come {@link #queryRows(ConnectionProfile, TextRows)}, guardando anche il
     * testo della query. L'etichetta di una colonna non basta: con
     * {@code SELECT email AS e} o {@code lower(iban)} il valore sensibile esce
     * sotto un altro nome. Se la query nomina una colonna sensibile, si
     * mascherano tutte le colonne del risultato tranne quelle che sono un
     * semplice riferimento, con il loro nome, a una colonna non sensibile
     * ({@code SELECT id, c.nome, …}).
     *
     * @param sql il testo della query, o null se non si conosce
     */
    public static TextRows queryRows(ConnectionProfile profile, String sql, TextRows rows) {
        Set<String> plain = sql == null ? null : plainColumnsIfSensitive(profile, sql);
        if (plain != null) {
            boolean[] mask = new boolean[rows.columns().size()];
            Map<String, Integer> seen = new LinkedHashMap<>();
            for (String label : rows.columns()) {
                seen.merge(label == null ? "" : label.toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
            for (int i = 0; i < mask.length; i++) {
                String label = rows.columns().get(i);
                // Due colonne con lo stesso nome: una può essere un'espressione con un alias implicito.
                mask[i] = label == null || isSensitiveAnyTable(profile, label)
                        || !plain.contains(label.toLowerCase(Locale.ROOT))
                        || seen.get(label.toLowerCase(Locale.ROOT)) > 1;
            }
            return new TextRows(rows.columns(), maskText(mask, rows.rows()));
        }
        boolean[] mask = new boolean[rows.columns().size()];
        boolean any = false;
        for (int i = 0; i < mask.length; i++) {
            mask[i] = isSensitiveAnyTable(profile, rows.columns().get(i));
            any |= mask[i];
        }
        return any ? new TextRows(rows.columns(), maskText(mask, rows.rows())) : rows;
    }

    /**
     * I nomi delle colonne citate da sole nell'elenco del SELECT (dopo
     * {@code SELECT}, una virgola o un punto, e prima di una virgola o di
     * {@code FROM}), se la query nomina una colonna sensibile; null se non ne
     * nomina nessuna.
     */
    static Set<String> plainColumnsIfSensitive(ConnectionProfile profile, String sql) {
        List<deer.client.sql.Token> tokens = new deer.client.sql.SqlLexer(deer.client.sql.SqlFlavor.STANDARD)
                .tokenize(sql).stream().filter(deer.client.sql.Token::significant).toList();
        boolean sensitive = false;
        Set<String> plain = new LinkedHashSet<>();
        Set<String> aliases = new LinkedHashSet<>();
        for (int i = 0; i < tokens.size(); i++) {
            var t = tokens.get(i);
            boolean name = t.type() == deer.client.sql.TokenType.IDENTIFIER
                    || t.type() == deer.client.sql.TokenType.QUOTED_IDENTIFIER
                    || t.type() == deer.client.sql.TokenType.KEYWORD;
            if (!name) {
                continue;
            }
            String text = unquote(t.text());
            if (t.type() != deer.client.sql.TokenType.KEYWORD && isSensitiveAnyTable(profile, text)) {
                sensitive = true;
            }
            String before = i == 0 ? "" : tokens.get(i - 1).text().toUpperCase(Locale.ROOT);
            String after = i + 1 < tokens.size() ? tokens.get(i + 1).text().toUpperCase(Locale.ROOT) : "";
            if ((before.equals("SELECT") || before.equals(",") || before.equals("."))
                    && (after.equals(",") || after.equals("FROM") || after.isEmpty())) {
                plain.add(text.toLowerCase(Locale.ROOT));
            }
            if (before.equals("AS")) {
                aliases.add(text.toLowerCase(Locale.ROOT));
            }
        }
        // Un alias con il nome di una colonna semplice (email AS nome, nome) non è semplice.
        plain.removeAll(aliases);
        return sensitive ? plain : null;
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '`' || s.charAt(0) == '[')) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    /**
     * Le colonne sensibili di una tabella, per nome: chi copia o esporta una
     * tabella intera le salta o le maschera. Se il risultato non dà la tabella
     * d'origine di una colonna vale {@code table}.
     */
    public static boolean[] mask(ConnectionProfile profile, String table, List<ColumnInfo> columns) {
        boolean[] mask = new boolean[columns.size()];
        for (int i = 0; i < mask.length; i++) {
            ColumnInfo c = columns.get(i);
            String source = c.sourceTable() == null || c.sourceTable().isBlank() ? table : c.sourceTable();
            mask[i] = isSensitive(profile, source, c.label());
        }
        return mask;
    }

    /** La riga con i valori delle posizioni segnate in {@code mask} mascherati. */
    public static List<Object> masked(boolean[] mask, List<Object> row) {
        return row(mask, row);
    }

    /** Le colonne della tabella da non copiare in un altro database, perché sensibili. */
    public static Set<String> sensitiveColumns(ConnectionProfile profile, String table, Collection<String> columns) {
        Set<String> out = new LinkedHashSet<>();
        for (String c : columns) {
            if (isSensitive(profile, table, c)) {
                out.add(c);
            }
        }
        return out;
    }

    private static List<List<String>> maskText(boolean[] mask, List<List<String>> rows) {
        List<List<String>> out = new ArrayList<>(rows.size());
        for (List<String> r : rows) {
            List<String> copy = new ArrayList<>(r);
            for (int i = 0; i < copy.size() && i < mask.length; i++) {
                if (mask[i] && copy.get(i) != null) {
                    copy.set(i, MASK);
                }
            }
            out.add(copy);
        }
        return out;
    }

    /**
     * I suggerimenti: le colonne che sembrano sensibili dal nome e che le
     * regole della connessione non coprono ancora.
     *
     * @param columns le colonne come {@code tabella.colonna} (o solo {@code colonna})
     * @param existing i modelli già segnati
     * @return le voci da proporre, nell'ordine dato, senza doppioni
     */
    public static List<String> suggest(Collection<String> columns, List<String> existing) {
        Set<String> out = new LinkedHashSet<>();
        for (String qualified : columns) {
            if (qualified == null || qualified.isBlank()) {
                continue;
            }
            String q = qualified.strip().toLowerCase(Locale.ROOT);
            int dot = q.lastIndexOf('.');
            String table = dot < 0 ? "" : q.substring(0, dot);
            String column = dot < 0 ? q : q.substring(dot + 1);
            boolean covered = existing.stream().anyMatch(p -> matches(p, table, column));
            if (covered) {
                continue;
            }
            for (String p : SENSITIVE_PATTERNS) {
                if (matches(p, table, column)) {
                    out.add(q);
                    break;
                }
            }
        }
        return List.copyOf(out);
    }

    /** Solo per le prove: regole in memoria, senza file. */
    static synchronized void setForTests(Map<String, List<String>> r) {
        store = null;
        rules = copy(r);
    }
}
