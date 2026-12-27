package deer.client.ai.local;

import deer.client.ai.AiProblem;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Scarica un file e ne controlla dimensione e impronta mentre arriva. */
final class Download {
    private Download() {}

    private static final int BUFFER = 1 << 20;

    /**
     * Scrive in {@code out} i byte di {@code uri}, aggiornando anche {@code total}
     * se c'è, e controlla che siano proprio {@code size} byte con l'impronta
     * {@code sha256}.
     *
     * @param progress riceve i byte arrivati da questa chiamata, a pezzi
     * @param cancelled vero quando l'utente annulla
     * @throws CancellationException se l'utente annulla
     * @throws IOException se il server risponde male o il file non è quello atteso
     */
    static void into(HttpClient http, URI uri, long size, String sha256, OutputStream out, MessageDigest total,
            LongConsumer progress, BooleanSupplier cancelled) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2))
                .header("User-Agent", "deer-client").GET().build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        MessageDigest digest = sha256();
        long count = 0;
        try (InputStream in = response.body()) {
            if (response.statusCode() != 200) {
                throw new ExplainedIOException(Explanation.of(AiProblem.SERVER_ANSWERED, response.statusCode(), uri));
            }
            byte[] buffer = new byte[BUFFER];
            int n;
            while ((n = in.read(buffer)) > 0) {
                if (cancelled.getAsBoolean()) {
                    throw new CancellationException("Download annullato");
                }
                count += n;
                if (count > size) {
                    throw new ExplainedIOException(Explanation.of(AiProblem.FILE_TOO_LARGE, uri));
                }
                digest.update(buffer, 0, n);
                if (total != null) {
                    total.update(buffer, 0, n);
                }
                out.write(buffer, 0, n);
                progress.accept(n);
            }
        }
        if (count != size) {
            throw new ExplainedIOException(Explanation.of(AiProblem.FILE_HALF, count, size, uri));
        }
        if (!hex(digest).equals(sha256)) {
            throw new ExplainedIOException(Explanation.of(AiProblem.WRONG_SHA256, uri));
        }
    }

    /** L'impronta di un file sul disco. */
    static String sha256(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[BUFFER];
            int n;
            while ((n = in.read(buffer)) > 0) {
                digest.update(buffer, 0, n);
            }
        }
        return hex(digest);
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Il client HTTP dei download: segue i rinvii di GitHub verso il suo archivio dei file. */
    static HttpClient client() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30)).build();
    }
}
