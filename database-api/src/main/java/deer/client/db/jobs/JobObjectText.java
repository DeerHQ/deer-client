package deer.client.db.jobs;

import deer.client.core.Explanation;

/** Titoli e campi dei moduli per gli oggetti intorno ai job. */
public enum JobObjectText implements Explanation.Code {
    OPERATOR("Operatori"),
    ALERT("Avvisi"),
    MAIL_ACCOUNT("Account di posta"),
    MAIL_PROFILE("Profili di posta"),
    TEST_MESSAGE("Messaggio di prova"),
    PROGRAM("Programmi"),
    SCHEDULE("Orari"),
    JOB_CLASS("Classi"),
    WINDOW("Finestre"),
    CHAIN("Catene"),
    CHAIN_STEP("Passi delle catene"),
    CHAIN_RULE("Regole delle catene"),
    OLD_JOB("Job di DBMS_JOB"),
    TO_SCHEDULER("Passa allo Scheduler"),
    NAME("Nome"),
    ENABLED("Abilitato"),
    EMAIL("Indirizzo di posta"),
    MESSAGE_ID("Numero di errore (0 per nessuno)"),
    SEVERITY("Gravità (0 per nessuna)"),
    CONDITION("Condizione sul contatore di prestazioni"),
    DATABASE("Database (vuoto per tutti)"),
    DELAY("Secondi fra due risposte"),
    RUN_JOB("Job da avviare"),
    NOTIFY("Operatore da avvisare"),
    DISPLAY_NAME("Nome mostrato"),
    SERVER("Server di posta"),
    PORT("Porta"),
    USERNAME("Utente"),
    PASSWORD("Password (vuota: invariata)"),
    SSL("Connessione cifrata"),
    DESCRIPTION("Descrizione"),
    ACCOUNT("Account"),
    PROFILE("Profilo"),
    RECIPIENTS("Destinatari"),
    SUBJECT("Oggetto"),
    BODY("Testo"),
    TYPE("Tipo"),
    ACTION("Comando o procedura"),
    ARGUMENTS("Numero di argomenti"),
    COMMENTS("Commento"),
    START("Inizio (AAAA-MM-GG HH:MI:SS +HH:MM)"),
    REPEAT("Intervallo di ripetizione"),
    END("Fine (AAAA-MM-GG HH:MI:SS +HH:MM)"),
    CONSUMER_GROUP("Gruppo di risorse"),
    SERVICE("Servizio"),
    LOGGING("Livello di registrazione"),
    LOG_HISTORY("Giorni di storia"),
    RESOURCE_PLAN("Piano delle risorse"),
    DURATION("Durata in minuti"),
    PRIORITY("Priorità"),
    CHAIN_NAME("Catena (schema.nome)"),
    STEP("Passo"),
    PROGRAM_NAME("Programma o catena del passo"),
    SKIP("Salta il passo"),
    PAUSE("Sospendi dopo il passo"),
    RULE_CONDITION("Condizione"),
    RULE_ACTION("Azione"),
    REQUIRED("manca un valore obbligatorio: {0}"),
    NOT_A_NUMBER("serve un numero intero: {0}");

    private final String italian;

    JobObjectText(String italian) {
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
        return "jobobject";
    }
}
