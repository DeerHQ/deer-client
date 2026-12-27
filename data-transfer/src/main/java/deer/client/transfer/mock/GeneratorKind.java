package deer.client.transfer.mock;

/** Il tipo di generatore di una colonna dei dati di prova. */
public enum GeneratorKind {
    /** La colonna non si scrive: la riempie il database (valore predefinito, auto-incremento). */
    SKIP,
    /** Una sequenza: da {@link GeneratorSpec#from()} con passo {@link GeneratorSpec#step()}. */
    SEQUENCE,
    /** Un intero a caso tra {@code from} e {@code to} compresi. */
    INTEGER,
    /** Un decimale a caso tra {@code from} e {@code to}, con {@code step} cifre decimali. */
    DECIMAL,
    /** Una data a caso tra {@code from} e {@code to} ({@code AAAA-MM-GG}). */
    DATE,
    /** Data e ora a caso tra {@code from} e {@code to} ({@code AAAA-MM-GG} o {@code AAAA-MM-GG hh:mm:ss}). */
    DATETIME,
    /** Vero o falso. */
    BOOLEAN,
    /** Un valore a caso dalla lista {@link GeneratorSpec#values()}, separata da virgole. */
    LIST,
    /** Una stringa che rispetta l'espressione regolare {@link GeneratorSpec#pattern()}. */
    REGEX,
    /** Un nome di persona. */
    FIRST_NAME,
    /** Un cognome. */
    LAST_NAME,
    /** Nome e cognome. */
    FULL_NAME,
    /** Una città. */
    CITY,
    /** Un indirizzo: via e numero civico. */
    STREET,
    /** Un indirizzo email su un dominio riservato agli esempi ({@code example.com}, {@code .org}, {@code .net}). */
    EMAIL,
    /** Un numero di telefono. */
    PHONE,
    /** Una chiave di una riga che esiste nella tabella puntata dalla chiave esterna. */
    FOREIGN_KEY,
    /** Sempre {@code NULL}. */
    NULL
}
