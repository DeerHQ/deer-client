package deer.client.connections;

import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.RemotePaths;
import deer.client.core.SshSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Esamina i profili di un file di connessioni prima di importarli. Un file
 * ricevuto da altri può portare con sé, in campi che la lista delle
 * connessioni non mostra, cose che alla prima connessione <em>eseguono</em>
 * qualcosa: i JAR e la classe di un driver personalizzato, un URL JDBC
 * scritto a mano (che per certi driver contiene istruzioni), le query
 * d'avvio, le proprietà passate al driver,
 * i comandi della shell da eseguire prima, dopo o per la password.
 *
 * <p>Per ogni profilo {@link #inspect} dice quali di questi campi ci sono e
 * con che valore, così l'interfaccia li mostra e chiede. Il predefinito è
 * {@link Candidate#stripped()}: il profilo senza quei campi.
 * {@link Candidate#kept()} li tiene, ma solo dopo una conferma esplicita, e
 * mai ciò che non si accetta in nessun caso: un JAR su un percorso di rete,
 * una password in chiaro nell'URL o tra le proprietà.
 *
 * <p>I controlli sono quelli del dialogo della connessione: un profilo che il
 * dialogo non lascerebbe salvare non si importa.
 */
public final class ConnectionImport {

    /** I campi che un'importazione non porta con sé senza conferma. */
    public enum Field {
        /** I file JAR del driver personalizzato. */
        DRIVER_JARS,
        /** La classe del driver personalizzato. */
        DRIVER_CLASS,
        /** L'URL JDBC scritto a mano. */
        CUSTOM_URL,
        /** Le query eseguite a ogni apertura. */
        BOOTSTRAP_QUERIES,
        /** Le proprietà passate al driver. */
        DRIVER_PROPERTIES,
        /**
         * I comandi della shell (prima della connessione, dopo, password).
         * Anche se l'utente li tiene, si eseguono solo dopo che li ha
         * approvati alla prima apertura: l'approvazione non viaggia con il file.
         */
        SHELL_COMMANDS
    }

    /** Perché un profilo non si importa, o perché un valore si toglie comunque. */
    public enum Problem {
        /** Il driver del profilo non è tra quelli installati. */
        UNKNOWN_DRIVER,
        /** Il tunnel SSH è acceso senza server o senza utente. */
        SSH_INCOMPLETE,
        /** Il tunnel SSH usa una chiave privata senza dire quale. */
        SSH_KEY_MISSING,
        /** Il proxy è acceso senza server. */
        PROXY_INCOMPLETE,
        /** Un JAR del driver sta su un percorso di rete: tolto in ogni caso. */
        REMOTE_DRIVER_JAR,
        /** L'URL contiene una password: tolto in ogni caso. */
        URL_WITH_PASSWORD,
        /** Una proprietà contiene una password: tolta in ogni caso. */
        SECRET_PROPERTY
    }

    /**
     * Un campo trovato in un profilo.
     *
     * @param field il campo
     * @param values i valori, uno per riga da mostrare: i percorsi dei JAR, le query, {@code nome=valore}
     */
    public record Finding(Field field, List<String> values) {
        public Finding {
            values = List.copyOf(values);
        }
    }

    /**
     * Un valore che non si importa nemmeno con la conferma.
     *
     * @param problem il motivo
     * @param value il valore tolto: il percorso del JAR o il nome della proprietà; vuoto per l'URL,
     *     che non si ripete perché contiene la password
     */
    public record Removed(Problem problem, String value) {}

    /**
     * Un profilo del file, esaminato.
     *
     * @param profile il profilo com'è nel file
     * @param findings i campi che non si importano senza conferma; vuoto se il profilo non ne ha
     * @param removed ciò che si toglie in ogni caso
     * @param rejected il motivo per cui il profilo non si importa affatto, o {@code null}
     */
    public record Candidate(ConnectionProfile profile, List<Finding> findings, List<Removed> removed,
            Problem rejected) {
        public Candidate {
            findings = List.copyOf(findings);
            removed = List.copyOf(removed);
        }

        /** Vero se il profilo ha campi da confermare. */
        public boolean risky() {
            return !findings.isEmpty();
        }

        /** Vero se il profilo si può importare. */
        public boolean importable() {
            return rejected == null;
        }

        /**
         * Il profilo senza i campi di {@link Field}: quello che si importa se
         * l'utente non conferma.
         */
        public ConnectionProfile stripped() {
            ConnectionOptions o = profile.options();
            ConnectionOptions safe = o.withDriver(List.of(), "")
                    .withStartup(List.of(), o.defaultCatalog(), o.defaultSchema())
                    .withHooks(ConnectionHooks.NONE).withNetworkProfile("");
            return new ConnectionProfile(profile.id(), profile.name(), profile.driverId(), profile.host(),
                    profile.port(), profile.database(), profile.user(), "", Map.of(), profile.environment(),
                    profile.folder(), profile.readOnly(), profile.autoCommit(), profile.savePassword(), safe);
        }

        /**
         * Il profilo con i campi confermati dall'utente, senza ciò che non si
         * accetta mai: i JAR su percorsi di rete, l'URL con una password, le
         * proprietà con una password.
         */
        public ConnectionProfile kept() {
            ConnectionOptions o = profile.options();
            List<String> jars = o.driverJars().stream().filter(j -> !RemotePaths.isRemote(j)).toList();
            // Il profilo di rete è di questo computer: un id che arriva da un altro non vale.
            ConnectionOptions options = o.withDriver(jars, o.driverClass()).withNetworkProfile("");
            return new ConnectionProfile(profile.id(), profile.name(), profile.driverId(), profile.host(),
                    profile.port(), profile.database(), profile.user(),
                    ClearSecrets.inUrl(profile.customUrl()) ? "" : profile.customUrl(),
                    ClearSecrets.withoutSecretProperties(profile.properties()), profile.environment(),
                    profile.folder(), profile.readOnly(), profile.autoCommit(), profile.savePassword(),
                    options);
        }
    }

    private ConnectionImport() {}

    /**
     * Esamina i profili.
     *
     * @param profiles i profili letti dal file
     * @param knownDriver dice se un driver (per esempio {@code postgresql}) è installato
     */
    public static List<Candidate> inspect(List<ConnectionProfile> profiles, Predicate<String> knownDriver) {
        List<Candidate> out = new ArrayList<>();
        for (ConnectionProfile p : profiles == null ? List.<ConnectionProfile>of() : profiles) {
            if (p != null) {
                out.add(inspect(p, knownDriver));
            }
        }
        return out;
    }

    private static Candidate inspect(ConnectionProfile p, Predicate<String> knownDriver) {
        ConnectionOptions o = p.options();
        List<Finding> findings = new ArrayList<>();
        List<Removed> removed = new ArrayList<>();
        if (!o.driverJars().isEmpty()) {
            findings.add(new Finding(Field.DRIVER_JARS, o.driverJars()));
            for (String jar : o.driverJars()) {
                if (RemotePaths.isRemote(jar)) {
                    removed.add(new Removed(Problem.REMOTE_DRIVER_JAR, jar));
                }
            }
        }
        if (!o.driverClass().isEmpty()) {
            findings.add(new Finding(Field.DRIVER_CLASS, List.of(o.driverClass())));
        }
        if (!p.customUrl().isEmpty()) {
            if (ClearSecrets.inUrl(p.customUrl())) {
                // L'URL non si mostra né si tiene: contiene una password.
                removed.add(new Removed(Problem.URL_WITH_PASSWORD, ""));
            } else {
                findings.add(new Finding(Field.CUSTOM_URL, List.of(p.customUrl())));
            }
        }
        if (!o.bootstrapQueries().isEmpty()) {
            findings.add(new Finding(Field.BOOTSTRAP_QUERIES, o.bootstrapQueries()));
        }
        List<String> shown = new ArrayList<>();
        p.properties().forEach((k, v) -> {
            if (ClearSecrets.isSecretProperty(k)) {
                removed.add(new Removed(Problem.SECRET_PROPERTY, k));
            } else {
                shown.add(k + "=" + v);
            }
        });
        if (!shown.isEmpty()) {
            findings.add(new Finding(Field.DRIVER_PROPERTIES, shown));
        }
        ConnectionHooks hooks = o.hooks();
        if (hooks.any()) {
            List<String> commands = new ArrayList<>();
            for (ConnectionCommand.Kind kind : ConnectionCommand.Kind.values()) {
                ConnectionCommand c = hooks.get(kind);
                if (c.present()) {
                    commands.add(kind.name() + ": " + c.command());
                }
            }
            findings.add(new Finding(Field.SHELL_COMMANDS, commands));
        }
        return new Candidate(p, findings, removed, rejection(p, knownDriver));
    }

    /** I controlli del dialogo della connessione che valgono per un profilo già scritto. */
    private static Problem rejection(ConnectionProfile p, Predicate<String> knownDriver) {
        if (!knownDriver.test(p.driverId())) {
            return Problem.UNKNOWN_DRIVER;
        }
        SshSettings ssh = p.options().ssh();
        if (ssh.enabled() && (ssh.host().isBlank() || ssh.user().isBlank())) {
            return Problem.SSH_INCOMPLETE;
        }
        if (ssh.enabled() && ssh.auth() == SshSettings.SshAuth.KEY && ssh.privateKey().isBlank()) {
            return Problem.SSH_KEY_MISSING;
        }
        if (p.options().proxy().enabled() && p.options().proxy().host().isBlank()) {
            return Problem.PROXY_INCOMPLETE;
        }
        return null;
    }
}
