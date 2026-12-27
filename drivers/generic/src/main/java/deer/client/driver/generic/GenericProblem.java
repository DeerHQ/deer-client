package deer.client.driver.generic;

import deer.client.core.Explanation;

/** Gli errori del driver JDBC generico. */
enum GenericProblem implements Explanation.Code {
    URL_REQUIRED("Il driver JDBC generico vuole l'URL scritto a mano");

    private final String italian;

    GenericProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "generic";
    }
}
