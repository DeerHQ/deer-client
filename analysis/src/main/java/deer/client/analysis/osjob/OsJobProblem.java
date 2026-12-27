package deer.client.analysis.osjob;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;

/** Perché una pianificazione non diventa un job del sistema. */
public enum OsJobProblem implements Explanation.Code {
    BAD_ID("Identificatore del job non valido: {0}"),
    NO_COMMAND("Comando vuoto"),
    TOO_MANY_COMBINATIONS("L'espressione cron dà {0} combinazioni: launchd ne accetta al più {1} qui. Usa una pianificazione più semplice."),
    NOT_A_CALENDAR_INTERVAL("Ogni N minuti non è un intervallo di calendario"),
    MACOS_MIXED_DAYS("Su macOS non si può richiedere che il giorno del mese e quello della settimana corrispondano entrambi. Semplifica la pianificazione."),
    WINDOWS_MIXED_DAYS("Su Windows un'espressione cron con il giorno della settimana insieme al giorno del mese o ai mesi non si traduce: semplificala."),
    WINDOWS_TOO_MANY_TIMES("L'espressione cron dà {0} orari al giorno: su Windows se ne accettano al più {1}. Usa «ogni N minuti»."),
    NOT_A_CALENDAR_EXPRESSION("Ogni N minuti non è un'espressione di calendario");

    private final String italian;

    OsJobProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "osjob";
    }

    ExplainedArgumentException refuse(Object... args) {
        return new ExplainedArgumentException(Explanation.of(this, args));
    }
}
