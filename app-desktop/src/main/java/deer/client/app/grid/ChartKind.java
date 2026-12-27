package deer.client.app.grid;

/** I tipi di grafico del pannello «Grafico». */
public enum ChartKind {
    /** Barre per categoria. */
    BAR,
    /** Linee per categoria. */
    LINE,
    /** Aree per categoria. */
    AREA,
    /** Torta: la prima serie, una fetta per categoria. */
    PIE,
    /** Dispersione: coppie di numeri, senza aggregazione. */
    SCATTER,
    /** Serie temporale: l'asse X è una data o un istante. */
    TIME_SERIES;

    /** Vero se l'asse X è fatto di categorie (testi). */
    public boolean categorical() {
        return this == BAR || this == LINE || this == AREA || this == PIE;
    }
}
