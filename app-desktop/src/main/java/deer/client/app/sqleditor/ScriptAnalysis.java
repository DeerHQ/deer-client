package deer.client.app.sqleditor;

import deer.client.sql.ScriptFacts;
import deer.client.sql.ScriptFactsCache;
import deer.client.sql.ScriptModel;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementCache;
import deer.client.sql.TableReference;
import deer.client.sql.TsqlChecker;
import deer.client.sql.TsqlProblem;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.check.Diagnostic;
import deer.client.sqltools.check.LintCache;
import deer.client.sqltools.check.SemanticChecker;
import deer.client.sqltools.check.SqlLinter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * L'analisi di uno script mentre si scrive, senza interfaccia: variabili,
 * errori di sintassi, tabelle e colonne sconosciute o ambigue, linter.
 *
 * <p>{@link #run} tiene per ogni istruzione ciò che la grammatica ne ha
 * ricavato ({@link ScriptFactsCache}), gli avvisi del linter
 * ({@link LintCache}) e le variabili ({@link VariableTracker.Cache}): dopo un
 * tasto grammatica, linter e variabili rileggono solo l'istruzione cambiata,
 * e si può smettere a metà quando il testo cambia ancora. Con un
 * {@link Models} non divide nemmeno lo script: le istruzioni vengono dal
 * modello dell'editor, e dopo un tasto si rileggono solo quelle attorno alla
 * modifica. Il {@link Models} tiene anche, per ogni istruzione, ciò
 * che la grammatica e il controllo con il catalogo ne hanno dato
 * ({@link GrammarDocument}): dopo un tasto le altre istruzioni non si cercano
 * più in cache, non si spostano e non si ricontrollano. {@link #full} rifà tutto da capo: è il
 * riferimento, e i due danno sempre gli stessi problemi. Il catalogo non
 * entra nella cache: tabelle e colonne si controllano ogni volta con quello
 * di adesso.
 */
public final class ScriptAnalysis {
    /** Il peso massimo della cache dell'applicazione: 64 MB stimati, o un sedicesimo della memoria se è meno. */
    private static final ScriptAnalysis SHARED = new ScriptAnalysis(
            Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 16));

    private final ScriptFactsCache cache;
    private final LintCache lintCache;
    private final VariableTracker.Cache variableCache;

    /**
     * @param maxWeight il peso massimo della cache delle istruzioni della grammatica, in byte
     *     stimati; quella del linter ne può pesare un quarto in più e quella delle variabili un ottavo
     */
    public ScriptAnalysis(long maxWeight) {
        this.cache = new ScriptFactsCache(maxWeight);
        this.lintCache = new LintCache(maxWeight / 4);
        this.variableCache = new VariableTracker.Cache(maxWeight / 8);
    }

    /**
     * L'analisi condivisa da tutti gli editor: un'istruzione già vista in una scheda non si rilegge in un'altra.
     *
     * @return l'analisi dell'applicazione
     */
    public static ScriptAnalysis shared() {
        return SHARED;
    }

    /** @return quanto è piena la cache delle istruzioni e quanto è servita */
    public ScriptFactsCache.Stats cacheStats() {
        return cache.stats();
    }

    /** @return quanto è piena la cache del linter e quanto è servita */
    public StatementCache.Stats lintCacheStats() {
        return lintCache.stats();
    }

    /** @return quanto è piena la cache delle variabili e quanto è servita */
    public StatementCache.Stats variableCacheStats() {
        return variableCache.stats();
    }

    /**
     * Che cosa analizzare.
     *
     * @param text il testo dell'editor
     * @param flavor il dialetto
     * @param catalog il catalogo, con ciò che è già caricato
     * @param implicit vero per i nomi che il motore conosce senza catalogo
     * @param semantic vero per l'analisi di sintassi, tabelle e colonne
     * @param rules le regole del linter accese
     */
    public record Request(String text, SqlFlavor flavor, CatalogView catalog, Predicate<String> implicit,
            boolean semantic, Set<SqlLinter.Rule> rules) {}

    /**
     * Che cosa ha trovato l'analisi.
     *
     * @param diagnostics i problemi, nell'ordine del testo
     * @param variables le variabili dello script; {@code null} se l'analisi non è riuscita
     * @param schemas gli schemi nominati dalle tabelle
     * @param statements le istruzioni viste dalla grammatica
     * @param parsed le istruzioni dello script che la grammatica ha dovuto leggere, perché non erano in cache
     * @param linted le istruzioni di cui il linter ha dovuto leggere i token; -1 per l'analisi
     *     completa, che non le conta
     * @param tracked le istruzioni in cui si sono dovute cercare le variabili; -1 per l'analisi completa
     * @param reused le istruzioni che il documento aveva già, ritrovate senza cercarle nella cache
     * @param checked le istruzioni di cui si sono controllati tabelle e colonne con il catalogo
     */
    public record Result(List<Diagnostic> diagnostics, VariableTracker variables, Set<String> schemas,
            int statements, int parsed, int linted, int tracked, int reused, int checked) {}

    /**
     * Le istruzioni di un documento tra un'analisi e l'altra: una per editor.
     * L'analisi legge tre testi: quello dell'editor per le variabili, quello
     * senza comandi né variabili per la grammatica e quello senza comandi per
     * il linter. Quando lo script non ha comandi né variabili sono lo stesso
     * testo e un modello solo; altrimenti ognuno ha il suo, aggiornato
     * rileggendo solo le istruzioni attorno alla modifica. Si può usare da
     * più thread.
     */
    public static final class Models {
        /** Ciò che grammatica e catalogo hanno dato per ogni istruzione, da un'analisi all'altra. */
        private final GrammarDocument document = new GrammarDocument();
        private ScriptModel raw;
        private ScriptModel grammar;
        private ScriptModel lint;

        /**
         * Il modello che l'editor ha già: l'analisi non divide il testo un'altra volta.
         *
         * @param model il modello del testo dell'editor
         */
        public synchronized void offer(ScriptModel model) {
            raw = model;
        }

        private synchronized ScriptModel raw(String text, SqlFlavor flavor) {
            raw = ScriptModel.next(raw, text, flavor);
            return raw;
        }

        private synchronized ScriptModel grammar(String masked, ScriptModel rawModel) {
            if (masked.equals(rawModel.text())) {
                return rawModel;
            }
            grammar = ScriptModel.next(grammar, masked, rawModel.flavor());
            return grammar;
        }

        private synchronized ScriptModel lint(String masked, ScriptModel rawModel) {
            if (masked.equals(rawModel.text())) {
                return rawModel;
            }
            lint = ScriptModel.next(lint, masked, rawModel.flavor());
            return lint;
        }
    }

    /**
     * L'analisi con la cache: la grammatica legge solo le istruzioni che non ha già visto.
     *
     * @param request che cosa analizzare
     * @param cancelled diventa vero quando il risultato non serve più, per esempio perché il
     *     testo è cambiato: si guarda tra una fase e l'altra e a ogni istruzione
     * @return che cosa ha trovato, uguale a {@link #full(Request)}
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public Result run(Request request, BooleanSupplier cancelled) {
        return run(request, new Models(), cancelled);
    }

    /**
     * Come {@link #run(Request, BooleanSupplier)}, con le istruzioni del documento tenute da
     * un'analisi all'altra: lo script non si divide da capo.
     *
     * @param request che cosa analizzare
     * @param models le istruzioni del documento, le stesse a ogni analisi dello stesso editor
     * @param cancelled diventa vero quando il risultato non serve più
     * @return che cosa ha trovato, uguale a {@link #full(Request)}
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public Result run(Request request, Models models, BooleanSupplier cancelled) {
        String text = request.text();
        SqlFlavor flavor = request.flavor();
        List<Diagnostic> found = new ArrayList<>();
        VariableTracker vars;
        Set<String> schemas = new HashSet<>();
        int statements = 0;
        int parsed = 0;
        int linted = 0;
        int tracked = 0;
        int reused = 0;
        int checked = 0;
        try {
            ScriptModel raw = models.raw(text, flavor);
            VariableTracker.Reading tracking = VariableTracker.of(raw, variableCache);
            vars = tracking.variables();
            tracked = tracking.read();
            if (request.semantic()) {
                check(cancelled);
                String masked = maskScript(text);
                ScriptModel grammar = models.grammar(masked, raw);
                if (ScriptFactsCache.byStatement(flavor)) {
                    // Le istruzioni tenute dal documento: si rilegge e si ricontrolla solo il tratto cambiato.
                    CatalogView catalog = request.catalog() == null ? CatalogView.EMPTY : request.catalog();
                    GrammarDocument.Outcome outcome = models.document.analyse(cache, grammar,
                            new GrammarDocument.Stamp(catalog, catalog.revision(), request.implicit()), cancelled);
                    statements = outcome.statements();
                    parsed = outcome.parsed();
                    reused = outcome.reused();
                    checked = outcome.checked();
                    for (Diagnostic d : outcome.diagnostics()) {
                        if (!d.rule().equals(Diagnostic.SYNTAX) || !nearReference(text, d.start())) {
                            found.add(d);
                        }
                    }
                    schemas.addAll(outcome.schemas());
                } else {
                    ScriptFactsCache.Reading reading = cache.read(grammar, cancelled);
                    statements = reading.facts().statements().size();
                    parsed = reading.parsed();
                    checked = statements;
                    check(cancelled);
                    semantic(request, masked, reading.facts(), found, schemas);
                }
            }
            if (request.semantic()) {
                tsql(request, found);
            }
            if (!request.rules().isEmpty()) {
                check(cancelled);
                SqlLinter.Reading lint = new SqlLinter(request.rules(), request.catalog())
                        .lintMasked(models.lint(SqlLinter.maskCommands(text), raw), lintCache, cancelled);
                found.addAll(lint.diagnostics());
                linted = lint.read();
            }
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ScriptAnalysis.class).debug("Analisi non riuscita", e);
            vars = null;
        }
        found.sort(Comparator.comparingInt(Diagnostic::start));
        return new Result(found, vars, schemas, statements, parsed, linted, tracked, reused, checked);
    }

    /**
     * L'analisi completa, da capo e senza cache.
     *
     * @param request che cosa analizzare
     * @return che cosa ha trovato
     */
    public static Result full(Request request) {
        BooleanSupplier cancelled = () -> false;
        String text = request.text();
        List<Diagnostic> found = new ArrayList<>();
        VariableTracker vars;
        Set<String> schemas = new HashSet<>();
        int statements = 0;
        int parsed = 0;
        try {
            vars = VariableTracker.of(text, request.flavor());
            if (request.semantic()) {
                check(cancelled);
                String masked = maskScript(text);
                ScriptFacts facts = SqlAnalyzer.forFlavor(request.flavor()).facts(masked);
                statements = facts.statements().size();
                parsed = statements;
                check(cancelled);
                semantic(request, masked, facts, found, schemas);
                tsql(request, found);
            }
            if (!request.rules().isEmpty()) {
                check(cancelled);
                found.addAll(new SqlLinter(request.rules(), request.catalog()).lint(text, request.flavor(),
                        cancelled));
            }
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ScriptAnalysis.class).debug("Analisi non riuscita", e);
            vars = null;
        }
        found.sort(Comparator.comparingInt(Diagnostic::start));
        return new Result(found, vars, schemas, statements, parsed, -1, -1, 0, statements);
    }

    /** I problemi di sintassi, tabelle e colonne, con il catalogo di adesso, e gli schemi nominati. */
    private static void semantic(Request request, String masked, ScriptFacts facts, List<Diagnostic> found,
            Set<String> schemas) {
        String text = request.text();
        for (Diagnostic d : new SemanticChecker(request.catalog(), request.implicit(), request.flavor()).check(masked, facts)) {
            if (!d.rule().equals(Diagnostic.SYNTAX) || !nearReference(text, d.start())) {
                found.add(d);
            }
        }
        for (ScriptFacts.StatementFacts s : facts.statements()) {
            for (TableReference t : s.tables()) {
                if (t.kind() == TableReference.Kind.TABLE && t.schema() != null) {
                    schemas.add(t.schema());
                }
            }
        }
    }

    /** Il controllo del T-SQL, per cui non c'è una grammatica: legge il testo dell'editor. */
    private static void tsql(Request request, List<Diagnostic> found) {
        if (!SqlFlavor.SQLSERVER.equals(request.flavor())) {
            return;
        }
        for (TsqlProblem p : TsqlChecker.check(request.text())) {
            found.add(new Diagnostic(p.start(), p.end(),
                    p.certain() ? Diagnostic.Severity.ERROR : Diagnostic.Severity.INFO, Diagnostic.TSQL,
                    List.of(p.code().name(), p.detail())));
        }
    }

    private static void check(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new CancellationException();
        }
    }

    /**
     * Il testo per l'analisi: le righe dei comandi ({@code @set}...) diventano
     * spazi e ogni {@code ${nome}} una stringa della stessa lunghezza, così le
     * posizioni restano quelle dell'editor.
     *
     * @param text il testo dell'editor
     * @return il testo da analizzare
     */
    public static String maskScript(String text) {
        if (text.indexOf('@') < 0 && !text.contains("${")) {
            // Niente comandi né variabili: è già il testo da analizzare, e il suo modello è quello dell'editor.
            return text;
        }
        StringBuilder out = new StringBuilder(text);
        int lineStart = 0;
        while (lineStart <= text.length()) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = text.length();
            }
            if (text.substring(lineStart, lineEnd).strip().startsWith("@")) {
                for (int i = lineStart; i < lineEnd; i++) {
                    out.setCharAt(i, ' ');
                }
            }
            lineStart = lineEnd + 1;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\$\\{[A-Za-z_][A-Za-z0-9_.]*}").matcher(text);
        while (m.find()) {
            int len = m.end() - m.start();
            out.replace(m.start(), m.end(), "'" + "v".repeat(len - 3) + "' ");
        }
        return out.toString();
    }

    /** Vero se l'istruzione intorno alla posizione usa una variabile: il testo vero arriva solo all'esecuzione. */
    private static boolean nearReference(String text, int at) {
        int from = text.lastIndexOf(';', Math.max(0, Math.min(at, text.length()) - 1)) + 1;
        int to = text.indexOf(';', Math.min(at, text.length()));
        return text.substring(from, to < 0 ? text.length() : to).contains("${");
    }
}
