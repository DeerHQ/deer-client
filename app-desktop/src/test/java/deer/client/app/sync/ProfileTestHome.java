package deer.client.app.sync;

import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.app.WorkspaceState;
import deer.client.app.features.SqlTemplate;
import deer.client.app.features.SqlTemplates;
import deer.client.app.shell.Workspaces;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Una cartella d'installazione di prova, con un po' di tutto: per i test del
 * profilo e per la prova con due cartelle dell'interfaccia.
 */
public final class ProfileTestHome {
    private ProfileTestHome() {}

    /** Le cartelle {@code config} e {@code data} dentro {@code root}. */
    public static ProfileStores.Dirs dirs(Path root) throws IOException {
        Files.createDirectories(root.resolve("config"));
        Files.createDirectories(root.resolve("data"));
        return new ProfileStores.Dirs(root.resolve("config"), root.resolve("data"));
    }

    /**
     * Riempie la cartella: una connessione con una proprietà segreta (come
     * l'avrebbe scritta una versione vecchia) e una password salvata nel
     * portachiavi, preferenze, una scorciatoia, la barra, uno snippet, una
     * preferita, una dashboard, un workspace e una chiave virtuale.
     *
     * @param secret il valore della proprietà segreta, che non deve finire nel profilo
     * @return l'id della connessione
     */
    public static String fill(ProfileStores.Dirs d, String secret) throws IOException {
        ConnectionProfile p = new ConnectionProfile("c-negozio", "Negozio", "sqlite", "", 0, "negozio.db", "ada",
                "", Map.of("password", secret), Environment.TEST, "Prove", false, true, true);
        ObjectNode doc = ProfileJson.MAPPER.createObjectNode();
        doc.put("format", 1);
        doc.putArray("connections").add(ProfileJson.tree(p));
        ProfileJson.write(d.config().resolve("connections.json"), doc);

        ObjectNode settings = ProfileJson.MAPPER.createObjectNode();
        settings.put("theme", "dark");
        settings.put("pageSize", 500);
        settings.put("width", 1111.0);
        settings.put("scriptsFolder", "/una/cartella/locale");
        ProfileJson.write(d.config().resolve("settings.json"), settings);

        ObjectNode shell = ProfileJson.MAPPER.createObjectNode();
        shell.putArray("toolbar").add("menu.newScript").add("|").add("menu.open");
        shell.putObject("shortcuts").put("menu.newScript", "Shortcut+Alt+N");
        shell.put("workspace", "locale");
        ProfileJson.write(d.config().resolve("shell.json"), shell);

        SqlTemplates templates = new SqlTemplates(d.config());
        List<SqlTemplate> all = new ArrayList<>(templates.all());
        all.add(new SqlTemplate("ordini", "Gli ordini di oggi", "SELECT * FROM ordini WHERE creato >= CURRENT_DATE"));
        templates.setAll(all);
        templates.save();

        new FavoriteQueries(d.config()).put(new FavoriteQueries.Favorite("f-1", "Clienti di una città", "",
                "SELECT * FROM clienti WHERE citta = :citta", null));
        new DashboardStore(d.config()).save(Dashboard.of("Vendite", 3, List.of()));
        new Workspaces(d.data()).write("Analisi", WorkspaceState.empty());

        ObjectNode vk = ProfileJson.MAPPER.createObjectNode();
        ObjectNode entry = vk.putObject("connections").putObject("c-negozio");
        entry.putArray("keys").addObject().put("schema", "").put("table", "ordini")
                .put("refSchema", "").put("refTable", "clienti");
        ((ObjectNode) entry.get("keys").get(0)).putArray("columns").add("cliente_id");
        ((ObjectNode) entry.get("keys").get(0)).putArray("refColumns").add("id");
        entry.putObject("dictionaries");
        ProfileJson.write(d.data().resolve("virtual-keys.json"), vk);
        return p.id();
    }
}
