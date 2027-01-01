package deer.client.core;


/** Che cosa non va in un file della policy dell'amministratore ({@link AdminPolicy}). */
public enum PolicyProblem implements Explanation.Code {
    UNREADABLE("il file non si legge ({0})"),
    NOT_JSON("non è un JSON valido"),
    NOT_OBJECT("deve contenere un oggetto JSON"),
    UNKNOWN_FIELD("campo sconosciuto «{0}»"),
    UNKNOWN_FORMAT("formato {0} non supportato (questa versione capisce il {1})"),
    READONLY_NAMES("«readOnly» deve elencare nomi di ambienti"),
    READONLY_SHAPE("«readOnly» deve essere true, false o un elenco di ambienti"),
    UNKNOWN_ENVIRONMENT("ambiente sconosciuto «{0}»"),
    NOT_BOOLEAN("«{0}» deve essere true o false"),
    NOT_SECONDS("«{0}» deve essere un numero intero di secondi fra 1 e {1}");

    private final String italian;

    PolicyProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "policy";
    }
}
