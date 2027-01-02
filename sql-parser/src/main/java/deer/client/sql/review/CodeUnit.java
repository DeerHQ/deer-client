package deer.client.sql.review;

import java.util.List;

/** Una routine (o un blocco) letta dal codice, con le sue metriche. */
public interface CodeUnit {
    /** Un tratto di testo. */
    record Range(int start, int end) {}

    /**
     * @param lines le righe con del codice
     * @param complexity la complessità ciclomatica
     * @param depth la massima profondità dei blocchi
     */
    record Metrics(int lines, int complexity, int depth) {}

    String name();

    String kind();

    int start();

    int end();

    Metrics metrics();

    /** Le istruzioni SQL scritte nel codice. */
    List<Range> sql();

    /** I nomi di variabili e parametri dichiarati qui: nel SQL estratto sono valori, non colonne. */
    default java.util.Set<String> variables() {
        return java.util.Set.of();
    }
}
