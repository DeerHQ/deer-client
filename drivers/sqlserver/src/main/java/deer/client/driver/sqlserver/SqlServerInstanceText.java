package deer.client.driver.sqlserver;

import deer.client.core.Explanation;

/** I testi dei gruppi di disponibilità. */
enum SqlServerInstanceText implements Explanation.Code {
    REPLICAS("Repliche"),
    DATABASES("Database dei gruppi"),
    LISTENERS("Listener"),
    HELP("Serve il permesso VIEW SERVER STATE. Sulla primaria si vedono tutte le repliche, su una secondaria solo "
            + "la propria. Il passaggio si esegue collegati alla replica secondaria che deve diventare primaria."),
    FAILOVER("Passa a questa replica"),
    FAILOVER_NOTE("La replica collegata diventa primaria: le connessioni alla primaria attuale si interrompono e le "
            + "transazioni aperte vengono annullate. Si torna indietro con un altro passaggio, quando l'altra "
            + "replica è di nuovo sincronizzata."),
    NOT_LOCAL("Il passaggio si esegue sulla replica di destinazione: collegati a quel server."),
    NOT_SECONDARY("Questa replica non è secondaria."),
    NOT_SYNCHRONOUS("La replica è in commit asincrono: non può essere sincronizzata, e il passaggio con perdita di "
            + "dati non si propone."),
    NOT_SYNCHRONIZED("La replica non è sincronizzata: il passaggio perderebbe dati. Aspetta che torni "
            + "SYNCHRONIZED.");

    private final String italian;

    SqlServerInstanceText(String italian) {
        this.italian = italian;
    }

    Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sqlserverInstance";
    }
}
