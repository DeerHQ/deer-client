package deer.client.driver.sqlserver;

import deer.client.core.Explanation;

enum SqlServerImportProblem implements Explanation.Code {
    NOT_REGISTERED_SERVERS("Il file non contiene server registrati riconoscibili");

    private final String italian;

    SqlServerImportProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sqlserverimport";
    }
}
