package deer.client.transfer.mock;

import deer.client.core.Explanation;

/** Gli errori dei generatori di dati finti e delle loro espressioni regolari. */
public enum MockProblem implements Explanation.Code {
    NOT_ENOUGH_UNIQUE(
            "La colonna «{0}» non ha abbastanza valori diversi per restare unica dopo {1} righe: allarga "
            + "l'intervallo o togli «unico»"),
    NOT_ENOUGH_PARENT_KEYS("La tabella padre non ha abbastanza chiavi diverse per generare {1} righe con valori "
            + "unici nella colonna «{0}»"),
    IN_COLUMN("Colonna «{0}»: {1}"),
    REVERSED_RANGE("l'intervallo è al contrario"),
    EMPTY_DECIMAL_RANGE("l’intervallo non contiene valori con il numero di cifre decimali scelto"),
    EMPTY_LIST("la lista dei valori è vuota"),
    COLUMN_TOO_SHORT("il generatore richiede almeno {0} caratteri, la colonna ne ammette {1}"),
    NO_PARENT_ROWS("la tabella puntata non ha righe da usare come chiave"),
    NOT_INTEGER("«{0}» non è un numero intero"),
    NOT_NUMBER("«{0}» non è un numero"),
    REGEX_AT("Espressione non valida alla posizione {0}: {1}"),
    REGEX_SPECIAL_GROUP("Gruppi speciali non supportati: (?"),
    REGEX_NOTHING_BEFORE("Quantificatore senza niente prima: {0}"),
    REGEX_TRAILING_BACKSLASH("Barra rovesciata alla fine dell'espressione"),
    REGEX_BACKREFERENCE("Riferimenti all'indietro non supportati: \\{0}"),
    REGEX_REVERSED_RANGE("Intervallo al contrario: {0}-{1}"),
    REGEX_EMPTY_CLASS("Classe di caratteri vuota"),
    REGEX_UNCLOSED_QUANTIFIER("Manca la } del quantificatore"),
    REGEX_BAD_QUANTIFIER("Quantificatore non valido: {{0}}"),
    REGEX_MISSING("Manca «{0}» nell'espressione: {1}");

    private final String italian;

    MockProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "mock";
    }
}
