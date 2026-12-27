package deer.client.engine;

import deer.client.core.ProxySettings;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * Apre una connessione TCP verso una destinazione attraverso un proxy:
 * SOCKS 5 (RFC 1928) con l'autenticazione utente e password (RFC 1929) se
 * il profilo ha un utente, o HTTP con il metodo {@code CONNECT} e
 * l'autenticazione Basic. Il protocollo si scrive qui, senza
 * {@link java.net.Authenticator}: le credenziali di un proxy non diventano
 * globali per il processo. Il nome della destinazione lo risolve il proxy.
 */
final class ProxyConnector {
    /** Riga massima di una risposta HTTP del proxy. */
    private static final int MAX_HEADER = 16 * 1024;

    private ProxyConnector() {}

    /**
     * Apre la connessione.
     *
     * @param proxy il proxy
     * @param password la password del proxy, vuota se non ne ha; l'array resta di chi chiama
     * @param host la destinazione, vista dal proxy
     * @param port la porta della destinazione
     * @param timeoutMs quanto aspettare il proxy e la sua risposta
     * @return la connessione, già attraverso il proxy
     */
    static Socket connect(ProxySettings proxy, char[] password, String host, int port, int timeoutMs)
            throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(proxy.host(), proxy.effectivePort()), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            if (proxy.type() == ProxySettings.ProxyType.HTTP) {
                httpConnect(socket, proxy, password, host, port);
            } else {
                socks5(socket, proxy, password, host, port);
            }
            socket.setSoTimeout(0);
            return socket;
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    private static void socks5(Socket socket, ProxySettings proxy, char[] password, String host, int port)
            throws IOException {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        boolean auth = proxy.authenticated();
        out.write(auth ? new byte[] {5, 2, 0, 2} : new byte[] {5, 1, 0});
        out.flush();
        int version = readByte(in);
        int method = readByte(in);
        if (version != 5) {
            throw new IOException("il proxy non parla SOCKS 5");
        }
        if (method == 0xFF) {
            throw new IOException(auth ? "il proxy SOCKS rifiuta l'autenticazione con utente e password"
                    : "il proxy SOCKS vuole un'autenticazione: indica utente e password");
        }
        if (method == 2) {
            if (!auth) {
                throw new IOException("il proxy SOCKS vuole utente e password");
            }
            byte[] user = proxy.user().getBytes(StandardCharsets.UTF_8);
            byte[] pass = utf8(password);
            try {
                if (user.length > 255 || pass.length > 255) {
                    throw new IOException("utente o password del proxy troppo lunghi per SOCKS 5");
                }
                byte[] msg = new byte[3 + user.length + pass.length];
                msg[0] = 1;
                msg[1] = (byte) user.length;
                System.arraycopy(user, 0, msg, 2, user.length);
                msg[2 + user.length] = (byte) pass.length;
                System.arraycopy(pass, 0, msg, 3 + user.length, pass.length);
                out.write(msg);
                out.flush();
                Arrays.fill(msg, (byte) 0);
            } finally {
                Arrays.fill(pass, (byte) 0);
            }
            readByte(in);
            if (readByte(in) != 0) {
                throw new IOException("il proxy SOCKS ha rifiutato utente e password");
            }
        } else if (method != 0) {
            throw new IOException("il proxy SOCKS ha scelto un'autenticazione sconosciuta (" + method + ")");
        }
        byte[] name = host.getBytes(StandardCharsets.UTF_8);
        if (name.length > 255) {
            throw new IOException("nome della destinazione troppo lungo");
        }
        byte[] req = new byte[7 + name.length];
        req[0] = 5;
        req[1] = 1;
        req[2] = 0;
        req[3] = 3;
        req[4] = (byte) name.length;
        System.arraycopy(name, 0, req, 5, name.length);
        req[5 + name.length] = (byte) (port >> 8);
        req[6 + name.length] = (byte) port;
        out.write(req);
        out.flush();
        readByte(in);
        int reply = readByte(in);
        readByte(in);
        int type = readByte(in);
        int skip = switch (type) {
            case 1 -> 4;
            case 4 -> 16;
            case 3 -> readByte(in);
            default -> throw new IOException("risposta SOCKS non valida");
        };
        in.readNBytes(skip + 2);
        if (reply != 0) {
            throw new IOException("il proxy SOCKS non raggiunge " + host + ":" + port + " (" + socksError(reply) + ")");
        }
    }

    private static String socksError(int code) {
        return switch (code) {
            case 1 -> "errore del proxy";
            case 2 -> "non permesso dalle regole del proxy";
            case 3 -> "rete irraggiungibile";
            case 4 -> "server irraggiungibile";
            case 5 -> "connessione rifiutata";
            case 6 -> "tempo scaduto";
            default -> "codice " + code;
        };
    }

    private static void httpConnect(Socket socket, ProxySettings proxy, char[] password, String host, int port)
            throws IOException {
        String target = (host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host) + ":" + port;
        StringBuilder head = new StringBuilder("CONNECT ").append(target).append(" HTTP/1.1\r\nHost: ")
                .append(target).append("\r\n");
        byte[] request;
        if (proxy.authenticated()) {
            byte[] user = proxy.user().getBytes(StandardCharsets.UTF_8);
            byte[] pass = utf8(password);
            byte[] pair = new byte[user.length + 1 + pass.length];
            System.arraycopy(user, 0, pair, 0, user.length);
            pair[user.length] = ':';
            System.arraycopy(pass, 0, pair, user.length + 1, pass.length);
            byte[] encoded = Base64.getEncoder().encode(pair);
            Arrays.fill(pair, (byte) 0);
            Arrays.fill(pass, (byte) 0);
            byte[] prefix = (head + "Proxy-Authorization: Basic ").getBytes(StandardCharsets.US_ASCII);
            byte[] suffix = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
            request = new byte[prefix.length + encoded.length + suffix.length];
            System.arraycopy(prefix, 0, request, 0, prefix.length);
            System.arraycopy(encoded, 0, request, prefix.length, encoded.length);
            System.arraycopy(suffix, 0, request, prefix.length + encoded.length, suffix.length);
            Arrays.fill(encoded, (byte) 0);
        } else {
            request = (head + "\r\n").getBytes(StandardCharsets.US_ASCII);
        }
        OutputStream out = socket.getOutputStream();
        out.write(request);
        out.flush();
        Arrays.fill(request, (byte) 0);
        // Si legge un byte alla volta fino alla riga vuota: ciò che segue è già della destinazione.
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < 4) {
            int b = readByte(in);
            header.write(b);
            matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
            if (header.size() > MAX_HEADER) {
                throw new IOException("risposta del proxy HTTP troppo lunga");
            }
        }
        String status = header.toString(StandardCharsets.ISO_8859_1).lines().findFirst().orElse("");
        String[] parts = status.split(" ", 3);
        if (parts.length < 2 || !parts[0].toUpperCase(Locale.ROOT).startsWith("HTTP/")) {
            throw new IOException("il proxy non risponde in HTTP");
        }
        if (!parts[1].equals("200")) {
            String reason = parts[1].equals("407") ? "il proxy HTTP vuole utente e password, o li ha rifiutati"
                    : "il proxy HTTP ha risposto «" + status.strip() + "»";
            throw new IOException(reason);
        }
    }

    private static byte[] utf8(char[] chars) {
        if (chars == null || chars.length == 0) {
            return new byte[0];
        }
        ByteBuffer buffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars));
        byte[] out = new byte[buffer.remaining()];
        buffer.get(out);
        if (buffer.hasArray()) {
            Arrays.fill(buffer.array(), (byte) 0);
        }
        return out;
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) {
            throw new EOFException("il proxy ha chiuso la connessione");
        }
        return b;
    }
}
