package deer.client.app.sqleditor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlStatement;
import deer.client.sql.TokenType;
import deer.client.sqltools.ParamValue;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le variabili di uno script, che vivono in una scheda dell'editor. Una riga
 * {@code @set nome = valore} definisce una variabile e la gestisce il client,
 * senza mandarla al database; nelle istruzioni {@code ${nome}} e
 * {@code :nome} si sostituiscono con il valore così come è scritto. I nomi
 * non distinguono maiuscole e minuscole.
 */
public final class ScriptVariables {
    private static final Pattern SET = Pattern.compile("(?is)@set\\s+([A-Za-z_][A-Za-z0-9_.]*)\\s*(?:=|\\s)\\s*(.*)");
    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_.]*)}");

    private final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** Un pezzo di script da eseguire: un comando del client o un'istruzione per il database. */
    public sealed interface Item permits Command, Sql {
        /**
         * Inizio nel testo dell'editor.
         *
         * @return la posizione
         */
        int start();

        /**
         * Fine nel testo dell'editor.
         *
         * @return la posizione dopo l'ultimo carattere
         */
        int end();
    }

    /**
     * Una riga che comincia con {@code @}: un comando del client.
     *
     * @param text il comando, senza il punto e virgola finale
     * @param start inizio nel testo dell'editor
     * @param end fine nel testo dell'editor
     * @param folder la cartella del file incluso che lo contiene, {@code null} per lo script aperto
     */
    public record Command(String text, int start, int end, Path folder) implements Item {}

    /**
     * Un'istruzione per il database.
     *
     * @param statement l'istruzione
     */
    public record Sql(SqlStatement statement) implements Item {
        @Override
        public int start() {
            return statement.start();
        }

        @Override
        public int end() {
            return statement.end();
        }
    }

    /**
     * Un {@code @set} letto.
     *
     * @param name il nome della variabile
     * @param value il valore, senza spazi ai bordi né punto e virgola finale
     */
    public record Assignment(String name, String value) {}

    /**
     * Divide le istruzioni dello splitter in comandi e istruzioni: una riga che
     * comincia con {@code @} è un comando fino alla fine della riga, anche se
     * l'istruzione SQL che segue non è separata da un punto e virgola. Fra un
     * comando e l'altro possono stare commenti e righe vuote.
     *
     * @param statements le istruzioni dello splitter
     * @param flavor il dialetto, che decide che cosa è un commento
     * @return i pezzi, nell'ordine del testo
     */
    public static List<Item> items(List<SqlStatement> statements, SqlFlavor flavor) {
        List<Item> out = new ArrayList<>();
        for (SqlStatement s : statements) {
            split(s, flavor, out);
        }
        return out;
    }

    /**
     * Il primo punto da {@code from} che non è spazio né commento: lì si vede se
     * comincia un comando del client. Un commento a blocco non chiuso non si
     * salta, perché il database deve ancora segnalarlo.
     *
     * @param text il testo
     * @param from da dove guardare
     * @param flavor il dialetto
     * @return la posizione, la lunghezza del testo se non resta altro
     */
    public static int codeStart(String text, int from, SqlFlavor flavor) {
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(text, from);
        while (t.next()) {
            boolean comment = t.type() == TokenType.COMMENT
                    && (t.end() < text.length() || closed(text.substring(t.start()), flavor));
            if (t.type() != TokenType.WHITESPACE && !comment) {
                return t.start();
            }
        }
        return text.length();
    }

    /** Falso per un commento a blocco non chiuso: si allunga con il testo, anche se finisce con quello annidato. */
    private static boolean closed(String comment, SqlFlavor flavor) {
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(comment + "\n", 0);
        return t.next() && t.end() == comment.length();
    }

    private static void split(SqlStatement statement, SqlFlavor flavor, List<Item> out) {
        String rest = statement.text();
        int offset = statement.start();
        // Il nome scritto sopra un comando non è della query che viene dopo il comando.
        String nameAbove = statement.resultName();
        boolean afterCommand = false;
        while (!rest.isEmpty()) {
            int lead = 0;
            while (lead < rest.length() && Character.isWhitespace(rest.charAt(lead))) {
                lead++;
            }
            rest = rest.substring(lead);
            offset += lead;
            if (rest.isEmpty()) {
                return;
            }
            if (rest.charAt(0) != '@') {
                int code = codeStart(rest, 0, flavor);
                if (code < rest.length() && rest.charAt(code) == '@') {
                    rest = rest.substring(code);
                    offset += code;
                    continue;
                }
                if (code == rest.length() && afterCommand) {
                    // Solo commenti dopo l'ultimo comando: al database non si manda niente.
                    return;
                }
                String sql = rest.stripTrailing();
                String name = ResultNames.leading(sql);
                out.add(new Sql(new SqlStatement(sql, offset, offset + sql.length())
                        .withResultName(name == null ? nameAbove : name)));
                return;
            }
            nameAbove = null;
            afterCommand = true;
            int nl = rest.indexOf('\n');
            String line = nl < 0 ? rest : rest.substring(0, nl);
            String command = line.strip();
            while (command.endsWith(";")) {
                command = command.substring(0, command.length() - 1).strip();
            }
            out.add(new Command(command, offset, offset + line.stripTrailing().length(), statement.folder()));
            if (nl < 0) {
                return;
            }
            rest = rest.substring(nl + 1);
            offset += nl + 1;
        }
    }

    /**
     * Legge un comando {@code @set nome = valore}.
     *
     * @param command il comando
     * @return l'assegnazione, vuota se il comando non è un {@code @set} valido
     */
    public static Optional<Assignment> parseSet(String command) {
        Matcher m = SET.matcher(command.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        String value = m.group(2).strip();
        while (value.endsWith(";")) {
            value = value.substring(0, value.length() - 1).strip();
        }
        return Optional.of(new Assignment(m.group(1), value));
    }

    /**
     * Esegue un comando del client: oggi solo {@code @set}.
     *
     * @param command il comando
     * @return l'assegnazione fatta, vuota se il comando non è riconosciuto
     */
    public Optional<Assignment> apply(String command) {
        Optional<Assignment> set = parseSet(command);
        set.ifPresent(a -> values.put(a.name(), expand(a.value())));
        return set.map(a -> new Assignment(a.name(), values.get(a.name())));
    }

    /**
     * Sostituisce nel testo i {@code ${nome}} delle variabili definite; gli
     * altri restano come sono.
     *
     * @param text il testo
     * @return il testo con i valori
     */
    public String expand(String text) {
        Matcher m = REFERENCE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * I valori dei parametri che sono variabili definite, da passare a
     * {@code SqlParameters.substitute}: il valore va nel testo così com'è.
     *
     * @param names i nomi dei parametri trovati
     * @return i valori, per i soli nomi definiti
     */
    public Map<String, ParamValue> valuesFor(Collection<String> names) {
        Map<String, ParamValue> out = new LinkedHashMap<>();
        for (String n : names) {
            String v = values.get(n);
            if (v != null) {
                out.put(n, new ParamValue.RawValue(v));
            }
        }
        return out;
    }

    /**
     * Vero se la variabile è definita.
     *
     * @param name il nome
     * @return vero se c'è
     */
    public boolean has(String name) {
        return values.containsKey(name);
    }

    /**
     * Imposta una variabile.
     *
     * @param name il nome
     * @param value il valore
     */
    public void set(String name, String value) {
        values.put(name, value);
    }

    /**
     * Le variabili definite, in ordine di nome.
     *
     * @return una vista non modificabile
     */
    public Map<String, String> asMap() {
        return Collections.unmodifiableMap(values);
    }

    /**
     * Le stesse variabili, in un insieme a parte.
     *
     * @return una copia
     */
    public ScriptVariables copy() {
        ScriptVariables copy = new ScriptVariables();
        copy.values.putAll(values);
        return copy;
    }

    /**
     * Prende le variabili di un altro insieme al posto delle sue.
     *
     * @param other da dove copiarle
     */
    public void replaceWith(ScriptVariables other) {
        if (other != this) {
            values.clear();
            values.putAll(other.values);
        }
    }

    /** Toglie tutte le variabili. */
    public void clear() {
        values.clear();
    }

    /**
     * Vero se il comando è un {@code @set}.
     *
     * @param command il comando
     * @return vero per {@code @set}, in qualunque caso
     */
    public static boolean isSet(String command) {
        return command.strip().toLowerCase(Locale.ROOT).startsWith("@set");
    }
}
