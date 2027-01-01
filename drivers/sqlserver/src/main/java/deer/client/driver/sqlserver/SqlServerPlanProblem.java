package deer.client.driver.sqlserver;

import deer.client.core.Explanation;

/** Gli errori del piano di esecuzione. */
enum SqlServerPlanProblem implements Explanation.Code {
    NO_SHOWPLAN("Manca il permesso SHOWPLAN su questo database: senza non si può avere né il piano stimato né "
            + "quello misurato.");

    private final String italian;

    SqlServerPlanProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sqlserver";
    }
}
