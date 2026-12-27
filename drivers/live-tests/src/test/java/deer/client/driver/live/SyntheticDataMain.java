package deer.client.driver.live;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Prepara i dati sintetici dei banchi di prova. Si lancia con
 * {@code ./gradlew :drivers:live-tests:syntheticData -PsyntheticArgs="…"}.
 *
 * <pre>
 *   --file &lt;percorso.db&gt;         SQLite: il file da creare o completare
 *   (senza --file)               il motore di DEER_CLIENT_TEST_ENGINE, _URL e _PASSWORD
 *   --dimensione 10k,1m          righe della tabella a tipi misti (dc_dati_&lt;dimensione&gt;)
 *   --larghe 100,500             tabelle larghe di 100 e 500 colonne (dc_larga_&lt;colonne&gt;)
 *   --righe-larghe 10k           righe di ogni tabella larga
 *   --schema 10000               tabelle vuote dc_schema_00001…
 *   --seme 20261217              il seme: stesso seme, stessi dati
 * </pre>
 *
 * Stampa una riga {@code DATI} per tabella, con righe, millisecondi e impronta.
 * Toglie e ricrea solo le tabelle {@code dc_dati_*} e {@code dc_larga_*}.
 */
public final class SyntheticDataMain {
    private SyntheticDataMain() {}

    public static void main(String[] args) throws Exception {
        Path file = null;
        List<Long> sizes = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        long wideRows = 10_000;
        int schema = 0;
        long seed = SyntheticData.DEFAULT_SEED;
        for (int i = 0; i < args.length; i++) {
            String value = i + 1 < args.length ? args[i + 1] : "";
            switch (args[i]) {
                case "--file" -> file = Path.of(value);
                case "--dimensione" -> {
                    for (String s : value.split(",")) {
                        sizes.add(SyntheticData.size(s));
                    }
                }
                case "--larghe" -> {
                    for (String s : value.split(",")) {
                        widths.add(Integer.parseInt(s.strip()));
                    }
                }
                case "--righe-larghe" -> wideRows = SyntheticData.size(value);
                case "--schema" -> schema = (int) SyntheticData.size(value);
                case "--seme" -> seed = Long.parseLong(value);
                default -> throw new IllegalArgumentException("Argomento sconosciuto: " + args[i]);
            }
            i++;
        }
        if (sizes.isEmpty() && widths.isEmpty() && schema == 0) {
            sizes.add(10_000L);
        }
        Path drivers = Path.of(System.getProperty("java.io.tmpdir"), "deer-client-live-drivers");
        Files.createDirectories(drivers);
        String engine;
        Function<String, MetaNode> node;
        DatabaseSession session;
        if (file != null) {
            engine = "sqlite";
            node = SyntheticLoader::plain;
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            ConnectionProfile profile = new ConnectionProfile("dati", "dati sintetici", "sqlite", "", 0,
                    file.toAbsolutePath().toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
            session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(drivers)).open(profile, null);
        } else {
            LiveEngine live = LiveEngine.fromEnvironment();
            engine = live.id();
            node = name -> live.node(MetaKind.TABLE, name);
            session = live.open();
        }
        SyntheticTypes types = new SyntheticTypes(engine);
        try (DatabaseSession s = session) {
            SyntheticLoader loader = new SyntheticLoader(s, types, node, seed);
            System.out.println("DATI motore=" + engine + " seme=" + seed);
            for (long rows : sizes) {
                print(loader.mixed(rows));
            }
            for (int width : widths) {
                print(loader.wide(width, wideRows));
            }
            if (schema > 0) {
                print(loader.schema(schema, false));
            }
        }
    }

    private static void print(SyntheticLoader.Loaded l) {
        double perSecond = l.millis() == 0 ? 0 : l.rows() * 1000.0 / l.millis();
        System.out.printf(java.util.Locale.ROOT, "DATI tabella=%s righe=%d ms=%d righe/s=%.0f impronta=%s%n",
                l.table(), l.rows(), l.millis(), perSecond, l.checksum().isEmpty() ? "-" : l.checksum());
    }
}
