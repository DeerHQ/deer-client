package deer.client.analysis.dashboard;

import deer.client.core.Explanation;

/** Perché un file non è una dashboard che si possa leggere. */
public enum DashboardProblem implements Explanation.Code {
    NOT_A_DASHBOARD("Il file non è una dashboard di Deer Client"),
    NOT_A_DASHBOARD_BECAUSE("Il file non è una dashboard di Deer Client: {0}"),
    NEWER_DASHBOARD("La dashboard è stata scritta da una versione più recente di Deer Client");

    private final String italian;

    DashboardProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "dashboard";
    }
}
