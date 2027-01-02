package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Gli errori e le note dell'importazione di un tnsnames.ora. */
enum TnsProblem implements Explanation.Code {
    NOT_CONNECTIONS_FILE("Il file non contiene connessioni riconoscibili"),
    TOO_LARGE("Il file è troppo grande per essere un tnsnames.ora"),
    BINARY("Il file è binario: non è un tnsnames.ora"),
    ENTRY_SKIPPED("Voce «{0}» saltata: {1}"),
    ENTRY_AT_LINE_SKIPPED("Voce alla riga {0} saltata: {1}"),
    NO_VALID_ENTRY("Nessuna voce valida nel tnsnames.ora. {0}"),
    NO_TCP_ADDRESS("nessun indirizzo TCP."),
    OTHER_NAMES("Altri nomi della stessa voce: {0}."),
    SEVERAL_ADDRESSES("La voce ha {0} indirizzi: si usa il primo TCP."),
    NO_HOST("l'indirizzo non ha HOST."),
    BAD_PORT("la porta «{0}» non è valida."),
    TCPS("L'indirizzo usa TCPS: imposta SSL nella connessione (o usa un URL con il descrittore)."),
    NO_SERVICE("CONNECT_DATA non ha né SERVICE_NAME né SID."),
    PAREN_BEFORE_EQUALS("parentesi prima di «=»."),
    NO_EQUALS("manca «=»."),
    BAD_NAME("un nome non è valido."),
    IFILE("IFILE non si segue: importa anche il file incluso."),
    NOT_PARENTHESIZED("il valore non è tra parentesi."),
    TOO_DEEP("troppi livelli di parentesi."),
    NO_EQUALS_AFTER_PAREN("manca «=» dopo «(»."),
    NO_PARAMETER_NAME("un parametro non ha nome."),
    UNCLOSED("parentesi non chiuse."),
    UNEXPECTED_TEXT("testo inatteso dentro «{0}»."),
    UNEXPECTED_IN_VALUE("«{0}» inatteso in un valore.");

    private final String italian;

    TnsProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "tns";
    }
}
