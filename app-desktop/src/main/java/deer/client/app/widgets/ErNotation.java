package deer.client.app.widgets;

/** La notazione dei collegamenti del diagramma ER. */
public enum ErNotation {
    /**
     * Crow's foot (Information Engineering): zampa di gallina e cerchio sul
     * lato «molti», una o due barre sul lato «uno».
     */
    CROWS_FOOT,
    /**
     * Simile a IDEF1X: un pallino pieno sul lato figlio, un rombo vuoto sul
     * lato padre se la chiave esterna ammette {@code NULL}; linea continua per
     * le relazioni identificanti (la chiave esterna fa parte della chiave
     * primaria del figlio), tratteggiata per le altre.
     */
    IDEF1X
}
