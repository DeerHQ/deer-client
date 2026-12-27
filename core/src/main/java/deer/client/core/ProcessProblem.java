package deer.client.core;


/** I motivi per cui un programma esterno non ha dato risposta ({@link ProcessRunner}). */
public enum ProcessProblem implements Explanation.Code {
    NO_ANSWER("Il programma non ha risposto entro {0} s: {1}"),
    INTERRUPTED("Interrotto");

    private final String italian;

    ProcessProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "process";
    }
}
