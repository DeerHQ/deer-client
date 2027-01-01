package deer.client.sqltools;

import java.util.Locale;

/**
 * Le opzioni della formattazione.
 *
 * @param indent spazi per livello di rientro, almeno 1; con {@code useTabs} è
 *     la larghezza di una tabulazione nel calcolo della lunghezza delle righe
 * @param keywordCase maiuscole o minuscole delle parole chiave
 * @param identifierCase maiuscole o minuscole dei nomi senza virgolette;
 *     quelli tra virgolette restano sempre come sono
 * @param maxLineLength lunghezza oltre la quale una riga si va a capo tra due
 *     elementi; 0 non va mai a capo per la lunghezza
 * @param useTabs rientro con le tabulazioni invece che con gli spazi
 * @param leadingCommas negli elenchi (colonne, tabelle, valori) la virgola
 *     apre la riga dell'elemento dopo invece di chiudere quella prima
 * @param conditionsOnNewLine {@code AND} e {@code OR} di {@code WHERE},
 *     {@code HAVING} e {@code ON} aprono una riga nuova
 * @param indentJoins le {@code JOIN} sono rientrate sotto il {@code FROM},
 *     come le tabelle, e il loro {@code ON} di un livello in più
 * @param caseOnly cambia soltanto maiuscole e minuscole: spazi e a capo restano
 * @param alignParameters nei blocchi PL/SQL allinea nomi, direzioni e tipi dei parametri
 * @param alignAssignments nei blocchi PL/SQL allinea i {@code :=} di righe consecutive
 */
public record FormatOptions(int indent, Case keywordCase, Case identifierCase, int maxLineLength, boolean useTabs,
        boolean leadingCommas, boolean conditionsOnNewLine, boolean indentJoins, boolean caseOnly,
        boolean alignParameters, boolean alignAssignments) {

    /** Le opzioni della sola SQL, senza le scelte per i blocchi e per le sole maiuscole. */
    public FormatOptions(int indent, Case keywordCase, Case identifierCase, int maxLineLength, boolean useTabs,
            boolean leadingCommas, boolean conditionsOnNewLine, boolean indentJoins) {
        this(indent, keywordCase, identifierCase, maxLineLength, useTabs, leadingCommas, conditionsOnNewLine,
                indentJoins, false, false, false);
    }

    /** Come scrivere una parola. */
    public enum Case {
        /** Tutta maiuscola. */
        UPPER,
        /** Tutta minuscola. */
        LOWER,
        /** Come è scritta. */
        KEEP;

        /**
         * Applica la scelta a una parola.
         *
         * @param word la parola
         * @return la parola in maiuscolo, in minuscolo o com'era
         */
        public String apply(String word) {
            return switch (this) {
                case UPPER -> word.toUpperCase(Locale.ROOT);
                case LOWER -> word.toLowerCase(Locale.ROOT);
                case KEEP -> word;
            };
        }

        /**
         * La scelta dal suo nome, senza badare alle maiuscole.
         *
         * @param name {@code upper}, {@code lower} o {@code keep}
         * @param fallback la scelta se il nome è vuoto o sconosciuto
         * @return la scelta
         */
        public static Case parse(String name, Case fallback) {
            if (name == null) {
                return fallback;
            }
            for (Case c : values()) {
                if (c.name().equalsIgnoreCase(name.strip())) {
                    return c;
                }
            }
            return fallback;
        }
    }

    /** Quattro spazi, parole chiave maiuscole, nomi come sono, righe fino a 120 caratteri, AND/OR a capo. */
    public static final FormatOptions DEFAULT = new FormatOptions(4, Case.UPPER, Case.KEEP, 120, false, false, true,
            false);

    /**
     * Controlla le opzioni.
     *
     * @param indent spazi per livello di rientro
     * @param keywordCase maiuscole delle parole chiave
     * @param identifierCase maiuscole dei nomi
     * @param maxLineLength lunghezza massima delle righe, o 0
     * @param useTabs rientro con le tabulazioni
     * @param leadingCommas virgole a inizio riga
     * @param conditionsOnNewLine AND e OR a capo
     * @param indentJoins JOIN rientrate
     * @throws IllegalArgumentException se il rientro è minore di 1 o la lunghezza è negativa
     */
    public FormatOptions {
        if (indent < 1) {
            throw new IllegalArgumentException("Il rientro deve essere almeno 1");
        }
        if (maxLineLength < 0) {
            throw new IllegalArgumentException("La lunghezza massima non può essere negativa");
        }
        keywordCase = keywordCase == null ? Case.UPPER : keywordCase;
        identifierCase = identifierCase == null ? Case.KEEP : identifierCase;
    }

    /**
     * Le opzioni di base: le altre restano quelle di {@link #DEFAULT}.
     *
     * @param indent spazi per livello di rientro
     * @param uppercaseKeywords parole chiave maiuscole; altrimenti restano come sono scritte
     * @param maxLineLength lunghezza massima delle righe, o 0
     */
    public FormatOptions(int indent, boolean uppercaseKeywords, int maxLineLength) {
        this(indent, uppercaseKeywords ? Case.UPPER : Case.KEEP, Case.KEEP, maxLineLength, false, false, true, false);
    }

    /**
     * Vero se le parole chiave diventano maiuscole.
     *
     * @return {@code true} con {@link Case#UPPER}
     */
    public boolean uppercaseKeywords() {
        return keywordCase == Case.UPPER;
    }
}
