package deer.client.engine;

import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Esegue i comandi della shell di una connessione ({@link ConnectionCommand}):
 * con la shell del sistema ({@code /bin/sh -c}, su Windows {@code cmd.exe /c}),
 * un tempo massimo e, se chiesto, l'attesa che una porta si apra.
 *
 * <p>Al comando arrivano nell'ambiente nome, server, porta, database e utente
 * della connessione ({@code DEER_CONNECTION}, {@code DEER_HOST},
 * {@code DEER_PORT}, {@code DEER_DATABASE}, {@code DEER_USER}); mai la
 * password. L'output di un comando che fallisce si mostra all'utente; quello
 * del comando della password non si mostra né si scrive mai nei log, e resta
 * in un {@code char[]} che chi lo riceve cancella.
 */
public final class ShellCommands {
    private static final Logger LOG = LoggerFactory.getLogger(ShellCommands.class);
    /** Quanto output si tiene, al massimo, per mostrarlo. */
    static final int MAX_OUTPUT = 64 * 1024;
    /** La password non può essere più lunga di così: un comando sbagliato non riempie la memoria. */
    static final int MAX_SECRET = 64 * 1024;

    private ShellCommands() {}

    /** Esito di un comando riuscito, con il suo output (standard output ed errore). */
    public record Outcome(int exitCode, String output) {}

    /** Gli argomenti con cui la shell del sistema esegue il testo. */
    static List<String> shell(String command) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return List.of(windowsShell(System.getenv()), "/d", "/s", "/c", command);
        }
        return List.of("/bin/sh", "-c", command);
    }

    /**
     * {@code cmd.exe} con il percorso intero, come SystemPrograms fa per gli
     * altri programmi di sistema: per nome Windows lo cercherebbe prima nella
     * cartella dell'applicazione e in quella corrente.
     */
    static String windowsShell(Map<String, String> env) {
        String root = env.get("SystemRoot");
        if (root == null || root.isBlank()) {
            root = "C:\\Windows";
        }
        return root + "\\System32\\cmd.exe";
    }

    /** L'ambiente dato al comando: i dati della connessione, senza segreti. */
    static Map<String, String> environment(ConnectionProfile profile) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("DEER_CONNECTION", profile.name());
        env.put("DEER_HOST", profile.host());
        env.put("DEER_PORT", String.valueOf(profile.port()));
        env.put("DEER_DATABASE", profile.database());
        env.put("DEER_USER", profile.user());
        return env;
    }

    /**
     * Esegue un comando prima o dopo la connessione e, se chiesto, aspetta
     * che la porta si apra, tutto entro il tempo del comando.
     *
     * @throws DatabaseException se il comando non finisce in tempo, esce con un codice diverso da zero o la
     *     porta non si apre; il messaggio contiene l'output del comando
     */
    public static Outcome run(ConnectionCommand command, ConnectionProfile profile, Explanation what)
            throws DatabaseException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(command.effectiveTimeoutSeconds());
        Raw raw = exec(command, profile, what, MAX_OUTPUT, true);
        String output = new String(raw.stdout, StandardCharsets.UTF_8);
        Arrays.fill(raw.stdout, (byte) 0);
        if (raw.exitCode != 0) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_EXIT, what, raw.exitCode,
                    tail(output)));
        }
        if (command.waitPort() > 0) {
            waitForPort(command.effectiveWaitHost(), command.waitPort(),
                    Duration.ofNanos(Math.max(0, deadline - System.nanoTime())), what, output);
        }
        LOG.info("{}: comando eseguito", what.message());
        return new Outcome(raw.exitCode, output);
    }

    /**
     * Esegue il comando della password e restituisce il suo standard output
     * senza l'a capo finale. Lo standard error si mostra se il comando
     * fallisce; lo standard output mai.
     *
     * @return i caratteri della password: chi li riceve li cancella
     * @throws DatabaseException se il comando fallisce, non finisce in tempo o non stampa niente
     */
    public static char[] readSecret(ConnectionCommand command, ConnectionProfile profile) throws DatabaseException {
        Explanation what = Explanation.of(EngineProblem.HOOK_PASSWORD);
        Raw raw = exec(command, profile, what, MAX_SECRET, false);
        try {
            if (raw.exitCode != 0) {
                throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_EXIT, what, raw.exitCode,
                        tail(new String(raw.stderr, StandardCharsets.UTF_8))));
            }
            int end = raw.stdout.length;
            while (end > 0 && (raw.stdout[end - 1] == '\n' || raw.stdout[end - 1] == '\r')) {
                end--;
            }
            CharBuffer chars = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(raw.stdout, 0, end));
            char[] out = new char[chars.remaining()];
            chars.get(out);
            if (chars.hasArray()) {
                Arrays.fill(chars.array(), '\0');
            }
            if (out.length == 0) {
                throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_NO_PASSWORD, what));
            }
            return out;
        } finally {
            Arrays.fill(raw.stdout, (byte) 0);
        }
    }

    private record Raw(int exitCode, byte[] stdout, byte[] stderr) {}

    private static Raw exec(ConnectionCommand command, ConnectionProfile profile, Explanation what, int limit,
            boolean mergeErrors) throws DatabaseException {
        if (!command.present()) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_MISSING, what));
        }
        ProcessBuilder builder = new ProcessBuilder(shell(command.command()));
        builder.environment().putAll(environment(profile));
        builder.redirectErrorStream(mergeErrors);
        builder.redirectInput(ProcessBuilder.Redirect.from(nullDevice()));
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_NOT_STARTED, what,
                    e.getMessage()), e);
        }
        CompletableFuture<byte[]> out = drain(process.getInputStream(), limit);
        CompletableFuture<byte[]> err = mergeErrors ? CompletableFuture.completedFuture(new byte[0])
                : drain(process.getErrorStream(), MAX_OUTPUT);
        int seconds = command.effectiveTimeoutSeconds();
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                byte[] partial = out.getNow(new byte[0]);
                String shown = mergeErrors ? tail(new String(partial, StandardCharsets.UTF_8)) : "";
                Arrays.fill(partial, (byte) 0);
                throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_TIMEOUT, what, seconds,
                        shown));
            }
            return new Raw(process.exitValue(), out.get(5, TimeUnit.SECONDS), err.get(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new ConnectCancelledException(what.message() + ": interrotto");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.COMMAND_OUTPUT, what), e);
        }
    }

    private static java.io.File nullDevice() {
        return new java.io.File(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                ? "NUL" : "/dev/null");
    }

    private static CompletableFuture<byte[]> drain(InputStream stream, int limit) {
        CompletableFuture<byte[]> done = new CompletableFuture<>();
        Thread.ofVirtual().name("comando-output").start(() -> {
            try (stream; ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = stream.read(chunk)) >= 0) {
                    int room = limit - buffer.size();
                    if (room > 0) {
                        buffer.write(chunk, 0, Math.min(room, n));
                    }
                }
                Arrays.fill(chunk, (byte) 0);
                done.complete(buffer.toByteArray());
            } catch (IOException e) {
                done.complete(new byte[0]);
            }
        });
        return done;
    }

    /** Le ultime righe dell'output, per il messaggio d'errore. */
    static String tail(String output) {
        String s = output == null ? "" : output.strip();
        if (s.isEmpty()) {
            return "";
        }
        if (s.length() > 2000) {
            s = "…" + s.substring(s.length() - 2000);
        }
        return ":\n" + s;
    }

    /**
     * Aspetta che una porta TCP accetti connessioni.
     *
     * @throws DatabaseException se non si apre entro {@code timeout}
     */
    static void waitForPort(String host, int port, Duration timeout, Explanation what, String output)
            throws DatabaseException {
        long deadline = System.nanoTime() + timeout.toNanos();
        IOException last = null;
        do {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 500);
                return;
            } catch (IOException e) {
                last = e;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ConnectCancelledException(what.message() + ": interrotto");
            }
        } while (System.nanoTime() < deadline);
        throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.PORT_CLOSED, what, host, port,
                timeout.toSeconds(), last == null ? "" : last.getMessage(), tail(output)));
    }
}
