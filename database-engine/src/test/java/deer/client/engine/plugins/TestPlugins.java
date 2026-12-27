package deer.client.engine.plugins;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Costruisce plugin di prova durante i test: compila una classe
 * {@code DatabasePlugin}, la mette in un jar (o in uno zip) con il manifest
 * PF4J e la firma con {@code keytool} e {@code jarsigner} del JDK. La password
 * del keystore è casuale e passa nell'ambiente del processo, mai negli
 * argomenti.
 */
final class TestPlugins {
    private static final String PASSWORD_ENV = "DEER_TEST_KEYSTORE_PASSWORD";

    private final Path dir;
    private final String password;

    TestPlugins(Path dir) {
        this.dir = dir;
        byte[] random = new byte[18];
        new SecureRandom().nextBytes(random);
        this.password = HexFormat.of().formatHex(random);
    }

    /** Un keystore PKCS12 con una chiave EC autofirmata. */
    record Key(Path keystore, String alias, String fingerprint) {}

    Key key(String alias, String commonName) throws Exception {
        Path ks = dir.resolve(alias + ".p12");
        run(tool("keytool"), "-genkeypair", "-alias", alias, "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=" + commonName + ", O=Deer Client test", "-validity", "3650", "-storetype", "PKCS12",
                "-keystore", ks.toString(), "-storepass:env", PASSWORD_ENV, "-keypass:env", PASSWORD_ENV);
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(ks)) {
            store.load(in, password.toCharArray());
        }
        X509Certificate cert = (X509Certificate) store.getCertificate(alias);
        return new Key(ks, alias, SignedJarVerifier.fingerprint(cert));
    }

    /** Firma il file sul posto. */
    void sign(Path file, Key key) throws Exception {
        run(tool("jarsigner"), "-keystore", key.keystore().toString(), "-storetype", "PKCS12",
                "-storepass:env", PASSWORD_ENV, file.toString(), key.alias());
    }

    /** I file di un plugin: la sorgente di un {@code DatabasePlugin} e gli attributi del manifest. */
    static final class Spec {
        final String pluginId;
        final Map<String, String> manifest = new LinkedHashMap<>();
        final List<String> databaseIds = new ArrayList<>();
        boolean serviceFile;
        String pluginClass;

        Spec(String pluginId, String... databaseIds) {
            this.pluginId = pluginId;
            this.databaseIds.addAll(List.of(databaseIds));
            manifest.put("Plugin-Id", pluginId);
            manifest.put("Plugin-Version", "1.2.3");
            manifest.put("Plugin-Requires", ">=0.1.0");
            manifest.put("Plugin-Provider", "Deer Client test");
        }

        Spec attr(String name, String value) {
            if (value == null) {
                manifest.remove(name);
            } else {
                manifest.put(name, value);
            }
            return this;
        }

        /** Le estensioni dichiarate in {@code META-INF/services} invece che in {@code extensions.idx}. */
        Spec viaServiceFile() {
            serviceFile = true;
            return this;
        }

        /** Una classe {@code org.pf4j.Plugin} che non esiste: il plugin fallisce al caricamento. */
        Spec brokenPluginClass() {
            pluginClass = "esempio.NonEsiste";
            return attr("Plugin-Class", pluginClass);
        }
    }

    /** Il jar del plugin, non firmato. */
    Path jar(String fileName, Spec spec) throws Exception {
        Path classes = compile(spec);
        Path jar = dir.resolve("out").resolve(fileName);
        Files.createDirectories(jar.getParent());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest(spec))) {
            addTree(out, classes, "");
            addEntry(out, "esempio/" + pkg(spec) + "/readme.txt", "contenuto originale\n");
        }
        return jar;
    }

    /** Lo zip del plugin ({@code classes/} e manifest alla radice), non firmato. */
    Path zip(String fileName, Spec spec) throws Exception {
        Path classes = compile(spec);
        Path zip = dir.resolve("out").resolve(fileName);
        Files.createDirectories(zip.getParent());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(zip), manifest(spec))) {
            addTree(out, classes, "classes/");
        }
        return zip;
    }

    /** Riscrive il file cambiando il contenuto di una voce, firma compresa. */
    static void tamper(Path file, String entryName, String content) throws IOException {
        rewrite(file, entryName, content, null);
    }

    /** Riscrive il file aggiungendo una voce che la firma non copre. */
    static void addUnsigned(Path file, String entryName, String content) throws IOException {
        rewrite(file, null, null, Map.entry(entryName, content));
    }

    private static void rewrite(Path file, String replace, String content, Map.Entry<String, String> extra)
            throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (ZipFile in = new ZipFile(file.toFile()); ZipOutputStream out = new ZipOutputStream(
                Files.newOutputStream(tmp))) {
            for (ZipEntry e : java.util.Collections.list(in.entries())) {
                out.putNextEntry(new ZipEntry(e.getName()));
                if (e.getName().equals(replace)) {
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                } else {
                    try (InputStream data = in.getInputStream(e)) {
                        data.transferTo(out);
                    }
                }
                out.closeEntry();
            }
            if (extra != null) {
                out.putNextEntry(new ZipEntry(extra.getKey()));
                out.write(extra.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static String pkg(Spec spec) {
        return spec.pluginId.replaceAll("[^a-z0-9]", "");
    }

    private Path compile(Spec spec) throws IOException {
        String pkg = pkg(spec);
        Path src = dir.resolve("src-" + pkg + "-" + System.nanoTime());
        Path classes = dir.resolve("classes-" + pkg + "-" + System.nanoTime());
        Files.createDirectories(classes);
        List<String> sources = new ArrayList<>();
        List<String> classNames = new ArrayList<>();
        int n = 0;
        for (String dbId : spec.databaseIds) {
            String cls = "Esempio" + (n++);
            classNames.add("esempio." + pkg + "." + cls);
            Path f = src.resolve("esempio").resolve(pkg).resolve(cls + ".java");
            Files.createDirectories(f.getParent());
            Files.writeString(f, """
                    package esempio.%s;

                    public class %s implements deer.client.db.DatabasePlugin {
                        public String id() { return "%s"; }
                        public String displayName() { return "Esempio %s"; }
                        public int defaultPort() { return 0; }
                        public boolean fileBased() { return true; }
                        public deer.client.sql.SqlFlavor flavor() { return deer.client.sql.SqlFlavor.STANDARD; }
                        public deer.client.db.DriverSource driverSource() {
                            return new deer.client.db.DriverSource.Bundled("esempio.Driver");
                        }
                        public String jdbcUrl(deer.client.core.ConnectionProfile profile) { return "jdbc:esempio:"; }
                    }
                    """.formatted(pkg, cls, dbId, dbId));
            sources.add(f.toString());
        }
        if (!sources.isEmpty()) {
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            List<String> args = new ArrayList<>(List.of("-classpath", System.getProperty("java.class.path"), "-d",
                    classes.toString(), "--release", "25", "-proc:none"));
            args.addAll(sources);
            int rc = javac.run(null, null, null, args.toArray(String[]::new));
            if (rc != 0) {
                throw new IllegalStateException("Compilazione del plugin di prova fallita");
            }
        }
        String list = String.join("\n", classNames) + "\n";
        Path meta = classes.resolve("META-INF");
        if (spec.serviceFile) {
            Files.createDirectories(meta.resolve("services"));
            Files.writeString(meta.resolve("services").resolve("deer.client.db.DatabasePlugin"), list);
        } else {
            Files.createDirectories(meta);
            Files.writeString(meta.resolve("extensions.idx"), list);
        }
        return classes;
    }

    private static Manifest manifest(Spec spec) {
        Manifest m = new Manifest();
        Attributes a = m.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        spec.manifest.forEach((k, v) -> a.put(new Attributes.Name(k), v));
        return m;
    }

    private static void addTree(JarOutputStream out, Path root, String prefix) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile).sorted().toList()) {
                String name = prefix + root.relativize(p).toString().replace('\\', '/');
                out.putNextEntry(new JarEntry(name));
                Files.copy(p, out);
                out.closeEntry();
            }
        }
    }

    private static void addEntry(JarOutputStream out, String name, String content) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static String tool(String name) {
        return Path.of(System.getProperty("java.home"), "bin", name).toString();
    }

    private void run(String... command) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
        pb.environment().put(PASSWORD_ENV, password);
        Process p = pb.start();
        byte[] output;
        p.getOutputStream().close();
        try (InputStream in = p.getInputStream()) {
            output = in.readAllBytes();
        }
        if (!p.waitFor(2, TimeUnit.MINUTES) || p.exitValue() != 0) {
            throw new IllegalStateException(Path.of(command[0]).getFileName() + " fallito: "
                    + new String(output, StandardCharsets.UTF_8));
        }
    }
}
