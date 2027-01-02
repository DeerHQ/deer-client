package deer.client.analysis.send;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Invia un messaggio con allegati a un server SMTP. La connessione è sempre cifrata e il nome del server
 * verificato; solo verso il computer stesso si accetta il testo in chiaro.
 */
public final class Smtp {
    private static final int TIMEOUT_MILLIS = 30_000;

    private Smtp() {}

    public static void send(SendDestination to, char[] password, String subject, String body, List<Path> files)
            throws IOException {
        if (to.recipients().isEmpty() || to.from().isEmpty()) {
            throw new IOException("SMTP: from/recipients");
        }
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(to.host(), to.effectivePort()), TIMEOUT_MILLIS);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            if (to.implicitTls()) {
                socket = secure(socket, to);
            }
            Session s = new Session(socket);
            s.expect(220);
            String features = s.command("EHLO localhost", 250);
            boolean encrypted = to.implicitTls();
            if (!encrypted && features.toUpperCase(java.util.Locale.ROOT).contains("STARTTLS")) {
                s.command("STARTTLS", 220);
                socket = secure(socket, to);
                s = new Session(socket);
                s.command("EHLO localhost", 250);
                encrypted = true;
            }
            if (!encrypted && !socket.getInetAddress().isLoopbackAddress()) {
                throw new IOException("SMTP: STARTTLS");
            }
            if (!to.user().isEmpty()) {
                byte[] secret = (' ' + to.user() + ' ' + new String(password)).replace(' ', '\0')
                        .getBytes(StandardCharsets.UTF_8);
                // Il comando non entra in nessun messaggio d'errore.
                s.command("AUTH PLAIN " + Base64.getEncoder().encodeToString(secret), 235);
            }
            s.command("MAIL FROM:<" + address(to.from()) + ">", 250);
            for (String recipient : to.recipients()) {
                s.command("RCPT TO:<" + address(recipient) + ">", 250);
            }
            s.command("DATA", 354);
            write(s.out, to, subject, body, files);
            s.command(".", 250);
            s.command("QUIT", 221);
        } finally {
            socket.close();
        }
    }

    private static Socket secure(Socket plain, SendDestination to) throws IOException {
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, to.host(), to.effectivePort(), true);
        var parameters = tls.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(parameters);
        tls.startHandshake();
        return tls;
    }

    static String address(String a) throws IOException {
        String s = a.strip();
        if (s.isEmpty() || s.matches(".*[<>\\s].*")) {
            throw new IOException("SMTP: " + s);
        }
        return s;
    }

    /** Il messaggio MIME; le righe in base64 non cominciano mai con un punto. */
    static void write(OutputStream out, SendDestination to, String subject, String body, List<Path> files)
            throws IOException {
        String boundary = "deer-" + UUID.randomUUID();
        line(out, "From: " + to.from());
        line(out, "To: " + String.join(", ", to.recipients()));
        line(out, "Subject: " + encoded(subject));
        line(out, "Date: " + DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now()));
        line(out, "MIME-Version: 1.0");
        line(out, "Content-Type: multipart/mixed; boundary=\"" + boundary + "\"");
        line(out, "");
        line(out, "--" + boundary);
        line(out, "Content-Type: text/plain; charset=UTF-8");
        line(out, "Content-Transfer-Encoding: base64");
        line(out, "");
        base64(out, body.getBytes(StandardCharsets.UTF_8));
        for (Path file : files) {
            String name = encoded(String.valueOf(file.getFileName())).replace("\"", "'");
            line(out, "--" + boundary);
            line(out, "Content-Type: application/octet-stream; name=\"" + name + "\"");
            line(out, "Content-Disposition: attachment; filename=\"" + name + "\"");
            line(out, "Content-Transfer-Encoding: base64");
            line(out, "");
            base64(out, Files.readAllBytes(file));
        }
        line(out, "--" + boundary + "--");
        out.flush();
    }

    private static String encoded(String text) {
        String flat = text.replaceAll("[\\r\\n]+", " ");
        return flat.chars().allMatch(c -> c < 128) ? flat
                : "=?UTF-8?B?" + Base64.getEncoder().encodeToString(flat.getBytes(StandardCharsets.UTF_8)) + "?=";
    }

    private static void base64(OutputStream out, byte[] bytes) throws IOException {
        out.write(Base64.getMimeEncoder().encode(bytes));
        line(out, "");
    }

    private static void line(OutputStream out, String text) throws IOException {
        out.write((text + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static final class Session {
        private final BufferedReader in;
        private final OutputStream out;

        Session(Socket socket) throws IOException {
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            out = new java.io.BufferedOutputStream(socket.getOutputStream());
        }

        String command(String command, int expected) throws IOException {
            line(out, command);
            out.flush();
            return expect(expected);
        }

        String expect(int code) throws IOException {
            StringBuilder all = new StringBuilder();
            String line;
            do {
                line = in.readLine();
                if (line == null || line.length() < 3) {
                    throw new IOException("SMTP: " + all);
                }
                all.append(line).append('\n');
            } while (line.length() > 3 && line.charAt(3) == '-');
            if (!line.startsWith(String.valueOf(code))) {
                throw new IOException("SMTP: " + line);
            }
            return all.toString();
        }
    }
}
