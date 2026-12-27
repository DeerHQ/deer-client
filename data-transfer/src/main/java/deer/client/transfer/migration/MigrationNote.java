package deer.client.transfer.migration;

import deer.client.core.Explanation;

/** I commenti dei file di migrazione. */
enum MigrationNote implements Explanation.Code {
    GENERATED("Generata da Deer Client.");

    private final String italian;

    MigrationNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "migration";
    }
}
