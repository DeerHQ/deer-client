package deer.client.transfer;

/** I formati in cui si può esportare un risultato. */
public enum ExportFormat {
    /** Valori separati da virgola (o dal delimitatore scelto), RFC 4180. */
    CSV("csv", "CSV"),
    /** Valori separati da tabulazione. */
    TSV("tsv", "TSV (tabulazioni)"),
    /** Un array JSON di oggetti, uno per riga. */
    JSON("json", "JSON"),
    /** Un oggetto JSON per riga di testo (JSON Lines). */
    JSON_LINES("jsonl", "JSON Lines"),
    /** Cartella di lavoro Excel (Office Open XML). */
    XLSX("xlsx", "Excel (XLSX)"),
    /** Istruzioni SQL {@code INSERT}. */
    SQL_INSERT("sql", "SQL INSERT"),
    /** Tabella Markdown (GitHub Flavored Markdown). */
    MARKDOWN("md", "Markdown"),
    /** Pagina HTML con una tabella. */
    HTML("html", "HTML"),
    /** Documento XML con un elemento per riga e uno per colonna. */
    XML("xml", "XML"),
    /** Testo a colonne fisse, allineate con gli spazi. */
    TXT("txt", "Testo a colonne fisse"),
    /** Dataset XML piatto di DbUnit: un elemento per riga, un attributo per colonna. */
    DBUNIT("xml", "DbUnit (flat XML)");

    private final String extension;
    private final String displayName;

    ExportFormat(String extension, String displayName) {
        this.extension = extension;
        this.displayName = displayName;
    }

    /**
     * Estensione del file, senza punto.
     *
     * @return per esempio {@code csv}
     */
    public String extension() {
        return extension;
    }

    /**
     * Nome da mostrare all'utente.
     *
     * @return per esempio {@code Excel (XLSX)}
     */
    public String displayName() {
        return displayName;
    }

    /**
     * Nome di file suggerito per un export.
     *
     * @param baseName nome senza estensione
     * @return il nome con l'estensione del formato
     */
    public String fileName(String baseName) {
        return baseName + "." + extension;
    }
}
