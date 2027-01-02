package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleNetworkText.*;

import deer.client.db.ImportedConnection;
import deer.client.db.admin.NetworkFiles;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** File di rete di Oracle e stato di listener e servizi. */
final class OracleNetwork implements NetworkFiles {
    static ServerPanel panel() {
        return new ServerPanel("listener", PANEL.text(), List.of(
                new ServerView("ora.network.listener", LISTENER.text(),
                        "SELECT network, type, value FROM v$listener_network ORDER BY 1, 2", PERMISSION.text()),
                new ServerView("ora.network.services", SERVICES.text(),
                        "SELECT name, network_name, con_id FROM v$active_services ORDER BY 1", PERMISSION.text())));
    }

    /** Parentesi bilanciate, fuori dai commenti di riga e dalle stringhe fra virgolette. */
    @Override
    public int errorLine(String text) {
        int depth = 0;
        int line = 1;
        int opened = 0;
        boolean quoted = false;
        boolean comment = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                line++;
                comment = false;
            } else if (comment) {
                continue;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (quoted) {
                continue;
            } else if (c == '#') {
                comment = true;
            } else if (c == '(') {
                if (depth++ == 0) {
                    opened = line;
                }
            } else if (c == ')' && --depth < 0) {
                return line;
            }
        }
        return depth > 0 || quoted ? Math.max(opened, 1) : 0;
    }

    @Override
    public Probe probe(ImportedConnection target) {
        boolean sid = Boolean.parseBoolean(target.properties().get(OraclePlugin.SID_PROPERTY));
        return TnsProbe.probe(target.host(), target.port() == 0 ? 1521 : target.port(), target.database(), sid);
    }

    @Override
    public String ldapUrl(String server, int port, String base, String name) {
        return "jdbc:oracle:thin:@ldap://" + server + ":" + port + "/" + name + ",cn=OracleContext," + base;
    }

    @Override
    public String walletUrl(String folder, String alias) {
        return "jdbc:oracle:thin:@" + alias + "?TNS_ADMIN=" + folder.replace('\\', '/');
    }

    @Override
    public Map<String, String> walletStore(String folder) {
        String file = folder.replace('\\', '/') + "/ewallet.p12";
        if (!java.nio.file.Files.isRegularFile(java.nio.file.Path.of(file))) {
            return Map.of();
        }
        // Le sole classi di sicurezza del JDK: il wallet SSO chiederebbe oraclepki, che non è incluso.
        return Map.of("javax.net.ssl.keyStore", file, "javax.net.ssl.keyStoreType", "PKCS12",
                "javax.net.ssl.trustStore", file, "javax.net.ssl.trustStoreType", "PKCS12");
    }

    @Override
    public List<String> aliases(String text) {
        try {
            return new TnsNamesFormat().parse(text).stream().map(ImportedConnection::name).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    @Override
    public Optional<ImportedConnection> alias(String text, String alias) {
        try {
            return new TnsNamesFormat().parse(text).stream().filter(c -> c.name().equalsIgnoreCase(alias.strip()))
                    .findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
