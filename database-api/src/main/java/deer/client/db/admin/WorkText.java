package deer.client.db.admin;

import deer.client.core.Explanation;

/** Testi delle finestre di risorse, ASM, APEX e aggiornamento di versione. */
public enum WorkText implements Explanation.Code {
    PERMISSION("Mancano i permessi sulle viste di sistema, o il componente del server non è installato."),
    //+
    ;

    private final String italian;

    WorkText(String italian) {
        this.italian = italian;
    }

    /** Il testo da mostrare. */
    public Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "work";
    }
}
