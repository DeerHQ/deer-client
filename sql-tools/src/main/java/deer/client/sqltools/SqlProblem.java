package deer.client.sqltools;

import deer.client.core.Explanation;

/** Perché il valore di un parametro non si può scrivere nel testo SQL. */
public enum SqlProblem implements Explanation.Code {
    BACKSLASH("Una stringa con la barra rovesciata non si sostituisce in modo sicuro in questo dialetto"),
    NULL_CHARACTER("Una stringa non può contenere il carattere nullo");

    private final String italian;

    SqlProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sql";
    }
}
