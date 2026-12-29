package deer.client.sqltools;

import java.util.List;
import java.util.Optional;

/**
 * Il catalogo visto dall'autocompletamento. Lo implementa il chiamante, che
 * tiene i dati in cache: i metodi si chiamano a ogni proposta e devono
 * rispondere subito, senza interrogare il database. Ogni metodo può
 * restituire una lista vuota.
 */
public interface CatalogView {
    /** Un catalogo vuoto, che non propone nulla. */
    CatalogView EMPTY = new CatalogView() {
        @Override
        public List<String> schemas() {
            return List.of();
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return List.of();
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return List.of();
        }

        @Override
        public long revision() {
            return 0;
        }
    };

    /**
     * Gli schemi del database.
     *
     * @return i nomi degli schemi
     */
    List<String> schemas();

    /**
     * Le tabelle e le viste di uno schema.
     *
     * @param schemaOrNull lo schema, oppure {@code null} per gli oggetti che si
     *     possono nominare senza schema (lo schema predefinito)
     * @return le tabelle e le viste
     */
    List<TableRef> tables(String schemaOrNull);

    /**
     * Le colonne di una tabella o di una vista.
     *
     * @param table la tabella
     * @return le colonne, nell'ordine della tabella
     */
    List<ColumnRef> columns(TableRef table);

    /**
     * Le chiavi esterne di una tabella, per proporre le condizioni dei
     * {@code JOIN}. Il predefinito non ne conosce nessuna.
     *
     * @param table la tabella che punta
     * @return le chiavi esterne della tabella, vuote se non si conoscono
     */
    default List<ForeignKeyRef> foreignKeys(TableRef table) {
        return List.of();
    }

    /** Vero se due nomi del catalogo che differiscono solo per le maiuscole possono indicare oggetti distinti. */
    default boolean namesDifferByCase() {
        return false;
    }

    /**
     * Le tabelle e le viste di uno schema, solo se sono già state caricate:
     * l'analisi semantica segna una tabella sconosciuta solo quando sa di
     * conoscere tutte quelle dello schema. Si può chiamare da un thread di
     * background e non comincia nessun caricamento. Il predefinito non ne sa nulla.
     *
     * @param schemaOrNull lo schema, oppure {@code null} per quello predefinito
     * @return le tabelle, vuoto se lo schema non è ancora caricato
     */
    default Optional<List<TableRef>> loadedTables(String schemaOrNull) {
        return Optional.empty();
    }

    /**
     * Gli schemi di cui le tabelle sono già caricate, con {@code null} o la
     * stringa vuota per quello predefinito dei database senza schemi.
     *
     * @return gli schemi caricati
     */
    default List<String> loadedSchemas() {
        return List.of();
    }

    /**
     * Se una tabella nominata senza schema può ancora comparire tra quelle
     * caricate: finché è vero, l'analisi non la segna sconosciuta. Quando
     * torna falso, {@link #revision()} deve essere cambiata. Il predefinito è
     * falso.
     *
     * @return vero se il caricamento non è finito
     */
    default boolean tablesIncomplete() {
        return false;
    }

    /**
     * Le colonne di una tabella già caricata, come {@link #loadedTables(String)}.
     *
     * @param table la tabella
     * @return le colonne, vuoto se non si conoscono
     */
    default Optional<List<ColumnRef>> loadedColumns(TableRef table) {
        return Optional.empty();
    }

    /**
     * Se una colonna accetta {@code NULL}, per il linter.
     *
     * @param table la tabella
     * @param column il nome della colonna
     * @return vero o falso, vuoto se non si sa
     */
    default Optional<Boolean> nullable(TableRef table, String column) {
        return Optional.empty();
    }

    /**
     * Se una colonna è la prima di un indice, per il linter.
     *
     * @param table la tabella
     * @param column il nome della colonna
     * @return vero o falso, vuoto se non si sa
     */
    default Optional<Boolean> indexed(TableRef table, String column) {
        return Optional.empty();
    }

    /**
     * La nota scritta su una tabella o su una sua colonna (la documentazione
     * condivisa nel progetto), per mostrarla accanto alla proposta. Deve
     * rispondere subito, come gli altri metodi. Il predefinito non ne conosce.
     *
     * @param table la tabella
     * @param columnOrNull la colonna, o {@code null} per la nota della tabella
     * @return il testo della nota in Markdown, vuoto se non c'è
     */
    default String note(TableRef table, String columnOrNull) {
        return "";
    }

    /**
     * La revisione di ciò che è già caricato: cambia ogni volta che cambia una
     * risposta di {@link #loadedTables(String)}, {@link #loadedSchemas()} o
     * {@link #loadedColumns(TableRef)}, dopo il cambio. L'analisi tiene i
     * problemi di tabelle e colonne di ogni istruzione finché la revisione è
     * la stessa. Il predefinito, -1, vuol dire «non si sa»: si ricontrolla
     * tutto a ogni analisi.
     *
     * @return la revisione, o -1 se il catalogo non la tiene
     */
    default long revision() {
        return -1;
    }
}
