package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explained;
import deer.client.core.SignIn;
import deer.client.db.DatabaseException;
import deer.client.platform.common.SessionCredentialStore;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** L'accesso con l'identità aziendale, contro un servizio di identità finto. */
@Timeout(60)
class SignInServiceTest {
    private HttpServer server;
    private final List<String> grants = new ArrayList<>();
    /** La risposta del punto dei gettoni: codice e corpo. */
    private int status = 200;
    private String answer = "{\"access_token\":\"a1\",\"refresh_token\":\"r1\",\"expires_in\":3600}";
    /** Quello che il servizio aggiunge al ritorno dal browser; vuoto: il codice. */
    private String redirect = "code=c";
    private final SessionCredentialStore store = new SessionCredentialStore();
    private final CredentialService credentials = new CredentialService(store);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", x -> {
            grants.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private SignInService service() {
        return new SignInService(credentials, this::browse, "ok", Duration.ofSeconds(5));
    }

    /** Il browser finto: torna subito all'indirizzo di ritorno. */
    private void browse(URI uri) {
        Map<String, String> q = new HashMap<>();
        for (String pair : uri.getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            q.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        HttpClient.newHttpClient().sendAsync(HttpRequest.newBuilder(URI.create(q.get("redirect_uri") + "?"
                + redirect + "&state=" + q.get("state"))).build(), HttpResponse.BodyHandlers.discarding());
    }

    private ConnectionProfile profile() {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        return ConnectionProfile.create("finta", "postgresql").withOptions(ConnectionOptions.DEFAULTS.withSignIn(
                new SignIn(SignIn.Kind.BROWSER, base + "/authorize", base + "/token", "app", "")));
    }

    private static String token(SignInService s, ConnectionProfile p) throws DatabaseException {
        return new String(s.token(p, true, () -> false));
    }

    private static SignInProblem problem(SignInService s, ConnectionProfile p, boolean interactive) {
        DatabaseException e = assertThrows(DatabaseException.class, () -> s.token(p, interactive, () -> false));
        return (SignInProblem) ((Explained) e).explanation().code();
    }

    @Test
    void riuscitoEsciENuovoAccesso() throws Exception {
        SignInService s = service();
        ConnectionProfile p = profile();
        assertEquals("a1", token(s, p));
        assertEquals("a1", token(s, p));
        assertEquals(1, grants.size());
        s.signOut(p.id()).write();
        assertTrue(store.read(CredentialKeys.signInToken(p.id())).isEmpty());
        token(s, p);
        assertTrue(grants.getLast().contains("authorization_code"));
    }

    @Test
    void annullatoESenzaSecondoFattoreERifiutato() {
        redirect = "error=access_denied";
        assertEquals(SignInProblem.CANCELLED, problem(service(), profile(), true));
        redirect = "error=interaction_required&error_description=mfa";
        assertEquals(SignInProblem.SECOND_FACTOR, problem(service(), profile(), true));
        redirect = "code=c";
        status = 400;
        answer = "{\"error\":\"unauthorized_client\"}";
        assertEquals(SignInProblem.REFUSED, problem(service(), profile(), true));
    }

    @Test
    void scadutoSiRinnovaENonSiApreIlBrowserSeIlRinnovoNonVale() throws Exception {
        SignInService s = service();
        ConnectionProfile p = profile();
        answer = "{\"access_token\":\"a1\",\"refresh_token\":\"r1\",\"expires_in\":1}";
        token(s, p);
        answer = "{\"access_token\":\"a2\",\"expires_in\":1}";
        assertEquals("a2", token(s, p));
        assertTrue(grants.getLast().contains("refresh_token=r1"));
        status = 400;
        answer = "{\"error\":\"invalid_grant\"}";
        assertEquals(SignInProblem.EXPIRED, problem(s, p, false));
    }

    @Test
    void dallaRigaDiComandoFallisceSubito() {
        SignInService s = new SignInService(credentials, null, "");
        assertEquals(SignInProblem.BROWSER_REQUIRED, problem(s, profile(), true));
    }
}
