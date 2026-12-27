package deer.client.db;

import deer.client.core.Explanation;

/** Le descrizioni delle funzioni SQL mostrate nel completamento, condivise dai driver. */
public enum SqlFunctionText implements Explanation.Code {
    CURRENT_DATE_TIME("data e ora correnti"),
    CONCAT_GROUP("concatena i valori del gruppo"),
    ARRAY_OF_GROUP("array dei valori del gruppo"),
    LIST_OF_GROUP("lista dei valori del gruppo"),
    TRUNCATE_DATE("tronca una data"),
    DATE_PART("parte di una data"),
    FORMAT_AS_TEXT("formatta come testo"),
    TEXT_TO_DATE("testo in data"),
    TEXT_TO_NUMBER("testo in numero"),
    DATE_INTERVAL("intervallo tra date"),
    DATE_DIFFERENCE("differenza tra date"),
    SERIES("serie di valori"),
    REGEX_REPLACE("sostituisce con un'espressione regolare"),
    REGEX_MATCH("corrisponde a un'espressione regolare"),
    REGEX_PART("parte con un'espressione regolare"),
    BUILD_JSON("costruisce un JSON"),
    SPLIT_PART("parte di un testo diviso"),
    EPOCH_SECONDS("secondi dal 1970"),
    FORMAT_DATE("formatta una data"),
    EXPAND_LIST("espande una lista"),
    READ_CSV("legge un file CSV"),
    READ_PARQUET("legge un file Parquet"),
    VALUE_IF_NULL("valore se nullo"),
    VALUE_IF_NULL_OR_NOT("valore se nullo o no"),
    ADD_TO_DATE("aggiunge a una data"),
    ADD_MONTHS("aggiunge mesi"),
    CONDITION("condizione"),
    JSON_VALUE("valore da un JSON"),
    CONCAT_SEPARATOR("concatena con un separatore"),
    DECODE("confronta e sceglie"),
    TRUNCATE_VALUE("tronca data o numero"),
    SERVER_DATE_TIME("data e ora del server"),
    POSITION_IN_TEXT("posizione nel testo"),
    DATE("data"),
    DATE_TIME("data e ora"),
    JULIAN_DAY("giorno giuliano"),
    FORMAT("formatta"),
    VALUE_TYPE("tipo del valore"),
    CONVERT_TYPE("conversione di tipo"),
    TEXT_LENGTH("lunghezza del testo");

    private final String italian;

    SqlFunctionText(String italian) {
        this.italian = italian;
    }

    /** Il motivo da dare all'interfaccia. */
    public Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sqlFunction";
    }
}
