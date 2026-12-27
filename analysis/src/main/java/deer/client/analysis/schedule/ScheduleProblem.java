package deer.client.analysis.schedule;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;

/** Perché una pianificazione o un'espressione cron non va bene. */
public enum ScheduleProblem implements Explanation.Code {
    CRON_EMPTY("Espressione cron vuota"),
    CRON_UNKNOWN_MACRO("Abbreviazione cron sconosciuta: {0}"),
    CRON_FIELD_COUNT("Un'espressione cron ha cinque campi (minuto ora giorno mese giorno-della-settimana), "
            + "non {0}: {1}"),
    CRON_EMPTY_ITEM("Campo {0} con una voce vuota: {1}"),
    CRON_REVERSED_RANGE("Intervallo al contrario nel campo {0}: {1}"),
    CRON_BAD_VALUE("Valore non valido nel campo {0}: {1}"),
    CRON_OUT_OF_RANGE("Il campo {0} va da {1} a {2}, non {3}"),
    NO_WEEKDAY("Scegli almeno un giorno della settimana"),
    MINUTES_OUT_OF_RANGE("L'intervallo va da 1 minuto a una settimana, non {0}"),
    BAD_TIME("Ora non valida, si scrive HH:mm: {0}");

    private final String italian;

    ScheduleProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "schedule";
    }

    ExplainedArgumentException refuse(Object... args) {
        return new ExplainedArgumentException(Explanation.of(this, args));
    }
}
