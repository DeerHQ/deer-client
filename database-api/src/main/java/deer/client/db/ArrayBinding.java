package deer.client.db;

/** Come si passa al driver un array che la griglia o un file danno come testo, {@code {a,"b c",NULL}}. */
public enum ArrayBinding {
    /** Il testo com'è: lo legge il server. */
    TEXT,
    /** Gli elementi, uno per uno: il server prenderebbe il testo per un solo elemento. */
    ELEMENTS,
    /** Non si passa: dal testo degli elementi non si torna ai valori, come per i binari. */
    REFUSED
}
