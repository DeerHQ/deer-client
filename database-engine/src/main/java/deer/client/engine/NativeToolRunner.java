package deer.client.engine;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Esegue uno strumento nativo senza shell, con la password solo
 * nell'ambiente del processo, e passa l'output (standard output e standard
 * error insieme) una riga alla volta. {@link #cancel()} termina il processo.
 * L'output si legge come UTF-8; ciò che non lo è, nella codifica del sistema.
 */
public final class NativeToolRunner {
    /** Quanto si aspetta un processo a cui è stato chiesto di fermarsi. */
    private static final int STOP_SECONDS = 5;

    private volatile Process process;
    private volatile boolean cancelled;
    private final Charset system;

    /** Un esecutore per un solo comando. */
    public NativeToolRunner() {
        this(Charset.forName(System.getProperty("native.encoding")));
    }

    NativeToolRunner(Charset system) {
        this.system = system;
    }

    /**
     * Avvia il comando. Quando il risultato arriva il processo è finito, anche
     * dopo un annullamento: i suoi file non li tiene più aperti nessuno.
     *
     * @param command il comando
     * @param onLine riceve ogni riga d'output, da un thread in background
     * @return il codice d'uscita
     */
    public CompletableFuture<Integer> start(NativeCommand command, Consumer<String> onLine) {
        return start(command.command(), command.environment(), "", onLine);
    }

    /** Come sopra, per un programma che legge ordini e segreti dallo standard input. */
    public CompletableFuture<Integer> start(java.util.List<String> command, String input, Consumer<String> onLine) {
        return start(command, java.util.Map.of(), input, onLine);
    }

    private CompletableFuture<Integer> start(java.util.List<String> command, java.util.Map<String, String> environment,
            String input, Consumer<String> onLine) {
        return CompletableFuture.supplyAsync(() -> {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            builder.environment().putAll(environment);
            Process p = null;
            try {
                if (cancelled) {
                    throw cancelledError();
                }
                p = builder.start();
                process = p;
                if (cancelled) {
                    // «Annulla» arrivato mentre il processo partiva: non l'ha visto.
                    p.destroy();
                }
                try (var out = p.getOutputStream()) {
                    out.write(input.getBytes(StandardCharsets.UTF_8));
                }
                // ISO 8859-1 tiene ogni byte com'è: la codifica si sceglie riga per riga, in decode.
                try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(),
                        StandardCharsets.ISO_8859_1))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        onLine.accept(decode(line.getBytes(StandardCharsets.ISO_8859_1), system));
                    }
                }
                int code = p.waitFor();
                if (cancelled) {
                    throw cancelledError();
                }
                return code;
            } catch (IOException e) {
                // Terminato il processo, anche leggere la sua uscita può fallire: resta un annullamento.
                throw new java.util.concurrent.CompletionException(cancelled ? cancelledError() : e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CompletionException(e);
            } finally {
                stop(p);
            }
        }, r -> Thread.ofVirtual().name("strumento-nativo").start(r));
    }

    private static IOException cancelledError() {
        return new ExplainedIOException(Explanation.of(EngineProblem.TOOL_CANCELLED));
    }

    /** Aspetta che il processo sia finito; se non si ferma da solo, lo chiude di forza. */
    private static void stop(Process p) {
        if (p == null || !p.isAlive()) {
            return;
        }
        p.destroy();
        try {
            if (!p.waitFor(STOP_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly().waitFor(STOP_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Legge una riga. Su Windows, in un pipe, gli strumenti di PostgreSQL scrivono i propri messaggi
     * nella codifica del sistema, ma riportano quelli del server e i dati in UTF-8, anche sulla stessa
     * riga: ogni carattere che non è UTF-8 valido si legge con la codifica del sistema.
     */
    private static String decode(byte[] line, Charset system) {
        CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder();
        ByteBuffer in = ByteBuffer.wrap(line);
        CharBuffer out = CharBuffer.allocate(line.length);
        StringBuilder text = new StringBuilder(line.length);
        while (utf8.reset().decode(in, out, true).isError()) {
            text.append(out.flip());
            out.clear();
            appendOne(text, in, system);
        }
        return text.append(out.flip()).toString();
    }

    /** Il prossimo carattere nella codifica indicata, di uno o più byte; {@code U+FFFD} se non lo è. */
    private static void appendOne(StringBuilder text, ByteBuffer in, Charset charset) {
        for (int length = 1; length <= Math.min(4, in.remaining()); length++) {
            try {
                text.append(charset.newDecoder().decode(in.slice(in.position(), length)));
                in.position(in.position() + length);
                return;
            } catch (CharacterCodingException e) {
                // Un carattere di più byte: si prova con uno in più.
            }
        }
        text.append('\uFFFD');
        in.position(in.position() + 1);
    }

    /** Vero dopo {@link #cancel()}. */
    public boolean cancelled() {
        return cancelled;
    }

    /** Termina il processo; se non è ancora partito, non parte. */
    public void cancel() {
        cancelled = true;
        Process p = process;
        if (p != null) {
            p.destroy();
        }
    }
}
