package deer.client.engine.plugins;

import deer.client.core.Explanation;

/** Perché un file della cartella dei plugin non si è caricato: il dettaglio accanto al motivo. */
public enum PluginProblem implements Explanation.Code {
    INCOMPATIBLE("richiede {0}, questa è la {1}"),
    BAD_REQUIREMENT("requisito non valido: {0}"),
    MISSING_ID("manca Plugin-Id"),
    MISSING_VERSION("manca Plugin-Version"),
    MISSING_REQUIRES("manca Plugin-Requires"),
    DEPENDENCIES("Plugin-Dependencies non è supportato"),
    ENTRY_NAME("nome di voce non ammesso: {0}"),
    ZIP_ENTRY_NAME("Nome di voce non ammesso: {0}"),
    ENTRY_OUTSIDE("Voce fuori dalla cartella: {0}"),
    DIFFERENT_SIGNERS("firmatari diversi in {0}"),
    UNSIGNED_ENTRY("voce non firmata: {0}"),
    SEVERAL_SIGNERS("più firmatari"),
    STATE("stato {0}"),
    STATE_BECAUSE("stato {0}: {1}");

    private final String italian;

    PluginProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "pluginfile";
    }
}
