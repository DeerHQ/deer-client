package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.util.List;

/**
 * Un problema letto nel piano di una query, con ciò che si propone di fare.
 * Il testo per chi legge lo scrive l'interfaccia, da {@link #kind()} e dai
 * numeri; qui ci sono solo i fatti.
 *
 * @param kind il tipo di problema
 * @param step il passo del piano che lo mostra
 * @param table la tabella interessata, {@code null} se il passo non ne legge una
 * @param tableRows le righe della tabella secondo le statistiche, {@code -1} se non si sanno
 * @param rowsIn per {@link Kind#FULL_SCAN} le righe lette; per
 *     {@link Kind#WRONG_ESTIMATE} le righe che il motore si aspettava; per
 *     {@link Kind#DISK_SORT} le righe ordinate; per {@link Kind#NESTED_LOOP}
 *     quante volte il lato interno è stato ripetuto
 * @param rowsOut per {@link Kind#FULL_SCAN} le righe tenute; per
 *     {@link Kind#WRONG_ESTIMATE} le righe uscite davvero; per
 *     {@link Kind#DISK_SORT} i kilobyte usati, {@code -1} se il piano non li
 *     dice; per {@link Kind#NESTED_LOOP} le righe ripassate a ogni ripetizione
 * @param columns le colonne dell'indice proposto, vuote se non se ne propone uno
 * @param index il nome proposto per l'indice, vuoto se non se ne propone uno
 * @param existingIndex un indice che la tabella ha già su quelle colonne e che il motore non ha usato, vuoto se non c'è
 * @param script l'istruzione proposta (l'indice, o l'aggiornamento delle
 *     statistiche), da mostrare e mai da eseguire da sola; vuota se non c'è
 * @param createsIndex vero se {@code script} crea un indice
 * @param detail il dato del motore che sostiene la segnalazione, vuoto se bastano i numeri
 */
public record QueryAdvice(Kind kind, PlanStep step, MetaNode table, long tableRows, double rowsIn, double rowsOut,
        List<String> columns, String index, String existingIndex, String script, boolean createsIndex,
        String detail) {

    /** I tipi di problema. */
    public enum Kind {
        /** Una tabella grande letta tutta per tenerne poche righe. */
        FULL_SCAN,
        /** Il motore si aspettava un numero di righe molto diverso da quello vero. */
        WRONG_ESTIMATE,
        /** Un ordinamento che non è stato in memoria ed è finito su disco. */
        DISK_SORT,
        /** Un join annidato che ripassa molte volte le righe di una tabella senza un indice. */
        NESTED_LOOP,
        /** Un operatore che da solo vale la parte maggiore del costo. */
        EXPENSIVE_OPERATOR,
        /** Una conversione di tipo implicita. */
        IMPLICIT_CONVERSION,
        /** Colonne senza statistiche. */
        MISSING_STATISTICS,
        /** Un join o un raggruppamento finito su disco. */
        SPILL,
        /** Un indice che il server dice mancante. */
        MISSING_INDEX
    }

    /** Copia le colonne e normalizza i testi. */
    public QueryAdvice {
        columns = columns == null ? List.of() : List.copyOf(columns);
        index = index == null ? "" : index;
        existingIndex = existingIndex == null ? "" : existingIndex;
        script = script == null ? "" : script;
        detail = detail == null ? "" : detail;
    }

    /** Un problema che i numeri bastano a sostenere. */
    public QueryAdvice(Kind kind, PlanStep step, MetaNode table, long tableRows, double rowsIn, double rowsOut,
            List<String> columns, String index, String existingIndex, String script, boolean createsIndex) {
        this(kind, step, table, tableRows, rowsIn, rowsOut, columns, index, existingIndex, script, createsIndex, "");
    }
}
