package deer.client.db;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del DDL comune, quando un'istruzione non si può scrivere. */
enum DdlNote implements Explanation.Code {
    UNAVAILABLE("Il DDL di {0} «{1}» non è disponibile per questo database."),
    OBJECT_MISSING("L’oggetto «{0}» non esiste più o è stato rinominato."),
    FOREIGN_KEY_WITHOUT_NAME("La chiave esterna ({0}) di «{1}» non ha nome: toglila a mano o ricostruisci la tabella."),
    INDEX_NOT_WRITTEN("L'indice «{0}» di «{1}» non è stato scritto: {2}. Qui imporrebbe un'altra cosa: "
            + "crealo a mano, se serve."),
    NOT_REBUILT("Di «{0}» questo DDL non riporta: {1}."),
    NO_DROP("«{0}» non si toglie con DROP."),
    NO_RENAME("«{0}» non si rinomina da qui: ricrealo con il nome nuovo.");

    private final String italian;

    DdlNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "ddl";
    }
}
