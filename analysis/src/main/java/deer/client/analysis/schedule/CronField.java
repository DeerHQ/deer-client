package deer.client.analysis.schedule;

import deer.client.core.Explanation;

/** I cinque campi di un'espressione cron, come si nominano in un errore. */
public enum CronField implements Explanation.Code {
    MINUTE("minuto"),
    HOUR("ora"),
    DAY_OF_MONTH("giorno del mese"),
    MONTH("mese"),
    DAY_OF_WEEK("giorno della settimana");

    private final String italian;

    CronField(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "cronField";
    }
}
