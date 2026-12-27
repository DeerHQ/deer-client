package deer.client.app.widgets;

/** Come {@link ValueViewer} mostra un valore. */
public enum ValueMode {
    /** Testo semplice. */
    TEXT,
    /** JSON indentato. */
    JSON,
    /** XML indentato. */
    XML,
    /** Dump esadecimale. */
    HEX,
    /** Immagine PNG, JPEG, GIF o BMP. */
    IMAGE,
    /** Le pagine di un PDF. */
    PDF,
    /** JSON ad albero, con i percorsi e la modifica dei nodi. */
    TREE,
    /** Anteprima HTML in sola lettura, ripulita. */
    HTML
}
