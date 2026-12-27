package deer.client.db;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Un motore analitico locale, dato da un plugin ({@link DatabasePlugin#dataFileEngine()}):
 * legge file di dati come tabelle, riceve righe in blocco da un'altra
 * connessione e scrive file Parquet. L'interfaccia lo usa per «Apri file di
 * dati», la query federata, l'export e l'import Parquet, senza sapere quale
 * motore sia.
 *
 * <p>Il motore lavora fuori linea: {@link #offlineProperties()} gli vieta di
 * scaricare o caricare da sé estensioni dalla rete.
 */
public interface DataFileEngine {

    /** I formati di file di dati che si aprono come tabelle. */
    enum Format {
        /** Valori separati da virgola, punto e virgola o altro: il motore riconosce il separatore. */
        CSV,
        /** Valori separati da tabulazione. */
        TSV,
        /** Apache Parquet. */
        PARQUET,
        /** Un array JSON di oggetti. */
        JSON,
        /** Un oggetto JSON per riga (JSON Lines). */
        NDJSON,
        /** Cartella di lavoro Excel: si converte con il lettore XLSX, perché il motore non la legge da sé. */
        XLSX;

        /**
         * Il formato secondo l'estensione del file.
         *
         * @param file il file
         * @return vuoto se l'estensione non è di un file di dati
         */
        public static Optional<Format> of(Path file) {
            String name = file.getFileName() == null ? "" : file.getFileName().toString().toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            String ext = dot < 0 ? "" : name.substring(dot + 1);
            return Optional.ofNullable(switch (ext) {
                case "csv", "txt" -> CSV;
                case "tsv", "tab" -> TSV;
                case "parquet", "pq" -> PARQUET;
                case "json" -> JSON;
                case "ndjson", "jsonl" -> NDJSON;
                case "xlsx" -> XLSX;
                default -> null;
            });
        }
    }

    /**
     * Le proprietà JDBC da dare a ogni connessione del motore: niente
     * installazione né caricamento automatico di estensioni, che
     * scaricherebbero codice dalla rete.
     *
     * @return nome e valore di ogni proprietà
     */
    Map<String, String> offlineProperties();

    /**
     * Le istruzioni che ripetono {@link #offlineProperties()} su una
     * connessione già aperta, per chi non può passarle all'apertura.
     *
     * @return le istruzioni, senza punto e virgola
     */
    List<String> offlineStatements();

    /**
     * Vero se il motore legge il formato da sé, senza scaricare estensioni.
     *
     * @param format il formato
     */
    boolean readsNatively(Format format);

    /**
     * L'espressione di tabella che legge un file, da mettere dopo {@code FROM}.
     *
     * @param file il file, con il percorso assoluto
     * @param format il formato, uno di quelli letti da sé ({@link #readsNatively})
     * @return per esempio una funzione di tabella con il percorso come letterale
     * @throws IllegalArgumentException se il formato non si legge da sé
     */
    String scan(Path file, Format format);

    /**
     * L'istruzione che scrive il risultato di una query in un file Parquet.
     *
     * @param query la query, senza punto e virgola
     * @param target il file di destinazione, con il percorso assoluto
     * @return l'istruzione
     */
    String copyToParquet(String query, Path target);

    /**
     * Il tipo di colonna del motore per una colonna di un altro database.
     * I tipi con fuso orario diventano orari senza fuso, in UTC.
     *
     * @param jdbcType il tipo {@link java.sql.Types}
     * @param typeName il nome del tipo nel database d'origine, per leggerne precisione e scala
     * @return il tipo da scrivere nel {@code CREATE TABLE}
     */
    String columnType(int jdbcType, String typeName);

    /** Le cifre del più grande numero decimale esatto del motore. */
    int maxDecimalPrecision();

    /**
     * Il tipo dei numeri decimali esatti.
     *
     * @param precision le cifre, da 1 a {@link #maxDecimalPrecision()}
     * @param scale i decimali, fino a {@code precision}
     */
    String decimalType(int precision, int scale);

    /**
     * Apre lo scrittore in blocco di una tabella esistente: le righe passano
     * senza istruzioni SQL, convertite nel tipo di ogni colonna.
     *
     * @param connection una connessione del motore
     * @param schema lo schema della tabella, {@code null} per quello corrente
     * @param table il nome della tabella
     * @return lo scrittore, da chiudere
     * @throws SQLException se la tabella non c'è o il driver non ha lo scrittore in blocco
     */
    BulkAppender appender(Connection connection, String schema, String table) throws SQLException;
}
