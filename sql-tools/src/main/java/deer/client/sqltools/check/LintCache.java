package deer.client.sqltools.check;

import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementCache;

/**
 * Ciò che il linter ha letto di ogni istruzione, da un'analisi all'altra:
 * dopo un tasto {@link SqlLinter#lintMasked(deer.client.sql.ScriptModel, LintCache,
 * java.util.function.BooleanSupplier)} rilegge i token della sola istruzione
 * cambiata.
 *
 * <p>La chiave è il testo dell'istruzione insieme a ciò che la precede fino
 * all'istruzione di prima (lì stanno i commenti {@code lint:ignore} che
 * valgono per lei), al dialetto e a ciò che il lexer ricorda della riga. Il
 * valore sono gli avvisi di tutte le regole, con le posizioni contate
 * dall'inizio di quel tratto, e le regole che i suoi commenti spengono. Le
 * regole accese e il catalogo non entrano: si applicano ogni volta agli
 * avvisi tenuti, quindi una preferenza o un catalogo che cambiano non hanno
 * nulla da invalidare. Oltre il peso massimo, stimato in byte, escono le
 * istruzioni usate meno di recente. Si può usare da più thread.
 */
public final class LintCache {
    private final StatementCache<Key, SqlLinter.StatementLint> entries;

    /**
     * @param maxWeight il peso massimo, in byte stimati; zero per non tenere nulla
     */
    public LintCache(long maxWeight) {
        this.entries = new StatementCache<>(maxWeight);
    }

    /**
     * Da che cosa dipende ciò che il linter legge di un'istruzione.
     *
     * @param flavor il dialetto
     * @param lineStart vero se il tratto comincia a inizio riga, dove il dialetto lo guarda
     * @param gap il testo tra la fine dell'istruzione di prima e l'inizio di questa
     * @param text il testo dell'istruzione
     */
    record Key(SqlFlavor flavor, boolean lineStart, String gap, String text) {}

    SqlLinter.StatementLint get(Key key) {
        return entries.get(key);
    }

    void put(Key key, SqlLinter.StatementLint lint) {
        long bytes = 160 + 2L * (key.gap().length() + key.text().length());
        for (SqlLinter.Finding f : lint.findings()) {
            bytes += f.condition() == null ? 120 : 520;
        }
        entries.put(key, lint, bytes);
    }

    /** @return quanto è piena la cache e quanto è servita finora */
    public StatementCache.Stats stats() {
        return entries.stats();
    }

    /** Svuota la cache; i conteggi restano. */
    public void clear() {
        entries.clear();
    }
}
