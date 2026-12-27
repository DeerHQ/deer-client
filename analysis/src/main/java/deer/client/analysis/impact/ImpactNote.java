package deer.client.analysis.impact;

import deer.client.core.Explanation;

/** Perché l'analisi d'impatto ha trovato una voce. */
enum ImpactNote implements Explanation.Code {
    COLUMN_NOT_IN_SOURCE("usa la tabella; la colonna non compare nel sorgente (forse con *)"),
    IN_CATALOG("dipendenza dichiarata nel catalogo"),
    TRIGGER("{0} sulla tabella"),
    TRIGGER_WITHOUT_COLUMN("{0} sulla tabella; la colonna non compare nel testo"),
    SOURCE_NAMES("il sorgente nomina {0}"),
    SCRIPT_NAMES("lo script nomina {0}"),
    SAVED_SQL_NAMES("il testo salvato nomina {0}"),
    VALUE_DIRECT("prende il valore dalla colonna direttamente, in {0}"),
    VALUE_IN_STEPS("prende il valore dalla colonna in {0} passaggi, in {1}"),
    READS("legge {0}, che deriva dalla colonna"),
    FILTERS("usa come condizione {0}, che deriva dalla colonna");

    private final String italian;

    ImpactNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "impact";
    }
}
