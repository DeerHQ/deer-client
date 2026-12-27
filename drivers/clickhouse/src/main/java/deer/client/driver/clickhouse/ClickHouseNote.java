package deer.client.driver.clickhouse;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del SQL di ClickHouse dove il motore non ha l'istruzione. */
enum ClickHouseNote implements Explanation.Code {
    NO_SEQUENCES("ClickHouse non ha sequenze: usa generateSerialID o un UUID."),
    NO_MERGE("ClickHouse non ha MERGE: con ReplacingMergeTree basta un INSERT.");

    private final String italian;

    ClickHouseNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "clickhouse";
    }
}
