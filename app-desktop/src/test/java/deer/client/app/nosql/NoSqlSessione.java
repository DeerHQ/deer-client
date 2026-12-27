package deer.client.app.nosql;

import deer.client.app.AppContext;
import deer.client.app.editor.SessioneLungaSmoke;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;

/**
 * Gli spazi di lavoro non SQL della prova {@code sessione-lunga}, sui
 * due motori finti in memoria ({@link FakeDocuments}, {@link FakeKeyValues}):
 * nessun server. Ogni apertura apre una connessione, ogni chiusura la chiude.
 */
public final class NoSqlSessione {
    private NoSqlSessione() {}

    /**
     * Registra i motori finti, salva i due profili e dice come aprirli.
     *
     * @return i documenti (con una collezione aperta) e le chiavi (con una chiave aperta)
     * @throws Exception se i profili non si salvano
     */
    public static List<SessioneLungaSmoke.Kind> kinds(AppContext app, NoSqlWorkbench workbench) throws Exception {
        FakeDocuments fakeDocuments = new FakeDocuments();
        FakeKeyValues fakeKeys = new FakeKeyValues();
        app.noSql().register(fakeDocuments);
        app.noSql().register(fakeKeys);
        ConnectionProfile documents = profile("lunga-doc", "Sessione lunga (documenti)", FakeDocuments.ID, "negozio");
        ConnectionProfile keys = profile("lunga-kv", "Sessione lunga (chiavi)", FakeKeyValues.ID, "0");
        app.connections().save(documents);
        app.connections().save(keys);
        // La scheda a cui si è già chiesto di aprire la collezione o la chiave: debole, per non tenerla.
        List<WeakReference<Object>> asked = new java.util.ArrayList<>(List.of(new WeakReference<>(null),
                new WeakReference<>(null)));
        return List.of(new SessioneLungaSmoke.Kind("nosql_documenti", () -> {
            // Il motore finto ricorda le connessioni aperte: qui si conta solo quella della scheda.
            fakeDocuments.opened.clear();
            workbench.open(documents);
        }, tab -> {
            if (!(tab instanceof DocumentWorkspace d) || d.busy()) {
                return false;
            }
            if (asked.get(0).get() != d) {
                asked.set(0, new WeakReference<>(d));
                d.open("negozio", "ordini");
                return false;
            }
            if (d.documents().isEmpty()) {
                return false;
            }
            d.selectDocument(0);
            return true;
        }, List.of("deer.client.app.nosql.FakeDocuments$Store")),
                new SessioneLungaSmoke.Kind("nosql_chiavi", () -> {
                    fakeKeys.opened.clear();
                    workbench.open(keys);
                }, tab -> {
                    if (!(tab instanceof KeyValueWorkspace k) || k.busy() || k.keyList().isEmpty()) {
                        return false;
                    }
                    if (asked.get(1).get() != k) {
                        asked.set(1, new WeakReference<>(k));
                        k.openKey("utente:1");
                        return false;
                    }
                    return k.currentValue().isPresent();
                }, List.of("deer.client.app.nosql.FakeKeyValues$Store")));
    }

    private static ConnectionProfile profile(String id, String name, String driver, String db) {
        return new ConnectionProfile(id, name, driver, "", 0, db, "", "", Map.of(), Environment.DEV, "NoSQL", false,
                true, false);
    }
}
