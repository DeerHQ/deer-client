package deer.client.app.sqleditor;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.StatementCache;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le variabili di uno script lette dal testo, senza eseguirlo: dove ogni
 * {@code @set} le definisce, con quale valore (con i {@code ${...}} delle
 * variabili definite prima già sostituiti, come fa l'esecuzione) e dove le
 * istruzioni le usano con {@code ${nome}} o {@code :nome}. Serve al
 * completamento dei nomi, al suggerimento con il valore e alla struttura.
 */
public final class VariableTracker {
    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_.]*)}");
    private static final Pattern OPEN_REFERENCE = Pattern.compile("\\$\\{([A-Za-z0-9_.]*)$");

    /**
     * Un {@code @set}.
     *
     * @param name il nome
     * @param value il valore, con le variabili di prima sostituite
     * @param start inizio del comando
     * @param end fine del comando
     * @param line la riga, da 0
     */
    public record Definition(String name, String value, int start, int end, int line) {}

    /**
     * Un uso di una variabile.
     *
     * @param name il nome
     * @param start inizio di {@code ${nome}} o {@code :nome}
     * @param end fine
     */
    public record Use(String name, int start, int end) {}

    private final List<Definition> definitions;
    private final List<Use> uses;

    private VariableTracker(List<Definition> definitions, List<Use> uses) {
        this.definitions = List.copyOf(definitions);
        this.uses = List.copyOf(uses);
    }

    /**
     * Legge le variabili di uno script.
     *
     * @param text il testo dell'editor
     * @param flavor il dialetto
     * @return le definizioni e gli usi
     */
    public static VariableTracker of(String text, SqlFlavor flavor) {
        return of(text, flavor, new SqlScriptSplitter(flavor).split(text));
    }

    /**
     * Legge le variabili di uno script, con le istruzioni già divise.
     *
     * @param text il testo dell'editor
     * @param flavor il dialetto
     * @param statements le istruzioni del testo, come le dà lo splitter
     * @return le definizioni e gli usi
     */
    public static VariableTracker of(String text, SqlFlavor flavor, List<SqlStatement> statements) {
        List<Definition> defs = new ArrayList<>();
        List<Use> uses = new ArrayList<>();
        collect(text, flavor, statements, new TreeMap<>(String.CASE_INSENSITIVE_ORDER), defs, uses);
        uses.sort(java.util.Comparator.comparingInt(Use::start));
        return new VariableTracker(defs, uses);
    }

    /**
     * Le definizioni e gli usi delle istruzioni di un testo, nell'ordine in cui si incontrano.
     *
     * @param values i valori delle variabili definite fin lì, per sostituirli nei {@code @set}
     *     che seguono; {@code null} per lasciare ogni valore com'è scritto
     */
    private static void collect(String text, SqlFlavor flavor, List<SqlStatement> statements,
            Map<String, String> values, List<Definition> defs, List<Use> uses) {
        int line = 0;
        int counted = 0;
        // Senza «${» nel testo non ci sono riferimenti da cercare, istruzione per istruzione.
        boolean anyReference = text.contains("${");
        for (ScriptVariables.Item item : ScriptVariables.items(statements, flavor)) {
            for (int i = counted; i < item.start() && i < text.length(); i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
            }
            counted = Math.max(counted, item.start());
            switch (item) {
                case ScriptVariables.Command c -> {
                    if (anyReference) {
                        references(text, c.start(), c.end(), uses);
                    }
                    Optional<ScriptVariables.Assignment> set = ScriptVariables.isSet(c.text())
                            ? ScriptVariables.parseSet(c.text()) : Optional.empty();
                    if (set.isPresent()) {
                        String value = set.get().value();
                        if (values != null) {
                            value = expand(value, values);
                            values.put(set.get().name(), value);
                        }
                        defs.add(new Definition(set.get().name(), value, c.start(), c.end(), line));
                    }
                }
                case ScriptVariables.Sql s -> {
                    if (anyReference) {
                        references(text, s.start(), s.end(), uses);
                    }
                    if (s.statement().text().indexOf(':') < 0) {
                        // Un parametro con nome comincia con i due punti: senza, l'istruzione non si rilegge.
                        continue;
                    }
                    for (Parameter p : SqlParameters.find(s.statement().text(), flavor)) {
                        int at = s.start() + p.start();
                        if (at < text.length() && text.charAt(at) == ':') {
                            uses.add(new Use(p.name(), at, s.start() + p.end()));
                        }
                    }
                }
            }
        }
    }

    /**
     * Ciò che le variabili hanno letto di ogni istruzione, da un'analisi
     * all'altra: dopo un tasto {@link #of(ScriptModel, Cache)} rilegge la sola
     * istruzione cambiata. La chiave è il testo dell'istruzione con il
     * dialetto; il valore sono i suoi {@code @set}, con il valore com'è
     * scritto, i suoi usi e quante righe occupa, con le posizioni contate dal
     * suo inizio. Oltre il peso massimo, stimato in byte, escono le
     * istruzioni usate meno di recente. Si può usare da più thread.
     */
    public static final class Cache {
        private final StatementCache<Key, Facts> entries;

        /**
         * @param maxWeight il peso massimo, in byte stimati; zero per non tenere nulla
         */
        public Cache(long maxWeight) {
            this.entries = new StatementCache<>(maxWeight);
        }

        /** @return quanto è piena la cache e quanto è servita finora */
        public StatementCache.Stats stats() {
            return entries.stats();
        }
    }

    private record Key(SqlFlavor flavor, String text) {}

    /** Le variabili di un'istruzione: posizioni e righe contate dal suo inizio, valori come sono scritti. */
    private record Facts(int newlines, List<Definition> definitions, List<Use> uses) {
        long weight(String text) {
            long bytes = 96 + 2L * text.length() + 64L * uses.size();
            for (Definition d : definitions) {
                bytes += 120 + 2L * (d.name().length() + d.value().length());
            }
            return bytes;
        }
    }

    /**
     * Le variabili di uno script e quanto è costato averle.
     *
     * @param variables le definizioni e gli usi
     * @param read le istruzioni che si sono dovute leggere, perché non erano in cache
     */
    public record Reading(VariableTracker variables, int read) {}

    /**
     * Legge le variabili di uno script con una cache per istruzione: si
     * rileggono solo le istruzioni che la cache non ha. Ciò che passa da
     * un'istruzione all'altra, cioè il numero di riga e i valori dei
     * {@code @set} di prima dentro quelli che seguono, si ricalcola ogni volta
     * su ciò che è tenuto, senza rileggere il testo delle istruzioni. Il
     * risultato è uguale a {@link #of(String, SqlFlavor)}.
     *
     * @param model le istruzioni del testo dell'editor
     * @param cache ciò che si è già letto, lo stesso a ogni analisi
     * @return le definizioni e gli usi, e il conto delle istruzioni lette
     */
    public static Reading of(ScriptModel model, Cache cache) {
        String text = model.text();
        SqlFlavor flavor = model.flavor();
        List<Definition> defs = new ArrayList<>();
        List<Use> uses = new ArrayList<>();
        Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int read = 0;
        int line = 0;
        int counted = 0;
        for (SqlStatement s : model.statements()) {
            // Tra un'istruzione e l'altra di solito c'è solo un a capo.
            for (int i = counted; i < s.start(); i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
            }
            // Quasi sempre il testo dell'istruzione è già quel tratto: la stessa stringa di prima,
            // con l'hash già calcolato. È diverso solo se il tratto finisce con spazi.
            String part = s.text().length() == s.end() - s.start() ? s.text() : text.substring(s.start(), s.end());
            Key key = new Key(flavor, part);
            Facts facts = cache.entries.get(key);
            if (facts == null) {
                facts = facts(part, s.text(), flavor);
                cache.entries.put(key, facts, facts.weight(part));
                read++;
            }
            int at = s.start();
            for (Definition d : facts.definitions()) {
                String value = expand(d.value(), values);
                values.put(d.name(), value);
                defs.add(new Definition(d.name(), value, d.start() + at, d.end() + at, d.line() + line));
            }
            for (Use u : facts.uses()) {
                uses.add(new Use(u.name(), u.start() + at, u.end() + at));
            }
            line += facts.newlines();
            counted = s.end();
        }
        uses.sort(java.util.Comparator.comparingInt(Use::start));
        return new Reading(new VariableTracker(defs, uses), read);
    }

    /** Le variabili di un'istruzione da sola: {@code part} è il suo tratto di testo, {@code stripped} il testo senza spazi ai bordi. */
    private static Facts facts(String part, String stripped, SqlFlavor flavor) {
        int newlines = 0;
        for (int i = 0; i < part.length(); i++) {
            if (part.charAt(i) == '\n') {
                newlines++;
            }
        }
        if (part.indexOf('@') < 0 && part.indexOf(':') < 0 && !part.contains("${")) {
            // Né comandi, né parametri, né riferimenti: è il caso di quasi tutte le istruzioni.
            return new Facts(newlines, List.of(), List.of());
        }
        List<Definition> defs = new ArrayList<>();
        List<Use> uses = new ArrayList<>();
        collect(part, flavor, List.of(new SqlStatement(stripped, 0, part.length())), null, defs, uses);
        return new Facts(newlines, List.copyOf(defs), List.copyOf(uses));
    }

    private static void references(String text, int start, int end, List<Use> out) {
        Matcher m = REFERENCE.matcher(text).region(start, Math.min(end, text.length()));
        while (m.find()) {
            out.add(new Use(m.group(1), m.start(), m.end()));
        }
    }

    private static String expand(String value, Map<String, String> values) {
        Matcher m = REFERENCE.matcher(value);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** @return le definizioni, nell'ordine del testo */
    public List<Definition> definitions() {
        return definitions;
    }

    /** @return gli usi, nell'ordine del testo */
    public List<Use> uses() {
        return uses;
    }

    /**
     * Le variabili definite prima di una posizione, con l'ultimo valore.
     *
     * @param offset la posizione
     * @return nome e valore, nell'ordine della prima definizione
     */
    public Map<String, String> visibleAt(int offset) {
        Map<String, String> out = new LinkedHashMap<>();
        Map<String, String> canonical = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Definition d : definitions) {
            if (d.end() <= offset) {
                String key = canonical.computeIfAbsent(d.name(), n -> n);
                out.put(key, d.value());
            }
        }
        return out;
    }

    /**
     * Il valore di una variabile in un punto dello script: quello dell'ultimo
     * {@code @set} prima.
     *
     * @param name il nome, senza distinguere le maiuscole
     * @param offset la posizione
     * @return il valore, vuoto se non è ancora definita
     */
    public Optional<String> valueAt(String name, int offset) {
        String value = null;
        for (Definition d : definitions) {
            if (d.end() <= offset && d.name().equalsIgnoreCase(name)) {
                value = d.value();
            }
        }
        return Optional.ofNullable(value);
    }

    /**
     * L'uso o la definizione sotto una posizione.
     *
     * @param offset la posizione
     * @return il nome della variabile, vuoto se lì non ce n'è
     */
    public Optional<Use> at(int offset) {
        for (Use u : uses) {
            if (offset >= u.start() && offset < u.end()) {
                return Optional.of(u);
            }
        }
        for (Definition d : definitions) {
            if (offset >= d.start() && offset < d.end()) {
                return Optional.of(new Use(d.name(), d.start(), d.end()));
            }
        }
        return Optional.empty();
    }

    /**
     * Il nome che si sta scrivendo dopo il dollaro e la graffa aperta, per il completamento.
     *
     * @param text il testo
     * @param caret il cursore
     * @return l'inizio del nome (dopo la graffa) e il prefisso scritto; vuoto se il cursore non è lì
     */
    public static Optional<Map.Entry<Integer, String>> openReference(String text, int caret) {
        int from = Math.max(0, caret - 128);
        String before = text.substring(from, caret);
        int nl = before.lastIndexOf('\n');
        Matcher m = OPEN_REFERENCE.matcher(nl < 0 ? before : before.substring(nl + 1));
        if (!m.find()) {
            return Optional.empty();
        }
        return Optional.of(Map.entry(caret - m.group(1).length(), m.group(1)));
    }
}
