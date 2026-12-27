package deer.client.engine;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.sshd.agent.SshAgent;
import org.apache.sshd.agent.SshAgentFactory;
import org.apache.sshd.agent.SshAgentServer;
import org.apache.sshd.agent.common.AbstractAgentProxy;
import org.apache.sshd.common.FactoryManager;
import org.apache.sshd.common.channel.ChannelFactory;
import org.apache.sshd.common.session.ConnectionService;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.util.buffer.Buffer;
import org.apache.sshd.common.util.buffer.ByteArrayBuffer;

/**
 * Il collegamento all'agente SSH in esecuzione, senza librerie native: su
 * macOS e Linux il socket Unix indicato da {@code SSH_AUTH_SOCK}, su Windows
 * la pipe dell'agente OpenSSH {@code \\.\pipe\openssh-ssh-agent}.
 *
 * <p>Il protocollo (draft-miller-ssh-agent: elenco delle chiavi e firma) lo
 * scrive e lo legge {@link AbstractAgentProxy} di Apache MINA SSHD; qui c'è
 * solo il trasporto dei messaggi. Le chiavi private restano nell'agente: il
 * client riceve le chiavi pubbliche e le firme.
 */
final class SshAgentConnector implements SshAgentFactory {
    /** La pipe dell'agente OpenSSH di Windows. */
    static final String WINDOWS_PIPE = "\\\\.\\pipe\\openssh-ssh-agent";
    /** Un messaggio dell'agente più lungo di così è un errore di protocollo. */
    private static final int MAX_MESSAGE = 256 * 1024;

    private final String address;

    /**
     * @param address il percorso del socket Unix o della pipe di Windows
     */
    SshAgentConnector(String address) {
        this.address = address;
    }

    /**
     * Dove si trova l'agente in questo ambiente.
     *
     * @param env le variabili d'ambiente
     * @param windows vero su Windows
     * @return il socket o la pipe, o {@code null} se non c'è un agente da usare
     */
    static String locate(Map<String, String> env, boolean windows) {
        String sock = env.get(SshAgent.SSH_AUTHSOCKET_ENV_NAME);
        if (sock != null && !sock.isBlank()) {
            return sock.strip();
        }
        return windows ? WINDOWS_PIPE : null;
    }

    /** Dove si trova l'agente sulla macchina che esegue il client. */
    static String locate() {
        return locate(System.getenv(), System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
    }

    @Override
    public List<ChannelFactory> getChannelForwardingFactories(FactoryManager manager) {
        return List.of();
    }

    @Override
    public SshAgent createClient(Session session, FactoryManager manager) throws IOException {
        return new Proxy(open(address));
    }

    @Override
    public SshAgentServer createServer(ConnectionService service) throws IOException {
        throw new IOException("L'inoltro dell'agente SSH non è previsto");
    }

    private static Transport open(String address) throws IOException {
        if (address.startsWith("\\\\.\\pipe\\")) {
            return new PipeTransport(new RandomAccessFile(address, "rw"));
        }
        SocketChannel channel = SocketChannel.open(StandardProtocolFamily.UNIX);
        try {
            channel.connect(UnixDomainSocketAddress.of(Path.of(address)));
        } catch (IOException e) {
            channel.close();
            throw new ExplainedIOException(Explanation.of(NetworkProblem.AGENT_UNREACHABLE, e.getMessage()), e);
        }
        return new SocketTransport(channel);
    }

    /** Un messaggio intero va, un messaggio intero torna: lunghezza su 4 byte, poi il contenuto. */
    private interface Transport extends Closeable {
        void write(byte[] data, int offset, int length) throws IOException;

        void readFully(byte[] into) throws IOException;

        default byte[] exchange(byte[] data, int offset, int length) throws IOException {
            write(data, offset, length);
            byte[] header = new byte[4];
            readFully(header);
            int size = ((header[0] & 0xff) << 24) | ((header[1] & 0xff) << 16) | ((header[2] & 0xff) << 8)
                    | (header[3] & 0xff);
            if (size <= 0 || size > MAX_MESSAGE) {
                throw new ExplainedIOException(Explanation.of(NetworkProblem.AGENT_BAD_LENGTH, size));
            }
            byte[] body = new byte[size];
            readFully(body);
            return body;
        }
    }

    private record SocketTransport(SocketChannel channel) implements Transport {
        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            ByteBuffer b = ByteBuffer.wrap(data, offset, length);
            while (b.hasRemaining()) {
                channel.write(b);
            }
        }

        @Override
        public void readFully(byte[] into) throws IOException {
            ByteBuffer b = ByteBuffer.wrap(into);
            while (b.hasRemaining()) {
                if (channel.read(b) < 0) {
                    throw new ExplainedIOException(Explanation.of(NetworkProblem.AGENT_CLOSED));
                }
            }
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    private record PipeTransport(RandomAccessFile pipe) implements Transport {
        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            pipe.write(data, offset, length);
        }

        @Override
        public void readFully(byte[] into) throws IOException {
            pipe.readFully(into);
        }

        @Override
        public void close() throws IOException {
            pipe.close();
        }
    }

    /** Il client del protocollo di MINA, sopra il trasporto. */
    private static final class Proxy extends AbstractAgentProxy {
        private final Transport transport;
        private volatile boolean open = true;

        Proxy(Transport transport) {
            super(null);
            this.transport = transport;
        }

        @Override
        protected synchronized Buffer request(Buffer buffer) throws IOException {
            if (!open) {
                throw new IOException("Collegamento all'agente SSH chiuso");
            }
            byte[] reply = transport.exchange(buffer.array(), buffer.rpos(), buffer.available());
            return new ByteArrayBuffer(reply);
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() throws IOException {
            open = false;
            try {
                super.close();
            } finally {
                transport.close();
            }
        }
    }
}
