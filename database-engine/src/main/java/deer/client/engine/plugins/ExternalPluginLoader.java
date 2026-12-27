package deer.client.engine.plugins;

import deer.client.core.ExplainedIOException;
import deer.client.core.ExplainedStateException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.engine.plugins.ExternalPlugin.Reason;
import deer.client.engine.plugins.ExternalPlugin.Status;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.pf4j.BasePluginLoader;
import org.pf4j.CompoundPluginLoader;
import org.pf4j.DefaultExtensionFinder;
import org.pf4j.DefaultPluginClasspath;
import org.pf4j.DefaultPluginDescriptor;
import org.pf4j.DefaultPluginFactory;
import org.pf4j.DefaultPluginManager;
import org.pf4j.DefaultVersionManager;
import org.pf4j.ExtensionFinder;
import org.pf4j.JarPluginLoader;
import org.pf4j.Plugin;
import org.pf4j.PluginClassLoader;
import org.pf4j.PluginDescriptor;
import org.pf4j.PluginDescriptorFinder;
import org.pf4j.PluginFactory;
import org.pf4j.PluginLoader;
import org.pf4j.PluginManager;
import org.pf4j.PluginRepository;
import org.pf4j.PluginRuntimeException;
import org.pf4j.PluginState;
import org.pf4j.PluginStatusProvider;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Carica i plugin esterni dalla cartella dei plugin con PF4J, dietro l'SPI
 * {@link DatabasePlugin} (ADR 0008).
 *
 * <p>Ogni file {@code .jar} o {@code .zip} della cartella passa da questi
 * controlli, in ordine, e il primo che fallisce lo blocca senza eseguirne il
 * codice:
 * <ol>
 *   <li>si copia in una cartella di lavoro privata, così ciò che si verifica è
 *       esattamente ciò che si carica;
 *   <li>la firma è valida e unica ({@link SignedJarVerifier});
 *   <li>il manifest ha {@code Plugin-Id}, {@code Plugin-Version} e
 *       {@code Plugin-Requires};
 *   <li>l'impronta del firmatario è tra quelle fidate dall'utente;
 *   <li>l'utente non lo ha disattivato;
 *   <li>{@code Plugin-Requires} accetta questa versione di Deer Client;
 *   <li>nessun altro file ha lo stesso {@code Plugin-Id}.
 * </ol>
 * Poi PF4J lo carica nel suo class loader e lo avvia; i {@code DatabasePlugin}
 * che offre entrano nel registro, tranne quelli con l'id di un plugin incluso.
 * Un plugin che fallisce non ferma gli altri né l'applicazione.
 */
public final class ExternalPluginLoader {
    private static final Logger LOG = LoggerFactory.getLogger(ExternalPluginLoader.class);
    private static final String RUN_PREFIX = "run-";

    /**
     * Che cosa caricare e con quali regole.
     *
     * @param folder la cartella dei plugin dell'utente; può non esistere
     * @param workDir la cartella di lavoro privata, nella cache: ogni avvio ci copia i plugin
     * @param systemVersion la versione di Deer Client; {@code 0.0.0} se ignota (sviluppo), e
     *     allora {@code Plugin-Requires} non si controlla
     * @param trustedFingerprints le impronte SHA-256 dei firmatari fidati
     * @param disabledPlugins i {@code Plugin-Id} disattivati dall'utente
     */
    public record Config(Path folder, Path workDir, String systemVersion, Set<String> trustedFingerprints,
            Set<String> disabledPlugins) {

        public Config {
            Set<String> trusted = new HashSet<>();
            trustedFingerprints.forEach(f -> trusted.add(SignedJarVerifier.normalizeFingerprint(f)));
            trustedFingerprints = Set.copyOf(trusted);
            disabledPlugins = Set.copyOf(disabledPlugins);
        }
    }

    /**
     * L'esito del caricamento.
     *
     * @param plugins i database offerti dai plugin caricati
     * @param report un elemento per ogni file della cartella, nell'ordine dei nomi
     * @param release ferma i plugin caricati e chiude i loro class loader, che tengono aperte le
     *     copie dei file: su Windows un file aperto non si cancella. Dopo, i {@code plugins} non
     *     si usano più
     */
    public record Result(List<DatabasePlugin> plugins, List<ExternalPlugin> report, Runnable release) {

        public Result {
            plugins = List.copyOf(plugins);
            report = List.copyOf(report);
            java.util.Objects.requireNonNull(release, "release");
        }

        /** Un esito senza plugin caricati: non c'è nulla da chiudere. */
        public Result(List<DatabasePlugin> plugins, List<ExternalPlugin> report) {
            this(plugins, report, () -> { });
        }

        /** Nessun plugin esterno. */
        public static Result empty() {
            return new Result(List.of(), List.of());
        }
    }

    private ExternalPluginLoader() {}

    /**
     * Carica i plugin della cartella.
     *
     * @param config cartella, versione e fiducia
     * @param reservedIds gli id dei database inclusi: vincono su quelli esterni
     */
    public static Result load(Config config, Set<String> reservedIds) {
        List<Path> files = candidates(config.folder());
        if (files.isEmpty()) {
            return Result.empty();
        }
        Path run;
        try {
            run = prepareRunDirectory(config.workDir());
        } catch (IOException e) {
            LOG.warn("Cartella di lavoro dei plugin non disponibile, nessun plugin esterno caricato: {}",
                    e.getMessage());
            return new Result(List.of(), files.stream().map(f -> blocked(f.getFileName().toString(),
                    Descriptor.NONE, Reason.UNREADABLE, String.valueOf(e.getMessage()), null)).toList());
        }
        Manager manager = new Manager(run);
        manager.setSystemVersion(versionCheck(config.systemVersion()) ? normalizeVersion(config.systemVersion())
                : "0.0.0");
        List<DatabasePlugin> accepted = new ArrayList<>();
        List<ExternalPlugin> report = new ArrayList<>();
        Set<String> pluginIds = new HashSet<>();
        Set<String> databaseIds = new HashSet<>(reservedIds);
        int index = 0;
        for (Path file : files) {
            String name = file.getFileName().toString();
            ExternalPlugin outcome;
            try {
                outcome = loadOne(manager, config, file, run.resolve(String.format(Locale.ROOT, "%03d", index++)),
                        pluginIds, reservedIds, databaseIds, accepted);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Plugin {} non caricato: {}", name, e.toString());
                outcome = blocked(name, Descriptor.NONE, Reason.LOAD_FAILED, e.toString(), null);
            }
            report.add(outcome);
            if (outcome.status() == Status.LOADED) {
                LOG.info("Plugin esterno {} {} caricato da {}: {}", outcome.id(), outcome.version(), name,
                        outcome.databaseIds());
            } else {
                LOG.warn("Plugin esterno {} {}: {} {}", name, outcome.status(), outcome.reason(), outcome.detail());
            }
        }
        return new Result(accepted, report, manager::release);
    }

    private static ExternalPlugin loadOne(Manager manager, Config config, Path file, Path slot, Set<String> pluginIds,
            Set<String> reservedIds, Set<String> databaseIds, List<DatabasePlugin> accepted) {
        String name = file.getFileName().toString();
        Path copy;
        try {
            Files.createDirectories(slot);
            copy = slot.resolve(name);
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            return blocked(name, Descriptor.NONE, Reason.UNREADABLE, String.valueOf(e.getMessage()), null);
        }
        Descriptor d = Descriptor.read(copy);
        SignedJarVerifier.Signer signer;
        try {
            signer = SignedJarVerifier.verify(copy);
        } catch (SignedJarVerifier.RefusedException e) {
            return e.why() == null ? blocked(name, d, e.reason(), e.getMessage(), null)
                    : blocked(name, d, e.reason(), e.why(), null);
        }
        Explanation invalid = d.problem();
        if (invalid != null) {
            return blocked(name, d, Reason.INVALID_MANIFEST, invalid, signer);
        }
        if (!config.trustedFingerprints().contains(signer.fingerprint())) {
            return blocked(name, d, Reason.UNTRUSTED, "", signer);
        }
        if (config.disabledPlugins().contains(d.id())) {
            return new ExternalPlugin(name, d.id(), d.version(), d.requires(), d.provider(), Status.DISABLED, null,
                    "", signer.fingerprint(), signer.subject(), List.of());
        }
        Explanation version = compatibility(config.systemVersion(), d.requires());
        if (version != null) {
            return blocked(name, d, Reason.INCOMPATIBLE_VERSION, version, signer);
        }
        if (!pluginIds.add(d.id())) {
            return blocked(name, d, Reason.DUPLICATE, d.id(), signer);
        }
        Path loadPath = copy;
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            try {
                loadPath = extract(copy, slot.resolve("plugin"));
            } catch (IOException e) {
                var why = Explanation.find(e);
                return why.isPresent() ? blocked(name, d, Reason.UNREADABLE, why.get(), signer)
                        : blocked(name, d, Reason.UNREADABLE, String.valueOf(e.getMessage()), signer);
            }
        }
        manager.descriptors.put(loadPath, d.toPf4j());
        String pluginId = null;
        try {
            pluginId = manager.loadPlugin(loadPath);
            PluginState state = manager.startPlugin(pluginId);
            if (state != PluginState.STARTED) {
                PluginWrapper w = manager.getPlugin(pluginId);
                Throwable why = w == null ? null : w.getFailedException();
                throw new ExplainedStateException(why == null ? Explanation.of(PluginProblem.STATE, state)
                        : Explanation.of(PluginProblem.STATE_BECAUSE, state, why));
            }
            ClassLoader own = manager.getPluginClassLoader(pluginId);
            List<DatabasePlugin> offered = new ArrayList<>();
            // Le estensioni PF4J (META-INF/extensions.idx) e, in più, quelle del file
            // dei servizi Java (META-INF/services), cercato solo nel class loader del
            // plugin. Si tengono solo le classi del plugin, mai quelle dell'applicazione.
            Set<Class<?>> seen = new HashSet<>();
            for (DatabasePlugin p : manager.getExtensions(DatabasePlugin.class, pluginId)) {
                if (p.getClass().getClassLoader() == own && seen.add(p.getClass())) {
                    offered.add(p);
                }
            }
            for (ServiceLoader.Provider<DatabasePlugin> provider : ServiceLoader.load(DatabasePlugin.class, own)
                    .stream().toList()) {
                if (provider.type().getClassLoader() == own && seen.add(provider.type())) {
                    offered.add(provider.get());
                }
            }
            if (offered.isEmpty()) {
                manager.unloadPlugin(pluginId);
                return blocked(name, d, Reason.NO_EXTENSIONS, "", signer);
            }
            List<String> added = new ArrayList<>();
            Set<String> ignored = new LinkedHashSet<>();
            for (DatabasePlugin p : offered) {
                String id = p.id();
                if (databaseIds.add(id)) {
                    added.add(id);
                    accepted.add(p);
                } else {
                    ignored.add(id);
                    LOG.warn("Il plugin esterno {} offre il database «{}», che esiste già: vince {}", d.id(), id,
                            reservedIds.contains(id) ? "quello incluso" : "il primo caricato");
                }
            }
            if (added.isEmpty()) {
                manager.unloadPlugin(pluginId);
                return blocked(name, d, Reason.ID_CONFLICT, String.join(", ", ignored), signer);
            }
            return new ExternalPlugin(name, d.id(), d.version(), d.requires(), d.provider(), Status.LOADED,
                    ignored.isEmpty() ? null : Reason.ID_CONFLICT, String.join(", ", ignored), signer.fingerprint(),
                    signer.subject(), added);
        } catch (RuntimeException | LinkageError e) {
            if (pluginId != null) {
                try {
                    manager.unloadPlugin(pluginId);
                } catch (RuntimeException | LinkageError ignored) {
                    LOG.debug("Scaricamento del plugin {} fallito: {}", pluginId, ignored.toString());
                }
            }
            var why = Explanation.find(e);
            return why.isPresent() ? blocked(name, d, Reason.LOAD_FAILED, why.get(), signer)
                    : blocked(name, d, Reason.LOAD_FAILED, e.toString(), signer);
        }
    }

    private static ExternalPlugin blocked(String file, Descriptor d, Reason reason, Explanation why,
            SignedJarVerifier.Signer signer) {
        ExternalPlugin p = blocked(file, d, reason, why.message(), signer);
        return new ExternalPlugin(p.file(), p.id(), p.version(), p.requires(), p.provider(), p.status(), p.reason(),
                p.detail(), p.fingerprint(), p.subject(), p.databaseIds(), why);
    }

    private static ExternalPlugin blocked(String file, Descriptor d, Reason reason, String detail,
            SignedJarVerifier.Signer signer) {
        return new ExternalPlugin(file, d.id(), d.version(), d.requires(), d.provider(), Status.BLOCKED, reason,
                detail == null ? "" : detail, signer == null ? "" : signer.fingerprint(),
                signer == null ? "" : signer.subject(), List.of());
    }

    /** I file {@code .jar} e {@code .zip} della cartella, per nome; le cartelle e i file nascosti no. */
    static List<Path> candidates(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> dir = Files.newDirectoryStream(folder)) {
            for (Path p : dir) {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!n.startsWith(".") && (n.endsWith(".jar") || n.endsWith(".zip")) && Files.isRegularFile(p)) {
                    out.add(p);
                }
            }
        } catch (IOException e) {
            LOG.warn("Cartella dei plugin illeggibile: {}", e.getMessage());
            return List.of();
        }
        out.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return out;
    }

    /**
     * Una cartella nuova per questo avvio. Le copie degli avvii precedenti si
     * cancellano quando si può (su Windows un file ancora aperto resta lì).
     */
    private static Path prepareRunDirectory(Path workDir) throws IOException {
        Files.createDirectories(workDir);
        try (DirectoryStream<Path> old = Files.newDirectoryStream(workDir, RUN_PREFIX + "*")) {
            for (Path p : old) {
                deleteQuietly(p);
            }
        }
        return Files.createTempDirectory(workDir, RUN_PREFIX);
    }

    private static void deleteQuietly(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    LOG.debug("Copia di un plugin non cancellata: {}", e.getMessage());
                }
            }
        } catch (IOException e) {
            LOG.debug("Copie dei plugin non cancellate: {}", e.getMessage());
        }
    }

    /**
     * Estrae lo zip già verificato; una voce con un nome non ammesso, o che
     * uscirebbe dalla cartella, blocca tutto.
     */
    static Path extract(Path zip, Path target) throws IOException {
        Files.createDirectories(target);
        Path root = target.toAbsolutePath().normalize();
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) {
                // Il nome si controlla prima di farne un percorso: su Windows la barra
                // rovesciata è un separatore, e «a\..\b» resterebbe dentro la cartella.
                if (!SignedJarVerifier.isSafeEntryName(e.getName())) {
                    throw new ExplainedIOException(
                            Explanation.of(PluginProblem.ZIP_ENTRY_NAME, e.getName().replaceAll("\\p{Cntrl}", "?")));
                }
                Path out = root.resolve(e.getName()).normalize();
                if (!out.startsWith(root) || out.equals(root)) {
                    throw new ExplainedIOException(Explanation.of(PluginProblem.ENTRY_OUTSIDE, e.getName()));
                }
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = z.getInputStream(e)) {
                        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
        return root;
    }

    /** Vero se la versione è nota: {@code 0.0.0} vuol dire sviluppo, e il controllo si salta. */
    private static boolean versionCheck(String systemVersion) {
        String v = normalizeVersion(systemVersion);
        return !v.isEmpty() && !v.equals("0.0.0");
    }

    /**
     * La versione senza suffissi: {@code 0.1.0-SNAPSHOT} vale {@code 0.1.0},
     * altrimenti per SemVer sarebbe più vecchia di {@code 0.1.0}.
     */
    static String normalizeVersion(String version) {
        if (version == null) {
            return "";
        }
        String v = version.strip();
        int cut = v.indexOf('-');
        int plus = v.indexOf('+');
        if (plus >= 0 && (cut < 0 || plus < cut)) {
            cut = plus;
        }
        return cut >= 0 ? v.substring(0, cut) : v;
    }

    /** {@code null} se il requisito accetta la versione; altrimenti il perché. */
    static Explanation compatibility(String systemVersion, String requires) {
        if (!versionCheck(systemVersion)) {
            return null;
        }
        String system = normalizeVersion(systemVersion);
        try {
            if (new DefaultVersionManager().checkVersionConstraint(system, requires.strip())) {
                return null;
            }
            return Explanation.of(PluginProblem.INCOMPATIBLE, requires.strip(), system);
        } catch (RuntimeException e) {
            return Explanation.of(PluginProblem.BAD_REQUIREMENT, requires.strip());
        }
    }

    /** Gli attributi PF4J del manifest, letti senza eseguire nulla. */
    record Descriptor(String id, String version, String requires, String provider, String description,
            String pluginClass, String license, String dependencies) {
        static final Descriptor NONE = new Descriptor("", "", "", "", "", "", "", "");

        static Descriptor read(Path file) {
            try (JarFile jar = new JarFile(file.toFile(), false)) {
                Manifest m = jar.getManifest();
                if (m == null) {
                    return NONE;
                }
                Attributes a = m.getMainAttributes();
                return new Descriptor(attr(a, "Plugin-Id"), attr(a, "Plugin-Version"), attr(a, "Plugin-Requires"),
                        attr(a, "Plugin-Provider"), attr(a, "Plugin-Description"), attr(a, "Plugin-Class"),
                        attr(a, "Plugin-License"), attr(a, "Plugin-Dependencies"));
            } catch (IOException | SecurityException e) {
                return NONE;
            }
        }

        private static String attr(Attributes a, String name) {
            String v = a.getValue(name);
            return v == null ? "" : v.strip();
        }

        /** {@code null} se il manifest va bene; altrimenti che cosa manca. */
        Explanation problem() {
            if (id.isEmpty()) {
                return Explanation.of(PluginProblem.MISSING_ID);
            }
            if (version.isEmpty()) {
                return Explanation.of(PluginProblem.MISSING_VERSION);
            }
            if (requires.isEmpty()) {
                return Explanation.of(PluginProblem.MISSING_REQUIRES);
            }
            if (!dependencies.isEmpty()) {
                return Explanation.of(PluginProblem.DEPENDENCIES);
            }
            return null;
        }

        PluginDescriptor toPf4j() {
            DefaultPluginDescriptor d = new DefaultPluginDescriptor(id, description, pluginClass.isEmpty() ? null
                    : pluginClass, version, requires, provider, license);
            return d;
        }
    }

    /**
     * PF4J senza repository né stato su disco: carica solo i percorsi che gli
     * passa il loader, con i descrittori già letti dal manifest firmato.
     */
    private static final class Manager extends DefaultPluginManager {
        final Map<Path, PluginDescriptor> descriptors = new ConcurrentHashMap<>();

        Manager(Path root) {
            super(root);
        }

        /**
         * Ferma e scarica tutti i plugin: PF4J chiude il class loader di ciascuno e con lui il
         * jar che teneva aperto. Un plugin che fallisce mentre si ferma non trattiene gli altri.
         */
        void release() {
            try {
                stopPlugins();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Arresto dei plugin esterni: {}", e.toString());
            }
            try {
                unloadPlugins();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Chiusura dei plugin esterni: {}", e.toString());
            }
        }

        @Override
        protected PluginDescriptorFinder createPluginDescriptorFinder() {
            return new PluginDescriptorFinder() {
                @Override
                public boolean isApplicable(Path path) {
                    return descriptors.containsKey(path);
                }

                @Override
                public PluginDescriptor find(Path path) {
                    PluginDescriptor d = descriptors.get(path);
                    if (d == null) {
                        throw new PluginRuntimeException("Plugin non verificato: " + path);
                    }
                    return d;
                }
            };
        }

        /** {@code Plugin-Class} è facoltativo: senza, il plugin è solo un contenitore di estensioni. */
        @Override
        protected PluginFactory createPluginFactory() {
            PluginFactory standard = new DefaultPluginFactory();
            return wrapper -> wrapper.getDescriptor().getPluginClass() == null ? new Plugin()
                    : standard.create(wrapper);
        }

        @Override
        protected PluginLoader createPluginLoader() {
            return new CompoundPluginLoader().add(new IsolatedJarLoader(this)).add(new IsolatedDirectoryLoader(this));
        }

        @Override
        protected PluginRepository createPluginRepository() {
            return new PluginRepository() {
                @Override
                public List<Path> getPluginPaths() {
                    return List.of();
                }

                @Override
                public boolean deletePluginPath(Path path) {
                    return false;
                }
            };
        }

        @Override
        protected PluginStatusProvider createPluginStatusProvider() {
            return new PluginStatusProvider() {
                @Override
                public boolean isPluginDisabled(String pluginId) {
                    return false;
                }

                @Override
                public void disablePlugin(String pluginId) {
                    throw new UnsupportedOperationException("Si disattiva dalle impostazioni di Deer Client");
                }

                @Override
                public void enablePlugin(String pluginId) {
                    throw new UnsupportedOperationException("Si attiva dalle impostazioni di Deer Client");
                }
            };
        }

        @Override
        protected ExtensionFinder createExtensionFinder() {
            DefaultExtensionFinder finder = new DefaultExtensionFinder(this);
            addPluginStateListener(finder);
            return finder;
        }
    }

    /** Un jar nel suo class loader. */
    private static final class IsolatedJarLoader extends JarPluginLoader {
        IsolatedJarLoader(PluginManager manager) {
            super(manager);
        }

        @Override
        protected PluginClassLoader createPluginClassLoader(Path path, PluginDescriptor descriptor) {
            return new IsolatedClassLoader(pluginManager, descriptor);
        }
    }

    /** Uno zip estratto ({@code classes/} e {@code lib/}) nel suo class loader. */
    private static final class IsolatedDirectoryLoader extends BasePluginLoader {
        IsolatedDirectoryLoader(PluginManager manager) {
            super(manager, new DefaultPluginClasspath());
        }

        @Override
        public boolean isApplicable(Path path) {
            return Files.isDirectory(path);
        }

        @Override
        protected PluginClassLoader createPluginClassLoader(Path path, PluginDescriptor descriptor) {
            return new IsolatedClassLoader(pluginManager, descriptor);
        }
    }

    /**
     * Il class loader di un plugin: le sue librerie vengono prima di quelle
     * dell'applicazione (strategia PF4J predefinita), ma l'SPI di Deer Client
     * e il logging arrivano sempre dall'applicazione, così un plugin che li
     * include per errore non rompe il cast a {@link DatabasePlugin}.
     */
    private static final class IsolatedClassLoader extends PluginClassLoader {
        IsolatedClassLoader(PluginManager manager, PluginDescriptor descriptor) {
            super(manager, descriptor, ExternalPluginLoader.class.getClassLoader());
        }

        @Override
        protected boolean shouldDelegateToParent(String className) {
            return super.shouldDelegateToParent(className) || className.startsWith("deer.client.")
                    || className.startsWith("org.slf4j.");
        }
    }
}
