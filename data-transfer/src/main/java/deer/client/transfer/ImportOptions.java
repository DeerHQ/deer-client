package deer.client.transfer;

/**
 * Opzioni della conversione delle righe di un CSV.
 *
 * @param emptyAsNull se un campo vuoto di una colonna di testo diventa NULL invece della stringa
 *     vuota; per gli altri tipi un campo vuoto è sempre NULL
 * @param trimText se togliere gli spazi iniziali e finali dei campi di testo
 */
public record ImportOptions(boolean emptyAsNull, boolean trimText) {

    /**
     * Le opzioni predefinite: campi vuoti come NULL, testo così com'è.
     *
     * @return le opzioni predefinite
     */
    public static ImportOptions defaults() {
        return new ImportOptions(true, false);
    }

    /** Le scelte proposte per un file: un testo vuoto diventa NULL solo se il file non scrive i NULL da sé. */
    public static ImportOptions proposedFor(RecordReader reader) {
        return new ImportOptions(defaults().emptyAsNull() && !reader.writesNulls(), defaults().trimText());
    }
}
