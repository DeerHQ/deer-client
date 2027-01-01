package deer.client.db;

import java.util.Set;

/**
 * I comandi di script che un dialetto accetta, oltre alle istruzioni del database.
 *
 * @param style come si scrivono
 * @param commands i comandi accettati, in maiuscolo, senza abbreviazioni
 */
public record ScriptDialect(Style style, Set<String> commands) {
    /** Il modo di scrivere i comandi. */
    public enum Style {
        /** Nessun comando: lo script è solo testo per il database. */
        NONE,
        /** Parole a inizio riga, {@code @file} e variabili {@code &nome}. */
        SQLPLUS,
        /** Righe che cominciano con i due punti e variabili {@code $(nome)}, in una modalità da accendere. */
        SQLCMD
    }

    public static final ScriptDialect NONE = new ScriptDialect(Style.NONE, Set.of());
}
