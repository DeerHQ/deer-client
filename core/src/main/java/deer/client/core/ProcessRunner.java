package deer.client.core;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Esegue un programma esterno con argomenti separati (mai attraverso una
 * shell), un tempo massimo e un input facoltativo sullo standard input. I
 * segreti si passano sullo standard input o nell'ambiente, mai negli argomenti,
 * che sono visibili agli altri processi.
 */
public final class ProcessRunner {

    /** Esito di un programma. */
    public record Result(int exitCode, String stdout, String stderr) {
        public boolean ok() {
            return exitCode == 0;
        }
    }

    /**
     * Un thread per ogni uscita da leggere, che finisce con il programma. I thread condivisi di
     * {@link CompletableFuture} sono uno meno dei processori: due programmi lenti li occupavano tutti, e
     * fermavano ogni altro programma, anche quello che legge una password dall'archivio.
     */
    private static final Executor READERS =
            work -> Thread.ofPlatform().daemon().name("process-output").start(work);

    private ProcessRunner() {}

    public static Result run(List<String> command, Path workdir, Map<String, String> environment, byte[] stdin,
            Duration timeout) throws IOException {
        return run(command, workdir, environment, stdin, timeout, ProcessRunner::drain);
    }

    /**
     * Come {@link #run(List, Path, Map, byte[], Duration)}, ma lo standard output passa a {@code lines} una
     * riga alla volta, mentre arriva, e non resta in memoria: {@link Result#stdout} è vuoto. Serve a contare
     * in un'uscita che può avere milioni di righe. {@code lines} lavora su un altro thread, e quando questo
     * metodo ritorna ha finito.
     */
    public static Result run(List<String> command, Path workdir, Map<String, String> environment,
            Duration timeout, Consumer<String> lines) throws IOException {
        return run(command, workdir, environment, null, timeout, stream -> CompletableFuture.supplyAsync(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    lines.accept(line);
                }
            } catch (IOException e) {
                // Il programma è finito o è stato fermato: chi conta riconosce un'uscita interrotta.
            }
            return new byte[0];
        }, READERS));
    }

    private static Result run(List<String> command, Path workdir, Map<String, String> environment, byte[] stdin,
            Duration timeout, Function<InputStream, CompletableFuture<byte[]>> stdout) throws IOException {
        Objects.requireNonNull(command, "command");
        ProcessBuilder builder = new ProcessBuilder(command);
        if (workdir != null) {
            builder.directory(workdir.toFile());
        }
        if (environment != null) {
            builder.environment().putAll(environment);
        }
        Process process = builder.start();
        CompletableFuture<byte[]> out = stdout.apply(process.getInputStream());
        CompletableFuture<byte[]> err = drain(process.getErrorStream());
        try (OutputStream in = process.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin);
            }
        } catch (IOException ignored) {
            // Il programma può chiudere lo standard input prima di leggerlo.
        }
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new ExplainedIOException(Explanation.of(ProcessProblem.NO_ANSWER, timeout.toSeconds(),
                        command.getFirst()));
            }
            return new Result(process.exitValue(), new String(out.join(), StandardCharsets.UTF_8),
                    new String(err.join(), StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new ExplainedIOException(Explanation.of(ProcessProblem.INTERRUPTED), e);
        }
    }

    public static Result run(List<String> command, Duration timeout) throws IOException {
        return run(command, null, null, null, timeout);
    }

    /**
     * Avvia un programma che può restare aperto quanto vuole l'utente, come un gestore di file, e aspetta al
     * più {@code grace} per sapere se non è partito. Dopo, il programma continua per conto suo, anche se
     * Deer Client si chiude: i suoi messaggi vanno in un file provvisorio e non in una pipe, che chiudendosi
     * potrebbe fermarlo.
     *
     * @return l'esito, senza lo standard output; vuoto se dopo {@code grace} il programma è ancora in corso
     */
    public static Optional<Result> launch(List<String> command, Duration grace) throws IOException {
        Path messages = Files.createTempFile("deer-client-", ".err");
        try {
            Process process = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(messages.toFile()).start();
            process.getOutputStream().close();
            if (!process.waitFor(grace.toMillis(), TimeUnit.MILLISECONDS)) {
                return Optional.empty();
            }
            return Optional.of(new Result(process.exitValue(), "",
                    new String(Files.readAllBytes(messages), StandardCharsets.UTF_8)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExplainedIOException(Explanation.of(ProcessProblem.INTERRUPTED), e);
        } finally {
            Files.deleteIfExists(messages);
        }
    }

    private static CompletableFuture<byte[]> drain(InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (stream; ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                stream.transferTo(buffer);
                return buffer.toByteArray();
            } catch (IOException e) {
                return new byte[0];
            }
        }, READERS);
    }
}
