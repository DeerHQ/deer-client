package deer.client.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * La lettura dei dati passati e il recupero, dove il motore li conserva. Qui si legge il catalogo e si scrive
 * l'SQL: ciò che modifica lo esegue solo l'utente, dopo averlo visto.
 */
public interface Recovery {

    /** Un momento del passato: un istante oppure, dove il motore lo ha, un numero SCN. */
    record Point(Instant instant, Long scn) {
        public Point {
            if ((instant == null) == (scn == null)) {
                throw new IllegalArgumentException("serve un istante oppure un SCN");
            }
        }

        public static Point at(Instant instant) {
            return new Point(instant, null);
        }

        public static Point scn(long scn) {
            return new Point(null, scn);
        }
    }

    /** L'ora del server, nella forma dei letterali, per un istante. */
    static String serverTime(Instant instant, ZoneOffset offset) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
                .format(LocalDateTime.ofInstant(instant, offset));
    }

    /**
     * Le versioni storiche di una tabella, per i motori che si attivano tabella per tabella.
     *
     * @param active vero se sono attive
     * @param historyTable la tabella di storia quotata, vuota se non c'è
     * @param history vero se la tabella è essa stessa una tabella di storia
     * @param startColumn colonna di inizio del periodo, vuota se il periodo non c'è
     * @param endColumn colonna di fine del periodo
     * @param retention durata di conservazione come la dice il server, vuota se illimitata o non nota
     */
    record Versioning(boolean active, String historyTable, boolean history, String startColumn, String endColumn,
            String retention) {
        public boolean hasPeriod() {
            return !startColumn.isEmpty();
        }
    }

    /**
     * Una tabella vista dal recupero.
     *
     * @param columns le colonne che si leggono e si riscrivono, senza calcolate né periodo
     * @param keys la chiave primaria, vuota se non c'è
     * @param offset il fuso in cui il server scrive gli istanti
     * @param earliest il primo momento di cui si sa che ci sono versioni, o {@code null}
     * @param retentionSeconds per quanto il server prova a conservare il passato, o {@code null}
     * @param versioning le versioni storiche, o {@code null} dove il motore non le attiva per tabella
     */
    record Table(MetaNode node, List<String> columns, List<String> keys, ZoneOffset offset, Instant earliest,
            Long retentionSeconds, Versioning versioning) {
        public Table {
            columns = List.copyOf(columns);
            keys = List.copyOf(keys);
        }

        /** Vero se il passato si può leggere. */
        public boolean readable() {
            return versioning == null || versioning.active();
        }
    }

    Table table(Connection connection, DatabasePlugin plugin, MetaNode node) throws SQLException;

    /** La lettura delle righe com'erano in quel momento. */
    String asOfQuery(DatabasePlugin plugin, Table table, Point point);

    /** La lettura delle righe di adesso, con le stesse colonne di {@link #asOfQuery}. */
    default String nowQuery(DatabasePlugin plugin, Table table) {
        return "SELECT " + columnList(plugin, table) + " FROM " + plugin.qualified(table.node());
    }

    /**
     * Le versioni di una riga, dalla più vecchia: le prime tre colonne sono inizio, fine e operazione (nulla dove
     * il motore non la dà), poi le colonne della tabella. Un parametro per ogni colonna della chiave.
     */
    String versionsQuery(DatabasePlugin plugin, Table table);

    /** Modelli di lettura per istante e per periodo, da aprire in un editor. */
    List<String> templates(DatabasePlugin plugin, Table table, Instant from, Instant to);

    static String columnList(DatabasePlugin plugin, Table table) {
        return String.join(", ", table.columns().stream().map(plugin::quoteIdentifier).toList());
    }

    static String keyCondition(DatabasePlugin plugin, Table table) {
        return String.join(" AND ", table.keys().stream().map(k -> plugin.quoteIdentifier(k) + " = ?").toList());
    }

    /** Vero se le versioni storiche si attivano e si spengono tabella per tabella. */
    default boolean versionable() {
        return false;
    }

    /**
     * Le istruzioni che attivano le versioni storiche o ne cambiano la conservazione.
     *
     * @param months mesi di conservazione, zero per sempre
     */
    default List<String> enableVersioning(DatabasePlugin plugin, Table table, int months) {
        throw new UnsupportedOperationException();
    }

    default String disableVersioning(DatabasePlugin plugin, Table table) {
        throw new UnsupportedOperationException();
    }

    /** Vero se il motore ha un cestino e sa riportare una tabella a un momento. */
    default boolean recycleBin() {
        return false;
    }

    /**
     * Un indice o un vincolo di una tabella nel cestino.
     *
     * @param name il nome che ha nel cestino
     * @param original il nome di prima, vuoto se il server non lo conserva
     */
    record Kept(String name, String original) {}

    /** Una tabella nel cestino. */
    record Dropped(String schema, String name, String original, String droppedAt, Long bytes, boolean restorable,
            List<Kept> indexes, List<Kept> constraints) {
        public Dropped {
            indexes = List.copyOf(indexes);
            constraints = List.copyOf(constraints);
        }
    }

    default List<Dropped> dropped(Connection connection, String schema) throws SQLException {
        throw new UnsupportedOperationException();
    }

    /** Rimette una tabella, con un nome nuovo se non è vuoto, e ridà agli indici il nome di prima. */
    default List<String> restore(DatabasePlugin plugin, Dropped dropped, String newName) {
        throw new UnsupportedOperationException();
    }

    default String purge(DatabasePlugin plugin, Dropped dropped) {
        throw new UnsupportedOperationException();
    }

    /** Ciò che manca per riportare una tabella a un momento. */
    enum Requirement { EDITION, ROW_MOVEMENT }

    /** I requisiti mancanti e gli effetti su trigger e chiavi esterne. */
    record Rewind(List<Requirement> missing, List<String> triggers, List<String> foreignKeys) {
        public Rewind {
            missing = List.copyOf(missing);
            triggers = List.copyOf(triggers);
            foreignKeys = List.copyOf(foreignKeys);
        }
    }

    default Rewind rewindCheck(Connection connection, MetaNode node) throws SQLException {
        throw new UnsupportedOperationException();
    }

    default String rewind(DatabasePlugin plugin, Table table, Point point) {
        throw new UnsupportedOperationException();
    }

    /** Vero se il motore sa cercare le modifiche nei propri log. */
    default boolean redoSearch() {
        return false;
    }

    /** Che cosa cercare; {@code user} vuoto per tutti. */
    record RedoFilter(String schema, String table, String user, Instant from, Instant to, ZoneOffset offset) {}

    /** Una modifica trovata; {@code undo} è vuoto se il server non dà l'SQL inverso. */
    record RedoChange(String time, String user, String operation, String redo, String undo) {}

    /**
     * Le modifiche trovate, al massimo {@code max}.
     *
     * @param supplemental falso se il server non registra i dati supplementari: l'SQL può essere incompleto
     * @param complete falso se qualche log del periodo non c'è più
     */
    record RedoResult(List<RedoChange> changes, boolean supplemental, boolean complete, boolean truncated) {
        public RedoResult {
            changes = List.copyOf(changes);
        }
    }

    /** Legge soltanto: apre e chiude una sessione di analisi, senza modificare dati. */
    default RedoResult redo(Connection connection, RedoFilter filter, int max) throws SQLException {
        throw new UnsupportedOperationException();
    }
}
