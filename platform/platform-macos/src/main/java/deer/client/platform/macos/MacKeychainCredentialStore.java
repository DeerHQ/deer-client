package deer.client.platform.macos;

import deer.client.core.Explanation;
import deer.client.core.ProcessRunner;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import deer.client.platform.ExplainedCredentialException;
import deer.client.platform.PlatformProblem;
import deer.client.platform.common.Keys;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Portachiavi di macOS attraverso {@code /usr/bin/security}. La scrittura usa
 * la modalità interattiva ({@code security -i}) e passa il comando sullo
 * standard input: il segreto non compare mai tra gli argomenti di un processo.
 * Il segreto è salvato in esadecimale, così si rilegge identico qualunque
 * carattere contenga.
 */
public final class MacKeychainCredentialStore implements CredentialStore {
    static final Path SECURITY = Path.of("/usr/bin/security");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** Codice di uscita di {@code security} quando l'elemento non c'è. */
    private static final int NOT_FOUND = 44;

    @Override
    public String displayName() {
        return "Portachiavi di macOS";
    }

    @Override
    public String id() {
        return "macos-keychain";
    }

    @Override
    public boolean isAvailable() {
        return Files.isExecutable(SECURITY);
    }

    @Override
    public void store(String key, Secret secret) throws CredentialException {
        Keys.check(key);
        char[] chars = secret.chars();
        String hex = Keys.encode(chars);
        java.util.Arrays.fill(chars, '\0');
        String command = "add-generic-password -U -a " + key + " -s " + Keys.SERVICE + " -l deer-client -w " + hex
                + "\n";
        ProcessRunner.Result result = run(List.of(SECURITY.toString(), "-i"), command);
        if (!result.ok() || !result.stderr().isBlank()) {
            throw new ExplainedCredentialException(
                    Explanation.of(PlatformProblem.KEYCHAIN_REFUSED, clean(result.stderr())));
        }
    }

    @Override
    public Optional<Secret> read(String key) throws CredentialException {
        Keys.check(key);
        ProcessRunner.Result result = run(List.of(SECURITY.toString(), "find-generic-password", "-a", key, "-s",
                Keys.SERVICE, "-w"), null);
        if (result.exitCode() == NOT_FOUND) {
            return Optional.empty();
        }
        if (!result.ok()) {
            throw new ExplainedCredentialException(
                    Explanation.of(PlatformProblem.KEYCHAIN_NOT_READ, clean(result.stderr())));
        }
        char[] chars = Keys.decode(result.stdout());
        Secret secret = Secret.of(chars);
        java.util.Arrays.fill(chars, '\0');
        return Optional.of(secret);
    }

    @Override
    public void delete(String key) throws CredentialException {
        Keys.check(key);
        ProcessRunner.Result result = run(List.of(SECURITY.toString(), "delete-generic-password", "-a", key, "-s",
                Keys.SERVICE), null);
        if (!result.ok() && result.exitCode() != NOT_FOUND) {
            throw new ExplainedCredentialException(
                    Explanation.of(PlatformProblem.KEYCHAIN_NOT_DELETED, clean(result.stderr())));
        }
    }

    private static ProcessRunner.Result run(List<String> command, String stdin) throws CredentialException {
        try {
            return ProcessRunner.run(command, null, null,
                    stdin == null ? null : stdin.getBytes(StandardCharsets.UTF_8), TIMEOUT);
        } catch (IOException e) {
            throw new ExplainedCredentialException(Explanation.of(PlatformProblem.KEYCHAIN_UNREACHABLE), e);
        }
    }

    /** I messaggi di security non contengono la password, ma si accorciano comunque. */
    private static String clean(String stderr) {
        String s = stderr.strip();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
