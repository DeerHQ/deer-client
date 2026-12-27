package deer.client.analysis.anonymize;

import java.sql.Types;
import java.util.Locale;
import java.util.Set;

/**
 * Che cosa diventa il valore di una colonna nella copia anonimizzata. Ogni
 * strategia tiene il formato del valore d'origine: un'email resta un'email,
 * un IBAN resta un IBAN con le cifre di controllo giuste, una data si sposta
 * di qualche mese, un testo tiene lunghezza, maiuscole, cifre e
 * punteggiatura.
 */
public enum MaskStrategy {
    /** Il valore com'è: per una colonna sensibile solo con una scelta esplicita. */
    CLEAR,
    /** Un indirizzo finto su un dominio riservato agli esempi ({@code example.com}). */
    EMAIL,
    /** Un nome proprio. */
    FIRST_NAME,
    /** Un cognome. */
    LAST_NAME,
    /** Nome e cognome. */
    FULL_NAME,
    /** Un numero di telefono con lo stesso formato e lo stesso prefisso internazionale. */
    PHONE,
    /** Un codice nel formato IBAN, con le cifre di controllo ricalcolate. */
    IBAN,
    /** La data spostata di un numero di giorni, mai zero. */
    DATE_SHIFT,
    /** Un numero con le stesse cifre e lo stesso segno. */
    NUMBER,
    /** Un testo con le stesse classi di caratteri: lettere, cifre, il resto com'è. */
    TEXT,
    /** Nessun valore. */
    NULL;

    private static final Set<String> FIRST = Set.of("nome", "first_name", "firstname", "given_name", "givenname",
            "name_first", "prenome");
    private static final Set<String> LAST = Set.of("cognome", "last_name", "lastname", "surname", "family_name",
            "familyname", "name_last");
    private static final Set<String> FULL = Set.of("nominativo", "full_name", "fullname", "name", "intestatario",
            "contact_name", "customer_name", "nome_completo", "display_name");

    /** Vero se il valore d'origine non arriva nella copia. */
    public boolean masks() {
        return this != CLEAR;
    }

    /** Vero se due valori d'origine diversi danno sempre valori finti diversi: serve alle chiavi. */
    public boolean unique() {
        return switch (this) {
            case EMAIL, PHONE, IBAN, NUMBER, TEXT -> true;
            default -> false;
        };
    }

    /**
     * La strategia che si propone per una colonna sensibile, dal nome e dal
     * tipo JDBC.
     *
     * @param column il nome della colonna
     * @param jdbcType il tipo, da {@link java.sql.Types}
     */
    public static MaskStrategy guess(String column, int jdbcType) {
        String c = column == null ? "" : column.toLowerCase(Locale.ROOT);
        if (c.contains("mail")) {
            return EMAIL;
        }
        if (c.contains("iban")) {
            return IBAN;
        }
        if (c.contains("phone") || c.contains("telefono") || c.contains("cellulare") || c.contains("mobile")
                || c.equals("tel") || c.startsWith("tel_") || c.endsWith("_tel") || c.contains("fax")) {
            return PHONE;
        }
        if (FIRST.contains(c)) {
            return FIRST_NAME;
        }
        if (LAST.contains(c) || c.contains("cognome") || c.contains("surname")) {
            return LAST_NAME;
        }
        if (FULL.contains(c)) {
            return FULL_NAME;
        }
        if (temporal(jdbcType) || c.contains("birth") || c.contains("nascita")) {
            return DATE_SHIFT;
        }
        if (numeric(jdbcType)) {
            return NUMBER;
        }
        return TEXT;
    }

    static boolean temporal(int jdbcType) {
        return switch (jdbcType) {
            case Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> true;
            default -> false;
        };
    }

    static boolean numeric(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL,
                    Types.FLOAT, Types.DOUBLE, Types.REAL -> true;
            default -> false;
        };
    }
}
