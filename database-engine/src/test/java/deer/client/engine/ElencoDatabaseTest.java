package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ServerDatabase;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** L'elenco dei database si legge da solo: nessuna query sugli oggetti di un database che non è aperto. */
class ElencoDatabaseTest {
    @Test
    void lElencoNonLeggeGliOggettiDeiDatabase() {
        List<String> calls = new ArrayList<>();
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    calls.add(method.getName());
                    return method.getReturnType() == boolean.class ? false : null;
                });
        InvocationHandler fake = (proxy, method, args) -> switch (method.getName()) {
            case "listsDatabases" -> true;
            case "databases" -> List.of(new ServerDatabase("uno", ServerDatabase.State.ONLINE, false),
                    new ServerDatabase("due", ServerDatabase.State.OFFLINE, false),
                    new ServerDatabase("tre", ServerDatabase.State.NO_ACCESS, false),
                    new ServerDatabase("master", ServerDatabase.State.ONLINE, true));
            default -> InvocationHandler.invokeDefault(proxy, method, args);
        };
        DatabasePlugin plugin = (DatabasePlugin) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DatabasePlugin.class}, fake);
        try (MetadataService metadata = new MetadataService(plugin, () -> connection)) {
            List<MetaNode> found = metadata.children(MetadataService.DATABASES).join().stream()
                    .filter(n -> n.kind() == MetaKind.CATALOG).toList();

            assertEquals(List.of("uno", "due", "tre"), found.stream().map(MetaNode::name).toList());
            assertEquals(List.of("ONLINE", "OFFLINE", "NO_ACCESS"), found.stream().map(MetaNode::detail).toList());
            assertEquals(List.of(false, true, true), found.stream().map(MetaNode::leaf).toList());
        }
        assertEquals(List.of(), calls.stream().filter(c -> c.startsWith("prepare") || c.startsWith("createStatement")
                || c.equals("getMetaData")).toList());
    }
}
