package deer.client.driver.trino;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del SQL di Trino dove il motore non ha l'istruzione. */
enum TrinoNote implements Explanation.Code {
    NO_SEQUENCES("Trino non ha sequenze."),
    CONNECTOR("Se accettare NOT NULL, i commenti e alcuni tipi lo decide il connettore del catalogo di Trino: al primo "
            + "rifiuto lo script si ferma, e le tabelle già create restano."),
    NO_SET_NOT_NULL("Trino non rende obbligatoria una colonna che c'è già: «{0}» di «{1}» resta facoltativa."),
    NO_DROP_NOT_NULL_QUOTED("Trino non può rimuovere NOT NULL da «{0}» di «{1}» perché il nome richiede le "
            + "virgolette. La colonna resta obbligatoria."),
    NO_DEFAULT_TO_DROP("Trino non ha valori predefiniti: «{0}» di «{1}» non ne ha da togliere."),
    NO_LITERAL("La colonna «{0}» è di tipo {1}: da ciò che mostra la griglia non si ricava un valore che Trino "
            + "accetti. Per copiare la riga usa INSERT INTO … SELECT.");

    private final String italian;

    TrinoNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "trino";
    }
}
