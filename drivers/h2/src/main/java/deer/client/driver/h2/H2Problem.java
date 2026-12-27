package deer.client.driver.h2;

import deer.client.core.Explanation;

/** Gli errori di H2. */
enum H2Problem implements Explanation.Code {
    SEMICOLON_IN_PATH("Il percorso del database H2 non può contenere «;»");

    private final String italian;

    H2Problem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "h2";
    }
}
