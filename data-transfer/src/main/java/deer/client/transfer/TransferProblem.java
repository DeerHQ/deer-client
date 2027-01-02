package deer.client.transfer;

import deer.client.core.Explanation;

/** Gli errori di importazione ed esportazione dei dati. */
public enum TransferProblem implements Explanation.Code {
    CSV_UNCLOSED_QUOTES("virgolette non chiuse nel record che comincia alla riga {0}"),
    CSV_ENCODING("Il file non è un testo in codifica {0}: alcuni caratteri non si leggono. Salvalo in UTF-8 e riprova"),
    EMPTY_SHEET("Il foglio è vuoto"),
    NO_COLUMNS("Il risultato non ha colonne"),
    TABLE_NOT_CREATED("Tabella {0} non creata: {1}"),
    ROWS_NOT_WRITTEN("Righe non scritte in {0}: {1}"),
    COPY_STOPPED("Copia interrotta, tabella {0} non tolta: {1}"),
    NOT_INTEGER("non è un numero intero"),
    NOT_NUMBER("non è un numero"),
    NOT_BOOLEAN("non è vero o falso"),
    NOT_DATE("non è una data"),
    NOT_TIMESTAMP("non è una data con ora"),
    WRONG_DATE("non è una data: {0}"),
    WRONG_TIMESTAMP("non è una data con ora: {0}"),
    READ_FAILED("Lettura non riuscita alla riga {0}: {1}"),
    JSON_TRAILING("Il file JSON deve essere un array di oggetti: alla riga {0} c'è altro"),
    JSON_NOT_ARRAY("Il file JSON deve essere un array di oggetti, come [{\"id\": 1}, ...]"),
    JSON_NOT_OBJECT("Alla riga {0} c'è un valore che non è un oggetto"),
    PARQUET_NOT_WRITTEN("File Parquet non scritto: {0}"),
    NO_CLIPBOARD_ROWS("Negli appunti non ci sono righe"),
    CELL("Riga {0}, colonna {1}: {2}"),
    EXCEL_TOO_MANY_ENTRIES("File Excel non valido: {0} voci, più di {1}"),
    EXCEL_NO_SHEETS("La cartella di lavoro non ha fogli"),
    EXCEL_INVALID("File Excel non valido: {0}"),
    EXCEL_PART_TOO_LARGE("File Excel non valido: {0} supera {1} MB decompressi"),
    EXCEL_NOT_EXCEL("Non è un file Excel (manca xl/workbook.xml)"),
    EXCEL_BAD_ROW("Foglio Excel non valido alla riga {0}: {1}"),
    EXCEL_BEYOND_XFD("colonna oltre XFD nel riferimento {0}"),
    EXCEL_MAX_COLUMNS("un foglio Excel ha al massimo {0} colonne"),
    EXCEL_MAX_ROWS("un foglio Excel ha al massimo {0} righe"),
    EXCEL_BINARY("Una cella di Excel non può contenere il valore binario della colonna «{0}» ({1} byte): scegli "
            + "un altro formato"),
    EXCEL_TEXT("Una cella di Excel non può contenere il testo della colonna «{0}» ({1} caratteri, al massimo {2}): "
            + "scegli un altro formato"),
    XML_CHARACTER("Un file XML o HTML non può contenere il carattere di controllo {1}, che è nella colonna «{0}»: "
            + "scegli CSV, JSON o Excel"),
    XML_INVALID("Il file non è XML valido: {0}"),
    XML_INVALID_AT("Alla riga {0} il file non è XML valido: {1}"),
    XML_NO_ROWS("Il file XML non ha elementi da leggere come righe"),
    EMPTY_KEY("la colonna «{0}» della chiave è vuota"),
    REPEATED_KEY("la chiave {0} è ripetuta nel file"),
    AMBIGUOUS_KEY("la chiave {0} corrisponde a più righe della tabella"),
    ALREADY_PRESENT("la chiave {0} è già nella tabella");

    private final String italian;

    TransferProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "transfer";
    }
}
