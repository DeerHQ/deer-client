package deer.client.engine;

import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Carica file su un server SFTP (versione 3 del protocollo), con la chiave del server controllata come
 * per i tunnel: un server non in {@code known_hosts} si rifiuta se non c'è chi può confermarlo.
 */
public final class SftpUpload {
    private static final int INIT = 1;
    private static final int VERSION = 2;
    private static final int OPEN = 3;
    private static final int CLOSE = 4;
    private static final int WRITE = 6;
    private static final int STATUS = 101;
    private static final int HANDLE = 102;
    private static final int WRITE_CREATE_TRUNCATE = 0x02 | 0x08 | 0x10;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private SftpUpload() {}

    /**
     * @param ssh il server e il modo di accedere
     * @param secret la password o la passphrase della chiave
     * @param directory la cartella sul server, vuota per quella iniziale
     * @param prompt chi conferma una chiave mai vista, o {@code null} per rifiutarla
     */
    public static void send(SshSettings ssh, char[] secret, Path knownHosts, String directory, List<Path> files,
            HostKeyPrompt prompt) throws DatabaseException, IOException {
        try (SshTunnel tunnel = SshTunnel.open(ssh, ssh.host(), ssh.effectivePort(), secret, knownHosts, null, 0,
                null, TIMEOUT, prompt);
                var channel = tunnel.session().createSubsystemChannel("sftp")) {
            channel.open().verify(TIMEOUT);
            var out = new DataOutputStream(channel.getInvertedIn());
            var in = new DataInputStream(channel.getInvertedOut());
            out.writeInt(5);
            out.writeByte(INIT);
            out.writeInt(3);
            out.flush();
            expect(in, VERSION);
            int id = 0;
            for (Path file : files) {
                String remote = (directory.isEmpty() ? "" : directory.replaceAll("/+$", "") + "/")
                        + file.getFileName();
                byte[] name = remote.getBytes(StandardCharsets.UTF_8);
                out.writeInt(1 + 4 + 4 + name.length + 4 + 4);
                out.writeByte(OPEN);
                out.writeInt(++id);
                string(out, name);
                out.writeInt(WRITE_CREATE_TRUNCATE);
                out.writeInt(0);
                out.flush();
                byte[] handle = handle(in);
                try (InputStream data = Files.newInputStream(file)) {
                    byte[] block = new byte[32_768];
                    long offset = 0;
                    int n;
                    while ((n = data.read(block)) > 0) {
                        out.writeInt(1 + 4 + 4 + handle.length + 8 + 4 + n);
                        out.writeByte(WRITE);
                        out.writeInt(++id);
                        string(out, handle);
                        out.writeLong(offset);
                        out.writeInt(n);
                        out.write(block, 0, n);
                        out.flush();
                        status(in);
                        offset += n;
                    }
                }
                out.writeInt(1 + 4 + 4 + handle.length);
                out.writeByte(CLOSE);
                out.writeInt(++id);
                string(out, handle);
                out.flush();
                status(in);
            }
        }
    }

    private static void string(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    /** Il corpo del pacchetto dopo il tipo. */
    private static byte[] expect(DataInputStream in, int type) throws IOException {
        int length = in.readInt();
        int got = in.readByte() & 0xff;
        byte[] body = in.readNBytes(length - 1);
        if (got != type) {
            if (got == STATUS) {
                check(body);
            }
            throw new IOException("SFTP: " + got);
        }
        return body;
    }

    private static byte[] handle(DataInputStream in) throws IOException {
        byte[] body = expect(in, HANDLE);
        var b = java.nio.ByteBuffer.wrap(body);
        b.getInt();
        byte[] handle = new byte[b.getInt()];
        b.get(handle);
        return handle;
    }

    private static void status(DataInputStream in) throws IOException {
        check(expect(in, STATUS));
    }

    private static void check(byte[] body) throws IOException {
        var b = java.nio.ByteBuffer.wrap(body);
        b.getInt();
        int code = b.getInt();
        if (code != 0) {
            byte[] message = new byte[b.remaining() >= 4 ? b.getInt() : 0];
            b.get(message);
            throw new IOException("SFTP " + code + ": " + new String(message, StandardCharsets.UTF_8));
        }
    }
}
