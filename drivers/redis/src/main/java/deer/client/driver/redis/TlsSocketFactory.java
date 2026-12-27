package deer.client.driver.redis;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import redis.clients.jedis.JedisSocketFactory;
import redis.clients.jedis.exceptions.JedisConnectionException;

/**
 * La connessione TLS a Redis con il contesto costruito da Deer Client
 * ({@link deer.client.db.nosql.TlsContexts}): CA e certificato del client in
 * PEM, come per gli altri motori. Con {@code verifyHostname} il nome del
 * server si controlla contro il certificato (HTTPS).
 */
record TlsSocketFactory(String host, int port, SSLContext context, boolean verifyHostname, int timeoutMillis)
        implements JedisSocketFactory {

    @Override
    public Socket createSocket() {
        Socket plain = new Socket();
        try {
            plain.setSoTimeout(Math.max(timeoutMillis, 60_000));
            plain.setTcpNoDelay(true);
            plain.setKeepAlive(true);
            plain.connect(new InetSocketAddress(host, port), timeoutMillis);
            SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(plain, host, port, true);
            SSLParameters params = tls.getSSLParameters();
            if (verifyHostname) {
                params.setEndpointIdentificationAlgorithm("HTTPS");
            }
            tls.setSSLParameters(params);
            tls.startHandshake();
            return tls;
        } catch (IOException e) {
            try {
                plain.close();
            } catch (IOException ignored) {
                // già in errore
            }
            throw new JedisConnectionException("TLS: " + e.getMessage(), e);
        }
    }
}
