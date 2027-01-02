package deer.client.db.jobs;

import deer.client.core.Explanation;

/** I motivi per cui un job non parte, e le richieste incomplete. */
public enum JobText implements Explanation.Code {
    DISABLED("il job è disabilitato"),
    SERVICE_STOPPED("il servizio dei job è fermo"),
    NO_AGENT("questa edizione non ha il servizio dei job"),
    OWN_ONLY("con i tuoi ruoli si vedono solo i tuoi job"),
    NO_SCHEDULE("nessuna pianificazione attiva"),
    NO_SERVER("il job non è assegnato a un server"),
    NO_STEPS("il job non ha passi"),
    WINDOW_CLOSED("la finestra {0} è chiusa"),
    TOO_MANY_FAILURES("fermato dopo troppi errori ({0})"),
    CLASS_SERVICE_STOPPED("il servizio {0} della classe non è attivo"),
    PROCESS_LIMIT("occupati tutti i {0} processi dei job"),
    NAME_REQUIRED("serve il nome del job"),
    STEP_REQUIRED("serve almeno un passo con nome e comando"),
    ONE_STEP("questo motore ha un passo solo per job"),
    SCHEDULE_INCOMPLETE("pianificazione incompleta: {0}"),
    ONE_SCHEDULE("questo motore ha una pianificazione sola per job"),
    OPERATORS("Operatori dei job"),
    ALERTS("Avvisi dei job"),
    MAIL_LOG("Registro della posta del server"),
    CHAIN_STEPS("Passi delle catene in corso"),
    OLD_JOBS("Job di DBMS_JOB"),
    VIEW_PERMISSION("servono i permessi di lettura sulle viste dei job del server");

    private final String italian;

    JobText(String italian) {
        this.italian = italian;
    }

    public Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "job";
    }
}
