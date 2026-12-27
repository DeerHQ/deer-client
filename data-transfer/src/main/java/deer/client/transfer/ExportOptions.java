package deer.client.transfer;

import deer.client.db.ColumnInfo;
import deer.client.db.LongBinaries;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Opzioni di un export. Ogni formato usa solo quelle che lo riguardano.
 *
 * @param delimiter separatore dei campi per {@link ExportFormat#CSV}; TSV usa sempre la
 *     tabulazione
 * @param header se scrivere l'intestazione con i nomi delle colonne (CSV, TSV, HTML, XLSX); per
 *     JSON senza intestazione ogni riga è un array invece di un oggetto; per SQL omette l'elenco
 *     delle colonne; Markdown la scrive sempre, perché la tabella la richiede
 * @param nullText testo che rappresenta NULL nei formati di testo (CSV, TSV, Markdown, HTML)
 * @param charset codifica dei formati di testo; XLSX è sempre UTF-8
 * @param bom se CSV e TSV cominciano con il BOM, che fa leggere a Excel gli accenti giusti;
 *     conta solo con una codifica Unicode
 * @param tableName tabella delle istruzioni {@code INSERT}, passata a {@code quoteIdentifier}
 *     come un solo identificatore
 * @param quoteIdentifier racchiude un identificatore per le istruzioni {@code INSERT}
 * @param stringLiteral scrive un letterale stringa per le istruzioni {@code INSERT}, data la
 *     colonna: quello del database di destinazione, che conosce i suoi
 *     caratteri di escape e come legge le date
 * @param binaryLiteral scrive il letterale di un valore binario per le istruzioni {@code INSERT}: quello del
 *     database di destinazione
 * @param longBinaries come le istruzioni {@code INSERT} scrivono i binari troppo lunghi per un letterale
 * @param booleanLiteral scrive il letterale di un booleano per le istruzioni {@code INSERT}: quello del
 *     database di destinazione, che può non avere {@code TRUE} e {@code FALSE}
 * @param batchSize righe per istruzione {@code INSERT}: con più di una si scrive un
 *     {@code INSERT} con più righe in {@code VALUES}
 * @param dateFormat formato di date e orari; {@code null} per ISO 8601. Se non si applica a un
 *     valore (per esempio un orario in un formato con il giorno) si usa ISO 8601
 * @param computedColumns le colonne calcolate dal database, che le istruzioni {@code INSERT} non scrivono
 * @param caseSensitiveNames se il database di destinazione distingue due colonne che differiscono solo per le
 *     maiuscole: se no, negli {@code INSERT} la seconda prende un suffisso
 */
public record ExportOptions(
        char delimiter,
        boolean header,
        String nullText,
        Charset charset,
        boolean bom,
        String tableName,
        Function<String, String> quoteIdentifier,
        BiFunction<String, ColumnInfo, String> stringLiteral,
        Function<byte[], String> binaryLiteral,
        LongBinaries longBinaries,
        Function<Boolean, String> booleanLiteral,
        int batchSize,
        DateTimeFormatter dateFormat,
        ComputedColumns computedColumns,
        boolean caseSensitiveNames) {

    /** Racchiude un identificatore tra virgolette doppie, raddoppiando quelle che contiene. */
    public static final Function<String, String> DOUBLE_QUOTES =
            name -> "\"" + name.replace("\"", "\"\"") + "\"";

    /** Un letterale stringa dello standard SQL: tra apici, con quelli che contiene raddoppiati. */
    public static final BiFunction<String, ColumnInfo, String> STANDARD_STRINGS =
            (text, column) -> "'" + text.replace("'", "''") + "'";

    /** Un letterale binario dello standard SQL: {@code X'…'}. */
    public static final Function<byte[], String> STANDARD_BINARIES = bytes -> "X'" + Values.hex(bytes) + "'";

    /** Un booleano dello standard SQL: {@code TRUE} o {@code FALSE}. */
    public static final Function<Boolean, String> STANDARD_BOOLEANS = b -> b ? "TRUE" : "FALSE";

    /**
     * Controlla le opzioni.
     *
     * @throws NullPointerException se manca un'opzione obbligatoria
     * @throws IllegalArgumentException se {@code batchSize} non è positivo o il delimitatore è
     *     una virgoletta o un a capo
     */
    public ExportOptions {
        Objects.requireNonNull(nullText, "nullText");
        Objects.requireNonNull(charset, "charset");
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(quoteIdentifier, "quoteIdentifier");
        Objects.requireNonNull(stringLiteral, "stringLiteral");
        Objects.requireNonNull(binaryLiteral, "binaryLiteral");
        Objects.requireNonNull(longBinaries, "longBinaries");
        Objects.requireNonNull(booleanLiteral, "booleanLiteral");
        Objects.requireNonNull(computedColumns, "computedColumns");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize deve essere almeno 1: " + batchSize);
        }
        if (delimiter == '"' || delimiter == '\r' || delimiter == '\n') {
            throw new IllegalArgumentException("delimitatore non valido");
        }
    }

    /**
     * Le opzioni predefinite: virgola, intestazione, NULL come testo vuoto, UTF-8 con BOM,
     * tabella {@code risultato}, virgolette doppie, una riga per {@code INSERT}, date ISO 8601.
     *
     * @return le opzioni predefinite
     */
    public static ExportOptions defaults() {
        return new ExportOptions(',', true, "", StandardCharsets.UTF_8, true, "risultato", DOUBLE_QUOTES,
                STANDARD_STRINGS, STANDARD_BINARIES, LongBinaries.NONE, STANDARD_BOOLEANS, 1, null, ComputedColumns.NONE, false);
    }

    /**
     * Copia con un altro delimitatore.
     *
     * @param value il delimitatore
     * @return le opzioni cambiate
     */
    public ExportOptions withDelimiter(char value) {
        return new ExportOptions(value, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con o senza intestazione.
     *
     * @param value se scrivere l'intestazione
     * @return le opzioni cambiate
     */
    public ExportOptions withHeader(boolean value) {
        return new ExportOptions(delimiter, value, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un altro testo per NULL.
     *
     * @param value il testo
     * @return le opzioni cambiate
     */
    public ExportOptions withNullText(String value) {
        return new ExportOptions(delimiter, header, value, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un'altra codifica.
     *
     * @param value la codifica
     * @return le opzioni cambiate
     */
    public ExportOptions withCharset(Charset value) {
        return new ExportOptions(delimiter, header, nullText, value, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con o senza BOM.
     *
     * @param value se scrivere il BOM
     * @return le opzioni cambiate
     */
    public ExportOptions withBom(boolean value) {
        return new ExportOptions(delimiter, header, nullText, charset, value, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un'altra tabella per le istruzioni {@code INSERT}.
     *
     * @param value il nome della tabella
     * @return le opzioni cambiate
     */
    public ExportOptions withTableName(String value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, value, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un altro modo di racchiudere gli identificatori.
     *
     * @param value la funzione
     * @return le opzioni cambiate
     */
    public ExportOptions withQuoteIdentifier(Function<String, String> value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, value, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un'altra funzione che scrive i letterali stringa, dato il tipo {@link java.sql.Types} della colonna.
     *
     * @param value la funzione
     * @return le opzioni cambiate
     */
    public ExportOptions withStringLiteral(BiFunction<String, Integer, String> value) {
        return withColumnLiteral((text, column) -> value.apply(text, column.jdbcType()));
    }

    /**
     * Copia con un'altra funzione che scrive i letterali stringa sapendo la colonna: di solito
     * {@code DatabasePlugin::columnLiteral}, che rifiuta un valore che dal testo non si ricostruisce.
     *
     * @param value la funzione
     * @return le opzioni cambiate
     */
    public ExportOptions withColumnLiteral(BiFunction<String, ColumnInfo, String> value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, value,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un'altra funzione che scrive i letterali binari.
     *
     * @param value la funzione
     * @return le opzioni cambiate
     */
    public ExportOptions withBinaryLiteral(Function<byte[], String> value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                value, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un altro modo di scrivere i binari troppo lunghi per un letterale.
     *
     * @param value come si scrivono
     * @return le opzioni cambiate
     */
    public ExportOptions withLongBinaries(LongBinaries value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, value, booleanLiteral, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un'altra funzione che scrive i booleani.
     *
     * @param value la funzione
     * @return le opzioni cambiate
     */
    public ExportOptions withBooleanLiteral(Function<Boolean, String> value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, value, batchSize, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un altro numero di righe per {@code INSERT}.
     *
     * @param value righe per istruzione, almeno 1
     * @return le opzioni cambiate
     */
    public ExportOptions withBatchSize(int value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, value, dateFormat, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con un altro formato delle date.
     *
     * @param value il formato, o {@code null} per ISO 8601
     * @return le opzioni cambiate
     */
    public ExportOptions withDateFormat(DateTimeFormatter value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, value, computedColumns,
                caseSensitiveNames);
    }

    /**
     * Copia con altre colonne calcolate da togliere dalle istruzioni {@code INSERT}.
     *
     * @param value come si riconoscono
     * @return le opzioni cambiate
     */
    public ExportOptions withComputedColumns(ComputedColumns value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, value,
                caseSensitiveNames);
    }

    /**
     * Copia per un database che distingue, o no, i nomi delle colonne per le maiuscole.
     *
     * @param value vero se {@code id} e {@code ID} sono due colonne
     * @return le opzioni cambiate
     */
    public ExportOptions withCaseSensitiveNames(boolean value) {
        return new ExportOptions(delimiter, header, nullText, charset, bom, tableName, quoteIdentifier, stringLiteral,
                binaryLiteral, longBinaries, booleanLiteral, batchSize, dateFormat, computedColumns, value);
    }
}
