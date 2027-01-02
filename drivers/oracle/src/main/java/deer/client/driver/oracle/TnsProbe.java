package deer.client.driver.oracle;

import deer.client.db.admin.NetworkFiles.Probe;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Chiede al listener se conosce il servizio con il solo pacchetto di connessione TNS: senza credenziali e senza
 * aprire una sessione.
 */
final class TnsProbe {
    private static final int HEADER = 58;
    private static final int ACCEPT = 2;
    private static final int REFUSE = 4;
    private static final int REDIRECT = 5;
    private static final int RESEND = 11;

    private TnsProbe() {}

    static Probe probe(String host, int port, String name, boolean sid) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(5000);
            byte[] packet = packet(host, port, name, sid);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            for (int i = 0; i < 2; i++) {
                socket.getOutputStream().write(packet);
                byte[] head = new byte[8];
                in.readFully(head);
                int type = head[4];
                int length = ((head[0] & 0xff) << 8) | (head[1] & 0xff);
                byte[] body = new byte[Math.max(0, Math.min(length, 8192) - 8)];
                in.readFully(body);
                if (type != RESEND) {
                    return answer(type, new String(body, StandardCharsets.ISO_8859_1));
                }
            }
            // Il listener chiede di rimandare solo dopo aver trovato il servizio.
            return Probe.REACHABLE;
        } catch (ConnectException e) {
            return Probe.NO_LISTENER;
        } catch (IOException | IllegalArgumentException e) {
            return Probe.UNREACHABLE;
        }
    }

    static Probe answer(int type, String body) {
        if (type == ACCEPT || type == REDIRECT) {
            return Probe.REACHABLE;
        }
        if (type == REFUSE) {
            return body.contains("ERR=12514") || body.contains("ERR=12505") ? Probe.UNKNOWN_SERVICE
                    : Probe.REACHABLE;
        }
        return Probe.NO_LISTENER;
    }

    static byte[] packet(String host, int port, String name, boolean sid) {
        byte[] data = ("(DESCRIPTION=(CONNECT_DATA=(" + (sid ? "SID" : "SERVICE_NAME") + "=" + name
                + ")(CID=(PROGRAM=deer)(HOST=client)(USER=deer)))(ADDRESS=(PROTOCOL=TCP)(HOST=" + host + ")(PORT="
                + port + ")))").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer out = ByteBuffer.allocate(HEADER + data.length);
        out.putShort((short) (HEADER + data.length)).putShort((short) 0).put((byte) 1).put((byte) 0)
                .putShort((short) 0);
        // Versione, versione compatibile, opzioni, SDU, TDU, caratteristiche del protocollo, turnaround, «uno».
        for (int value : new int[] {314, 300, 0, 8192, 32767, 0x7F08, 0, 1}) {
            out.putShort((short) value);
        }
        out.putShort((short) data.length).putShort((short) HEADER).putInt(2048).put((byte) 0x41).put((byte) 0x41);
        out.position(HEADER);
        out.put(data);
        return out.array();
    }
}
