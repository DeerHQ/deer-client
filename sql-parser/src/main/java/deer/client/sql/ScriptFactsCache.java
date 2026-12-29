package deer.client.sql;

import deer.client.sql.ScriptFacts.ColumnUse;
import deer.client.sql.ScriptFacts.NameScope;
import deer.client.sql.ScriptFacts.StatementFacts;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Le informazioni di uno script ({@link SqlAnalyzer#facts(String)}) con una
 * cache per istruzione: dopo una modifica la grammatica rilegge solo le
 * istruzioni il cui testo è cambiato.
 *
 * <p>La chiave è il testo dell'istruzione, così come lo taglia
 * {@link SqlScriptSplitter}, insieme al dialetto. Il valore è ciò che
 * l'analisi ricava dall'albero ANTLR di quell'istruzione, e dei corpi tra
 * dollari che contiene, con le posizioni contate dal suo inizio. L'albero non
 * si tiene: nessuno lo legge dopo, e terrebbe vivi tutti i token. Quando
 * l'istruzione si ritrova in un'altra posizione le posizioni si spostano, e
 * il risultato è uguale a quello di {@link SqlAnalyzer#facts(String)} sullo
 * script intero.
 *
 * <p>Le informazioni dipendono solo dal testo e dal dialetto, non dal
 * catalogo: il catalogo entra dopo, nell'analisi semantica, che si rifà ogni
 * volta. La cache ha un peso massimo, stimato in byte: oltre, escono le
 * istruzioni usate meno di recente. Si può usare da più thread.
 */
public final class ScriptFactsCache {
    /** Le regole della grammatica tra due controlli dell'annullamento dentro una sola istruzione. */
    private static final int CANCEL_EVERY = 512;

    private final long maxWeight;
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(256, 0.75f, true);
    private long weight;
    private long hits;
    private long misses;

    /**
     * @param maxWeight il peso massimo, in byte stimati; zero per non tenere nulla
     */
    public ScriptFactsCache(long maxWeight) {
        if (maxWeight < 0) {
            throw new IllegalArgumentException("Peso massimo negativo: " + maxWeight);
        }
        this.maxWeight = maxWeight;
    }

    private record Key(SqlFlavor flavor, String text) {}

    private record Entry(ScriptFacts facts, long weight) {}

    /**
     * Quanto è piena la cache e quanto è servita.
     *
     * @param hits le istruzioni trovate in cache
     * @param misses le istruzioni analizzate dalla grammatica
     * @param entries le istruzioni tenute
     * @param weight il loro peso, in byte stimati
     */
    public record Stats(long hits, long misses, int entries, long weight) {}

    /**
     * Le informazioni di uno script e quanto è costato averle.
     *
     * @param facts le informazioni
     * @param parsed le istruzioni che la grammatica ha dovuto leggere, perché non erano in cache
     */
    public record Reading(ScriptFacts facts, int parsed) {}

    /**
     * Le informazioni di tutto lo script, uguali a quelle di
     * {@code SqlAnalyzer.forFlavor(flavor).facts(script)}.
     *
     * @param script il testo
     * @param flavor il dialetto
     * @param cancelled diventa vero quando il risultato non serve più: si guarda a ogni
     *     istruzione, e ogni tanto dentro un'istruzione lunga
     * @return le informazioni
     * @throws CancellationException se {@code cancelled} è diventato vero; ciò che è già
     *     analizzato resta in cache
     */
    public ScriptFacts facts(String script, SqlFlavor flavor, BooleanSupplier cancelled) {
        return read(script, flavor, cancelled).facts();
    }

    /**
     * Come {@link #facts(String, SqlFlavor, BooleanSupplier)}, e dice quante istruzioni ha letto la grammatica.
     *
     * @param script il testo
     * @param flavor il dialetto
     * @param cancelled diventa vero quando il risultato non serve più
     * @return le informazioni e il conto delle istruzioni lette
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public Reading read(String script, SqlFlavor flavor, BooleanSupplier cancelled) {
        return read(script, flavor, null, cancelled);
    }

    /**
     * Come {@link #read(String, SqlFlavor, BooleanSupplier)}, con le istruzioni già divise:
     * lo script non si divide un'altra volta, e un'istruzione rimasta uguale si ritrova senza
     * ricopiarne il testo.
     *
     * @param model il modello dello script
     * @param cancelled diventa vero quando il risultato non serve più
     * @return le informazioni e il conto delle istruzioni lette
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public Reading read(ScriptModel model, BooleanSupplier cancelled) {
        return read(model.text(), model.flavor(), model.statements(), cancelled);
    }

    private Reading read(String script, SqlFlavor flavor, List<SqlStatement> split, BooleanSupplier cancelled) {
        SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
        if (!(analyzer instanceof AntlrSqlAnalyzer antlr)) {
            // Senza grammatica non c'è un albero da tenere: il lexer scritto a mano legge tutto.
            ScriptFacts facts = analyzer.facts(script);
            return new Reading(facts, facts.statements().size());
        }
        GrammarFacts grammar = new GrammarFacts(antlr);
        List<StatementFacts> statements = new ArrayList<>();
        List<SqlSyntaxError> errors = new ArrayList<>();
        int parsed = 0;
        // Le istruzioni già divise valgono solo se le ha divise lo stesso dialetto dell'analizzatore.
        boolean given = split != null && antlr.flavor.equals(flavor);
        for (SqlStatement s : given ? split : antlr.splitter.split(script)) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            // Quasi sempre il testo dell'istruzione è già quel tratto: la stessa stringa di prima,
            // con l'hash già calcolato. È diverso solo se il tratto finisce con spazi.
            String part = s.text().length() == s.end() - s.start() ? s.text() : script.substring(s.start(), s.end());
            Key key = new Key(antlr.flavor, part);
            ScriptFacts relative = cached(key);
            if (relative == null) {
                relative = grammar.single(key.text(), cancelled, CANCEL_EVERY);
                store(key, relative);
                parsed++;
            }
            append(relative, s.start(), statements, errors);
        }
        return new Reading(new ScriptFacts(statements, errors, true), parsed);
    }

    /**
     * Vero se le informazioni di uno script in questo dialetto si possono
     * avere un'istruzione alla volta con {@link #statement}: il dialetto ha
     * una grammatica, e la grammatica divide lo script come
     * {@link ScriptModel} in quel dialetto.
     *
     * @param flavor il dialetto
     * @return vero se {@link #statement} vale per questo dialetto
     */
    public static boolean byStatement(SqlFlavor flavor) {
        return SqlAnalyzer.forFlavor(flavor) instanceof AntlrSqlAnalyzer antlr && antlr.flavor.equals(flavor);
    }

    /**
     * Le informazioni di una sola istruzione, con le posizioni contate dal suo
     * inizio: dalla cache, o dalla grammatica se non c'è. Spostate dove
     * l'istruzione sta e messe in fila, sono quelle di {@link #read(ScriptModel, BooleanSupplier)}.
     *
     * @param flavor il dialetto, per cui {@link #byStatement(SqlFlavor)} è vero
     * @param part il testo dell'istruzione, l'intero tratto che lo splitter le assegna
     * @param cancelled diventa vero quando il risultato non serve più
     * @return le informazioni e se la grammatica ha dovuto leggerla
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public Statement statement(SqlFlavor flavor, String part, BooleanSupplier cancelled) {
        if (!(SqlAnalyzer.forFlavor(flavor) instanceof AntlrSqlAnalyzer antlr) || !antlr.flavor.equals(flavor)) {
            throw new IllegalArgumentException("Il dialetto non si legge per istruzione: " + flavor);
        }
        Key key = new Key(antlr.flavor, part);
        ScriptFacts relative = cached(key);
        if (relative != null) {
            return new Statement(relative, false);
        }
        relative = new GrammarFacts(antlr).single(part, cancelled, CANCEL_EVERY);
        store(key, relative);
        return new Statement(relative, true);
    }

    /**
     * Le informazioni di un'istruzione.
     *
     * @param relative le informazioni, con le posizioni contate dall'inizio dell'istruzione
     * @param parsed vero se la grammatica l'ha dovuta leggere, perché non era in cache
     */
    public record Statement(ScriptFacts relative, boolean parsed) {}

    /** @return quanto è piena la cache e quanto è servita finora */
    public synchronized Stats stats() {
        return new Stats(hits, misses, entries.size(), weight);
    }

    /** Svuota la cache; i conteggi restano. */
    public synchronized void clear() {
        entries.clear();
        weight = 0;
    }

    private synchronized ScriptFacts cached(Key key) {
        Entry e = entries.get(key);
        if (e == null) {
            misses++;
            return null;
        }
        hits++;
        return e.facts();
    }

    private synchronized void store(Key key, ScriptFacts facts) {
        Entry entry = new Entry(facts, weigh(key.text(), facts));
        if (entry.weight() > maxWeight) {
            return;
        }
        Entry old = entries.put(key, entry);
        if (old != null) {
            weight -= old.weight();
        }
        weight += entry.weight();
        Iterator<Map.Entry<Key, Entry>> eldest = entries.entrySet().iterator();
        while (weight > maxWeight && eldest.hasNext()) {
            weight -= eldest.next().getValue().weight();
            eldest.remove();
        }
    }

    // --- Peso ---------------------------------------------------------------------------------

    /** Una stima per eccesso dei byte che un'istruzione tiene: il testo, due volte, e i record. */
    private static long weigh(String text, ScriptFacts facts) {
        long[] bytes = {96 + 4L * text.length()};
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        for (StatementFacts s : facts.statements()) {
            bytes[0] += 96;
            for (TableReference t : s.tables()) {
                weigh(t, seen, bytes);
            }
            for (ColumnUse c : s.columns()) {
                bytes[0] += 96 + 48L * c.parts().size() + 8L * c.scopes().size();
                for (NameScope n : c.scopes()) {
                    if (seen.put(n, Boolean.TRUE) == null) {
                        bytes[0] += 96 + 48L * (n.usingColumns().size() + n.outputAliases().size());
                        for (TableReference t : n.sources()) {
                            weigh(t, seen, bytes);
                        }
                    }
                }
            }
        }
        for (SqlSyntaxError e : facts.errors()) {
            bytes[0] += 64 + 2L * e.message().length();
        }
        return bytes[0];
    }

    private static void weigh(TableReference t, IdentityHashMap<Object, Boolean> seen, long[] bytes) {
        if (seen.put(t, Boolean.TRUE) != null) {
            bytes[0] += 8;
            return;
        }
        bytes[0] += 160 + 48L * t.columns().size();
        for (TableReference e : t.expands()) {
            weigh(e, seen, bytes);
        }
    }

    // --- Posizioni ----------------------------------------------------------------------------

    /** Aggiunge le informazioni di un'istruzione, spostate dove l'istruzione sta nello script. */
    private static void append(ScriptFacts relative, int offset, List<StatementFacts> statements,
            List<SqlSyntaxError> errors) {
        if (offset == 0) {
            statements.addAll(relative.statements());
            errors.addAll(relative.errors());
            return;
        }
        Shift shift = new Shift(offset);
        for (StatementFacts s : relative.statements()) {
            statements.add(shift.statement(s));
        }
        for (SqlSyntaxError e : relative.errors()) {
            errors.add(new SqlSyntaxError(e.offset() + offset, e.message()));
        }
    }

    /** Sposta le posizioni di un'istruzione; una sorgente o un ambito condiviso si sposta una volta sola. */
    private static final class Shift {
        private final int offset;
        private final IdentityHashMap<TableReference, TableReference> tables = new IdentityHashMap<>();
        private final IdentityHashMap<NameScope, NameScope> scopes = new IdentityHashMap<>();

        Shift(int offset) {
            this.offset = offset;
        }

        StatementFacts statement(StatementFacts s) {
            SqlStatement st = s.statement();
            List<ColumnUse> columns = new ArrayList<>(s.columns().size());
            for (ColumnUse c : s.columns()) {
                List<NameScope> shifted = new ArrayList<>(c.scopes().size());
                for (NameScope n : c.scopes()) {
                    shifted.add(scope(n));
                }
                columns.add(new ColumnUse(c.parts(), c.start() + offset, c.end() + offset, shifted));
            }
            return new StatementFacts(new SqlStatement(st.text(), st.start() + offset, st.end() + offset),
                    tables(s.tables()), columns);
        }

        private NameScope scope(NameScope n) {
            NameScope known = scopes.get(n);
            if (known == null) {
                known = new NameScope(tables(n.sources()), n.usingColumns(), n.natural(), n.outputAliases());
                scopes.put(n, known);
            }
            return known;
        }

        private List<TableReference> tables(List<TableReference> list) {
            if (list.isEmpty()) {
                return list;
            }
            List<TableReference> out = new ArrayList<>(list.size());
            for (TableReference t : list) {
                out.add(table(t));
            }
            return out;
        }

        private TableReference table(TableReference t) {
            TableReference known = tables.get(t);
            if (known == null) {
                known = new TableReference(t.schema(), t.name(), t.alias(), t.kind(), t.columns(),
                        tables(t.expands()), t.start() + offset, t.nameEnd() + offset, t.end() + offset, t.aliasSql());
                tables.put(t, known);
            }
            return known;
        }
    }
}
