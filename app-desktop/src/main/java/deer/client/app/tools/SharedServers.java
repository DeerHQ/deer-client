package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.db.ImportedConnection;
import deer.client.engine.ExecutionOptions;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.control.ChoiceDialog;

/** Legge l'elenco dei server tenuto su un server centrale e propone di crearne le connessioni. Non scrive nulla lì. */
final class SharedServers {

    private SharedServers() {}

    static void show(AppContext app) {
        String title = I18n.t("shared.title");
        Map<String, ConnectionProfile> usable = new LinkedHashMap<>();
        app.sqlConnections().stream().filter(p -> app.plugins().byId(p.driverId())
                .flatMap(d -> d.sharedServersSql()).isPresent()).forEach(p -> usable.put(p.name(), p));
        if (usable.isEmpty()) {
            Fx.info(title, I18n.t("shared.none"));
            return;
        }
        List<String> names = List.copyOf(usable.keySet());
        ChoiceDialog<String> choice = new ChoiceDialog<>(names.getFirst(), names);
        choice.initOwner(Fx.owner());
        choice.setTitle(title);
        choice.setHeaderText(I18n.t("shared.header"));
        ConnectionProfile central = choice.showAndWait().map(usable::get).orElse(null);
        if (central == null) {
            return;
        }
        var plugin = app.plugins().byId(central.driverId()).orElseThrow();
        String sql = plugin.sharedServersSql().orElseThrow();
        var exec = new ExecutionOptions(app.settings().fetchSize(), 5000, false);
        Fx.on(app.sessions().connect(central).thenCompose(s -> s.execute(sql, exec)), result -> {
            List<ImportedConnection> found = new ArrayList<>();
            if (result instanceof ExecutionResult.Rows rows) {
                for (List<Object> row : rows.rows()) {
                    found.add(entry(plugin.id(), String.valueOf(row.get(0)), String.valueOf(row.get(1)),
                            String.valueOf(row.get(2))));
                }
            }
            if (found.isEmpty()) {
                Fx.info(title, I18n.t("shared.empty"));
                return;
            }
            try {
                ImportFromToolDialog.importConnections(app, found);
            } catch (IOException e) {
                Fx.error(title, e);
            }
        }, e -> Fx.error(title, e));
    }

    private static ImportedConnection entry(String pluginId, String folder, String name, String server) {
        int comma = server.indexOf(',');
        boolean hasPort = comma > 0 && server.substring(comma + 1).strip().matches("\\d{1,5}");
        return new ImportedConnection(name, pluginId, pluginId, hasPort ? server.substring(0, comma) : server,
                hasPort ? Integer.parseInt(server.substring(comma + 1).strip()) : 1433, "", "", "", Map.of(), folder,
                null, List.of(), null);
    }
}
