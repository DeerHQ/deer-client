package deer.client.platform.linux;

import deer.client.core.Explanation;
import deer.client.core.ProcessRunner;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import deer.client.platform.ExplainedCredentialException;
import deer.client.platform.PlatformProblem;
import deer.client.platform.common.Executables;
import deer.client.platform.common.Keys;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Secret Service di freedesktop (GNOME Keyring, KWallet con il ponte
 * Secret Service, KeePassXC) attraverso {@code secret-tool}, del pacchetto
 * libsecret. Il segreto passa sullo standard input, mai negli argomenti.
 *
 * <p>Avere {@code secret-tool} e un bus di sessione non basta: sul bus deve
 * esserci qualcuno che offre {@code org.freedesktop.secrets}. Senza (un
 * window manager minimo, una sessione SSH, WSL) ogni salvataggio fallirebbe
 * con un errore. Per questo alla costruzione parte una ricerca di prova: se
 * {@code secret-tool} risponde con un errore, l'archivio non è disponibile e
 * il client ripiega sulla memoria.
 */
public final class SecretServiceCredentialStore implements CredentialStore {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** Quanto si aspetta la ricerca di prova: gira all'avvio, non deve fermarlo. */
    static final Duration PROBE_TIMEOUT = Duration.ofSeconds(3);
    /** Chiave che nessuno salva: cercarla non apre la richiesta di sblocco di un portachiavi chiuso. */
    static final String PROBE_KEY = "deer-client.probe";

    private final Optional<Path> tool;
    private final CompletableFuture<Boolean> reachable;

    public SecretServiceCredentialStore() {
        this(Executables.find("secret-tool"), System.getenv("DBUS_SESSION_BUS_ADDRESS") != null);
    }

    SecretServiceCredentialStore(Optional<Path> tool, boolean sessionBus) {
        this.tool = tool;
        // Su un thread virtuale, così l'avvio intanto va avanti.
        this.reachable = tool.isPresent() && sessionBus
                ? CompletableFuture.supplyAsync(() -> probe(tool.get()), Thread::startVirtualThread)
                : CompletableFuture.completedFuture(false);
    }

    @Override
    public String displayName() {
        return "Secret Service (libsecret)";
    }

    @Override
    public String id() {
        return "secret-service";
    }

    @Override
    public boolean isAvailable() {
        try {
            return reachable.get(PROBE_TIMEOUT.toMillis() + 500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException e) {
            return false;
        }
    }

    /**
     * Cerca una chiave che non c'è. {@code secret-tool lookup} esce con 1 e
     * non scrive nulla quando il servizio risponde e la chiave manca; scrive
     * l'errore sullo standard error quando il servizio non c'è.
     */
    private static boolean probe(Path tool) {
        try {
            var result = ProcessRunner.run(
                    List.of(tool.toString(), "lookup", "service", Keys.SERVICE, "account", PROBE_KEY),
                    null, null, null, PROBE_TIMEOUT);
            return result.ok() || result.stderr().isBlank();
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void store(String key, Secret secret) throws CredentialException {
        char[] chars = secret.chars();
        String hex = Keys.encode(chars);
        java.util.Arrays.fill(chars, '\0');
        var result = run(command("store", "--label=Deer Client", "service", Keys.SERVICE, "account", Keys.check(key)),
                hex);
        if (!result.ok()) {
            throw new ExplainedCredentialException(
                    Explanation.of(PlatformProblem.SECRET_SERVICE_REFUSED, result.stderr().strip()));
        }
    }

    @Override
    public Optional<Secret> read(String key) throws CredentialException {
        var result = run(command("lookup", "service", Keys.SERVICE, "account", Keys.check(key)), null);
        if (!result.ok() || result.stdout().isBlank()) {
            return Optional.empty();
        }
        char[] chars = Keys.decode(result.stdout());
        Secret s = Secret.of(chars);
        java.util.Arrays.fill(chars, '\0');
        return Optional.of(s);
    }

    @Override
    public void delete(String key) throws CredentialException {
        run(command("clear", "service", Keys.SERVICE, "account", Keys.check(key)), null);
    }

    private List<String> command(String... args) throws CredentialException {
        List<String> command = new ArrayList<>();
        command.add(tool.orElseThrow(
                () -> new ExplainedCredentialException(
                        Explanation.of(PlatformProblem.SECRET_TOOL_MISSING))).toString());
        command.addAll(List.of(args));
        return command;
    }

    private static ProcessRunner.Result run(List<String> command, String stdin) throws CredentialException {
        try {
            return ProcessRunner.run(command, null, null,
                    stdin == null ? null : stdin.getBytes(StandardCharsets.UTF_8), TIMEOUT);
        } catch (IOException e) {
            throw new ExplainedCredentialException(Explanation.of(PlatformProblem.SECRET_SERVICE_UNREACHABLE), e);
        }
    }
}
