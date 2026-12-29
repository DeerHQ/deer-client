package deer.client.app.sqleditor;

import deer.client.sql.ScriptFacts;
import deer.client.sql.ScriptFacts.StatementFacts;
import deer.client.sql.ScriptFactsCache;
import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlStatement;
import deer.client.sql.SqlSyntaxError;
import deer.client.sql.TableReference;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.check.Diagnostic;
import deer.client.sqltools.check.SemanticChecker;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Ciò che grammatica e controllo dei nomi hanno dato per ogni istruzione di
 * un documento, tenuto da un'analisi all'altra.
 *
 * <p>Con la sola {@link ScriptFactsCache}, dopo un tasto ogni istruzione si
 * cercava in cache, le sue posizioni si spostavano nello script e il
 * controllo con il catalogo si rifaceva: lavoro lineare nel numero delle
 * istruzioni anche se ne cambia una. Qui ogni istruzione tiene le sue
 * informazioni e i suoi problemi di tabelle e colonne con le posizioni
 * contate dal suo inizio, quindi non vanno spostati. Dopo una modifica si
 * ritrovano per confronto di riferimenti le istruzioni in testa e in coda che
 * il modello ha tenuto (lo stesso oggetto testo), e si rileggono solo quelle
 * in mezzo, dalla cache condivisa o dalla grammatica.
 *
 * <p>I problemi di tabelle e colonne dipendono dal catalogo: si tengono solo
 * se il catalogo dice la sua revisione ({@link CatalogView#revision()}), e
 * valgono finché catalogo, revisione e nomi impliciti sono gli stessi. Gli
 * errori di sintassi si mettono in fila a ogni analisi, con la stessa regola
 * di {@link SemanticChecker} (il primo di ogni istruzione), e costano quanto
 * gli errori, non quanto le istruzioni. Il risultato è uguale a quello di
 * {@link SemanticChecker#check} sullo script intero.
 */
final class GrammarDocument {
    /** Da che cosa dipendono i problemi di tabelle e colonne tenuti. */
    record Stamp(CatalogView catalog, long revision, Predicate<String> implicit) {
        boolean keepable() {
            return revision >= 0;
        }
    }

    /**
     * Un'istruzione del documento.
     *
     * @param text il testo dell'istruzione come la tiene il modello: si confronta per riferimento
     * @param part il tratto intero che lo splitter le assegna
     * @param relative le informazioni, con le posizioni contate dal suo inizio
     * @param schemas gli schemi nominati dalle sue tabelle
     * @param stamp ciò da cui dipende {@code checked}; {@code null} se non è calcolato
     * @param checked i problemi di tabelle e colonne, con le posizioni contate dal suo inizio
     */
    private record Entry(String text, String part, ScriptFacts relative, Set<String> schemas, Stamp stamp,
            List<Diagnostic> checked) {}

    /**
     * Che cosa ha dato l'analisi.
     *
     * @param diagnostics errori di sintassi e problemi di tabelle e colonne, nell'ordine del testo
     * @param schemas gli schemi nominati dalle tabelle
     * @param statements le istruzioni viste dalla grammatica
     * @param parsed le istruzioni che la grammatica ha dovuto leggere
     * @param reused le istruzioni del documento ritrovate senza cercarle in cache
     * @param checked le istruzioni di cui si sono controllati tabelle e colonne con il catalogo
     */
    record Outcome(List<Diagnostic> diagnostics, Set<String> schemas, int statements, int parsed, int reused,
            int checked) {}

    private static final Entry[] NONE = new Entry[0];

    private SqlFlavor flavor;
    private Entry[] entries = NONE;

    /**
     * Analizza il modello del testo per la grammatica.
     *
     * @param cache la cache condivisa delle istruzioni
     * @param model il modello del testo senza comandi né variabili; il dialetto deve valere per
     *     {@link ScriptFactsCache#byStatement(SqlFlavor)}
     * @param stamp catalogo, revisione e nomi impliciti di adesso
     * @param cancelled diventa vero quando il risultato non serve più
     * @return i problemi e gli schemi
     * @throws CancellationException se {@code cancelled} è diventato vero; il documento resta com'era
     */
    Outcome analyse(ScriptFactsCache cache, ScriptModel model, Stamp stamp, BooleanSupplier cancelled) {
        Entry[] old;
        synchronized (this) {
            old = model.flavor().equals(flavor) ? entries : NONE;
        }
        String text = model.text();
        List<SqlStatement> statements = model.statements();
        int n = statements.size();
        int limit = Math.min(n, old.length);
        int head = 0;
        while (head < limit && same(old[head], statements.get(head), text)) {
            head++;
        }
        int tail = 0;
        while (tail < limit - head && same(old[old.length - 1 - tail], statements.get(n - 1 - tail), text)) {
            tail++;
        }
        Entry[] next = new Entry[n];
        System.arraycopy(old, 0, next, 0, head);
        System.arraycopy(old, old.length - tail, next, n - tail, tail);
        int parsed = 0;
        for (int i = head; i < n - tail; i++) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            SqlStatement s = statements.get(i);
            String part = full(s) ? s.text() : text.substring(s.start(), s.end());
            ScriptFactsCache.Statement read = cache.statement(model.flavor(), part, cancelled);
            parsed += read.parsed() ? 1 : 0;
            next[i] = new Entry(s.text(), part, read.relative(), schemas(read.relative()), null, null);
        }
        // Tabelle e colonne con il catalogo di adesso: solo dove non è già fatto con lo stesso.
        SemanticChecker checker = null;
        int checked = 0;
        for (int i = 0; i < n; i++) {
            Entry e = next[i];
            if (e.stamp() != null && e.stamp().equals(stamp)) {
                continue;
            }
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            List<Diagnostic> found = List.of();
            if (hasNames(e.relative())) {
                if (checker == null) {
                    checker = new SemanticChecker(stamp.catalog(), stamp.implicit(), model.flavor());
                }
                // Senza gli errori: la sintassi si mette in fila dopo, su tutto lo script.
                found = checker.check(e.part(), new ScriptFacts(e.relative().statements(), List.of(),
                        e.relative().grammar()));
            }
            checked++;
            next[i] = new Entry(e.text(), e.part(), e.relative(), e.schemas(), stamp.keepable() ? stamp : null, found);
        }
        synchronized (this) {
            flavor = model.flavor();
            entries = next;
        }
        return assemble(text, statements, next, parsed, head + tail, checked);
    }

    /** Vero se l'istruzione è quella tenuta: lo stesso testo, e lo stesso tratto intorno. */
    private static boolean same(Entry e, SqlStatement s, String text) {
        if (e.text() != s.text()) {
            return false;
        }
        if (full(s)) {
            return e.part() == e.text();
        }
        return e.part().length() == s.end() - s.start() && text.regionMatches(s.start(), e.part(), 0, e.part().length());
    }

    /** Vero se il testo dell'istruzione è il suo tratto intero, senza spazi tolti. */
    private static boolean full(SqlStatement s) {
        return s.text().length() == s.end() - s.start();
    }

    private static boolean hasNames(ScriptFacts facts) {
        for (StatementFacts s : facts.statements()) {
            if (!s.tables().isEmpty() || !s.columns().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> schemas(ScriptFacts facts) {
        Set<String> out = null;
        for (StatementFacts s : facts.statements()) {
            for (TableReference t : s.tables()) {
                if (t.kind() == TableReference.Kind.TABLE && t.schema() != null) {
                    if (out == null) {
                        out = new HashSet<>();
                    }
                    out.add(t.schema());
                }
            }
        }
        return out == null ? Set.of() : out;
    }

    /**
     * I problemi nell'ordine di {@link SemanticChecker#check}: prima gli errori
     * di sintassi, poi tabelle e colonne istruzione per istruzione, e un
     * ordinamento stabile per posizione.
     */
    private static Outcome assemble(String text, List<SqlStatement> statements, Entry[] entries, int parsed,
            int reused, int checked) {
        List<Diagnostic> out = new ArrayList<>();
        Syntax syntax = new Syntax(text, statements, entries, out);
        Set<String> schemas = new HashSet<>();
        int count = 0;
        for (int k = 0; k < entries.length; k++) {
            Entry e = entries[k];
            count += e.relative().statements().size();
            if (!e.schemas().isEmpty()) {
                schemas.addAll(e.schemas());
            }
            for (SqlSyntaxError error : e.relative().errors()) {
                syntax.error(k, error);
            }
        }
        for (int k = 0; k < entries.length; k++) {
            List<Diagnostic> found = entries[k].checked();
            if (found.isEmpty()) {
                continue;
            }
            int base = statements.get(k).start();
            for (Diagnostic d : found) {
                out.add(new Diagnostic(d.start() + base, d.end() + base, d.severity(), d.rule(), d.args()));
            }
        }
        out.sort(java.util.Comparator.comparingInt(Diagnostic::start));
        return new Outcome(out, schemas, count, parsed, reused, checked);
    }

    /**
     * La regola degli errori di sintassi di {@link SemanticChecker}: si segnala
     * il primo errore di ogni istruzione della grammatica, e quelli dopo fino
     * alla sua fine si scartano. Lì un iteratore scorre tutte le istruzioni;
     * qui salta a quelle che possono contenere l'errore, cioè quelle del tratto
     * che lo contiene e del tratto prima.
     */
    private static final class Syntax {
        private final String text;
        private final List<SqlStatement> statements;
        private final Entry[] entries;
        private final List<Diagnostic> out;
        private int lastStatementEnd = -1;
        /** Dove sta l'iteratore: il tratto e l'istruzione della grammatica dentro il tratto. */
        private int entry;
        private int inner;

        Syntax(String text, List<SqlStatement> statements, Entry[] entries, List<Diagnostic> out) {
            this.text = text;
            this.statements = statements;
            this.entries = entries;
            this.out = out;
        }

        void error(int k, SqlSyntaxError relative) {
            int offset = relative.offset() + statements.get(k).start();
            if (offset < lastStatementEnd) {
                return;
            }
            int start = Math.min(offset, Math.max(0, text.length() - 1));
            int end = start;
            while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) {
                end++;
            }
            out.add(new Diagnostic(start, Math.max(end, start + 1), Diagnostic.Severity.ERROR, Diagnostic.SYNTAX,
                    List.of(relative.message())));
            lastStatementEnd = text.length();
            // Le istruzioni dei tratti prima di k - 1 finiscono prima dell'errore: l'iteratore le salterebbe.
            if (entry < k - 1) {
                entry = k - 1;
                inner = 0;
            }
            while (entry < entries.length) {
                int base = statements.get(entry).start();
                if (base > offset) {
                    // Da qui ogni istruzione comincia dopo l'errore: l'iteratore arriverebbe in fondo.
                    entry = entries.length;
                    inner = 0;
                    return;
                }
                List<StatementFacts> list = entries[entry].relative().statements();
                while (inner < list.size()) {
                    SqlStatement s = list.get(inner++).statement();
                    if (s.start() + base <= offset && offset <= s.end() + base) {
                        lastStatementEnd = s.end() + base + 1;
                        return;
                    }
                }
                entry++;
                inner = 0;
            }
        }
    }
}
