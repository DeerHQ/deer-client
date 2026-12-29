package deer.client.core;

/** I motivi che valgono per qualunque file letto dall'applicazione. */
public enum FileProblem implements Explanation.Code {
    /** Un errore detto insieme al nome del file in cui sta. */
    IN_FILE("{0}: {1}"),
    /** Il file ha una versione del formato che questo client non conosce. */
    NEWER_VERSION("{0} è stato scritto da una versione più recente di Deer Client"),
    /** Il file non ha contenuto. */
    EMPTY("Il file è vuoto"),
    /** Il file non si decodifica come testo UTF-8. */
    NOT_UTF8("Il testo non è in UTF-8 valido. Salvane una copia in UTF-8 e riprova.");

    private final String italian;

    FileProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "file";
    }
}
