package deer.client.db.search;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * La ricerca nel testo di un motore: indici, cataloghi, popolamento e prova. Le letture non cambiano nulla;
 * i metodi che danno SQL non lo eseguono.
 */
public interface TextSearch {
    /** Come l'indice segue le modifiche della tabella. */
    enum Tracking { AUTO, MANUAL, OFF }

    /** Quale popolamento avviare. */
    enum Population { FULL, INCREMENTAL, CHANGES }

    /**
     * Una colonna indicizzata.
     *
     * @param language codice della lingua
     * @param typeColumn colonna con l'estensione del documento, vuota per il testo
     */
    record Column(String name, int language, String typeColumn) {}

    /** @param stoplist {@code SYSTEM}, {@code OFF} o il nome di una lista di parole ignorate */
    record Index(MetaNode table, String catalog, String keyIndex, Tracking tracking, String stoplist,
            List<Column> columns) {
        public Index {
            columns = List.copyOf(columns);
        }
    }

    /** Lo stato del popolamento; {@code lastCrawl} è vuoto se non è mai finito. */
    record Status(long indexed, long pending, long failed, boolean populating, String lastCrawl) {}

    record Entry(Index index, Status status) {}

    record Language(int code, String name) {}

    /** Una colonna che si può indicizzare; un documento binario vuole la colonna del tipo. */
    record Candidate(String name, boolean binary) {}

    /**
     * Che cosa si può scegliere per una tabella.
     *
     * @param problem perché l'indice non si può creare, se è così
     */
    record Choices(List<String> keys, List<Candidate> columns, List<String> typeColumns, List<Language> languages,
            List<String> catalogs, Optional<Explanation> problem) {}

    /** Una parola cercata: se il server la ignora. */
    record Word(String text, boolean ignored) {}

    record Result(List<String> headers, List<List<String>> rows, List<Word> words, List<String> forms,
            Status status) {}

    /** Perché qui la ricerca nel testo non c'è; vuoto se c'è. */
    Optional<Explanation> unavailable(Connection connection) throws SQLException;

    List<Entry> indexes(Connection connection, String database) throws SQLException;

    List<String> catalogs(Connection connection, String database) throws SQLException;

    /** Le tabelle, come {@code schema} e nome, di un database. */
    List<MetaNode> tables(Connection connection, String database) throws SQLException;

    Choices choices(Connection connection, MetaNode table) throws SQLException;

    String createSql(Index index);

    String alterSql(Index current, Index wanted);

    String dropSql(MetaNode table);

    String populateSql(MetaNode table, Population population);

    String createCatalogSql(String name);

    String dropCatalogSql(String name);

    /** L'istruzione da eseguire nel database dato, quando la sessione è in un altro. */
    String inDatabase(String current, String database, String sql);

    /** Prova una ricerca: tutte le parole, o la frase; {@code forms} cerca anche le forme flesse. */
    Result search(Connection connection, Index index, String text, boolean phrase, boolean forms)
            throws SQLException;
}
