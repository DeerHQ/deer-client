package deer.client.driver.mysql;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del DDL di MySQL e MariaDB. */
enum MySqlNote implements Explanation.Code {
    NO_SEQUENCES("{0} non ha sequenze qui: usa AUTO_INCREMENT."),
    PARTITION("Partizione {0} di {1}: {2}\n"
            + "La definizione completa è in SHOW CREATE TABLE {1}.");

    private final String italian;

    MySqlNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "mysql";
    }
}
