package deer.client.sql;

/**
 * Analizza l'istruzione sotto il cursore: che cosa fa, quali tabelle nomina
 * e che cosa ci si aspetta al cursore, per l'autocompletamento.
 *
 * <p>I dialetti con una grammatica ANTLR4 (vedi ADR 0005) hanno un'analisi
 * completa; gli altri usano il lexer scritto a mano e restituiscono un
 * contesto {@link CompletionContext.Kind#UNKNOWN}, che lascia decidere al
 * chiamante. Si analizza solo l'istruzione che contiene il cursore, così la
 * chiamata resta veloce anche a ogni tasto. Le implementazioni non hanno
 * stato e si possono condividere tra thread.
 */
public interface SqlAnalyzer {
    /**
     * L'analisi dell'istruzione sotto il cursore.
     *
     * @param script il testo dell'editor, anche con più istruzioni
     * @param caret la posizione del cursore, tra 0 e {@code script.length()}
     * @return l'analisi; mai {@code null}
     */
    SqlAnalysis analyze(String script, int caret);

    /**
     * Vero se l'analizzatore ha una grammatica e capisce la struttura delle istruzioni.
     *
     * @return vero per i dialetti con una grammatica
     */
    boolean hasGrammar();

    /**
     * Le informazioni di tutto lo script per l'analisi semantica: tabelle,
     * colonne con i loro ambiti ed errori di sintassi. Costa più di
     * {@link #analyze(String, int)}: si chiama fuori dal thread
     * dell'interfaccia, dopo una pausa nella scrittura.
     *
     * @param script il testo dell'editor
     * @return le informazioni; vuote se l'analizzatore non ne dà
     */
    default ScriptFacts facts(String script) {
        return ScriptFacts.EMPTY;
    }

    /**
     * L'analizzatore del dialetto: con la grammatica, se il dialetto ne ha una,
     * altrimenti con il lexer scritto a mano.
     *
     * @param flavor il dialetto
     * @return l'analizzatore, condiviso
     */
    static SqlAnalyzer forFlavor(SqlFlavor flavor) {
        return AntlrSqlAnalyzer.forFlavor(flavor);
    }
}
