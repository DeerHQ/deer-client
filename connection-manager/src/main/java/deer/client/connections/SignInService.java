package deer.client.connections;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.core.SignIn;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.platform.CredentialException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * I gettoni di accesso (ADR 0041), con OAuth 2.0 / OpenID Connect e le sole classi del JDK.
 * Il gettone di accesso resta in memoria; quello di rinnovo va nell'archivio credenziali, o
 * resta in memoria se non è disponibile. Nessun gettone o segreto finisce in log o messaggi.
 */
public final class SignInService {
    private static final Logger LOG = LoggerFactory.getLogger(SignInService.class);
    /** Quanto prima della scadenza si rinnova. */
    static final Duration MARGIN = Duration.ofMinutes(5);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Chi apre il browser del sistema. */
    @FunctionalInterface
    public interface Browser {
        void open(URI uri) throws Exception;
    }

    /** Con chi si è entrati e fino a quando vale il gettone. */
    public record Status(String account, Instant expires) {}

    private record Token(SignIn signIn, char[] access, Status status) {}

    private final CredentialService credentials;
    private final Browser browser;
    private final String donePage;
    private final Duration browserTimeout;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private HttpClient http;

    /**
     * @param browser {@code null} dalla riga di comando: l'accesso che lo richiede fallisce subito
     * @param donePage il testo che il browser mostra ad accesso finito
     */
    public SignInService(CredentialService credentials, Browser browser, String donePage) {
        this(credentials, browser, donePage, Duration.ofMinutes(5));
    }

    SignInService(CredentialService credentials, Browser browser, String donePage, Duration browserTimeout) {
        this.credentials = credentials;
        this.browser = browser;
        this.donePage = donePage;
        this.browserTimeout = browserTimeout;
    }

    /** L'account e la scadenza del gettone in memoria. */
    public Optional<Status> status(String profileId) {
        return Optional.ofNullable(tokens.get(profileId)).map(Token::status);
    }

    /**
     * Il gettone del profilo, rinnovato se sta per scadere.
     *
     * @param interactive falso se non si deve aprire il browser
     * @param cancelled vero quando chi aspetta ha annullato
     */
    public char[] token(ConnectionProfile profile, boolean interactive, BooleanSupplier cancelled)
            throws DatabaseException {
        synchronized (locks.computeIfAbsent(profile.id(), id -> new Object())) {
            SignIn s = profile.options().signIn();
            Token known = tokens.get(profile.id());
            if (known != null && known.signIn().equals(s)
                    && known.status().expires().isAfter(Instant.now().plus(MARGIN))) {
                return known.access().clone();
            }
            return switch (s.kind()) {
                case BROWSER -> browserToken(profile, s, interactive, cancelled);
                case MACHINE -> machineToken(profile, s);
                case APPLICATION -> applicationToken(profile, s);
                case STANDARD -> throw new IllegalStateException("profilo senza gettone");
            };
        }
    }

    /**
     * Un gettone per un altro servizio con la stessa identità del profilo, per esempio quello di gestione del
     * servizio cloud. Non si salva e non sostituisce quello del database.
     *
     * @param scope l'ambito richiesto, che finisce in {@code /.default}
     */
    public char[] serviceToken(ConnectionProfile profile, String scope, BooleanSupplier cancelled)
            throws DatabaseException {
        SignIn s = profile.options().signIn();
        switch (s.kind()) {
            case APPLICATION -> {
                return applicationToken(profile, s, scope);
            }
            case MACHINE -> {
                // Il servizio dei metadati prende l'ambito come risorsa nell'indirizzo.
                String resource = "resource=" + URLEncoder.encode(scope.replace("/.default", "/"),
                        StandardCharsets.UTF_8);
                String url = s.tokenUrl().matches(".*[?&]resource=.*")
                        ? s.tokenUrl().replaceAll("resource=[^&]*", resource)
                        : s.tokenUrl() + (s.tokenUrl().contains("?") ? "&" : "?") + resource;
                Reply reply = send(HttpRequest.newBuilder(checked(url, true)).timeout(Duration.ofSeconds(20))
                        .header("Metadata", "true").GET().build());
                return access(reply);
            }
            case BROWSER -> {
                // Con il gettone di rinnovo dell'accesso al database; se non c'è, prima si entra.
                String key = CredentialKeys.signInToken(profile.id());
                if (bound(key, s).isEmpty()) {
                    Arrays.fill(token(profile, true, cancelled), '\0');
                }
                String refresh = bound(key, s).orElseThrow(() -> problem(SignInProblem.EXPIRED));
                return access(post(s, form("grant_type", "refresh_token", "client_id", s.clientId(),
                        "refresh_token", refresh, "scope", scope)));
            }
            default -> throw new IllegalStateException("profilo senza gettone");
        }
    }

    private char[] access(Reply reply) throws DatabaseException {
        String token = reply.body().path("access_token").asText();
        if (!reply.ok() || token.isEmpty()) {
            throw refused(reply.body());
        }
        return token.toCharArray();
    }

    /** Toglie i gettoni: la connessione successiva chiede di nuovo l'accesso. */
    public CredentialService.Change signOut(String profileId) {
        Token old = tokens.remove(profileId);
        if (old != null) {
            Arrays.fill(old.access(), '\0');
        }
        return credentials.forgettingSecret(CredentialKeys.signInToken(profileId));
    }

    /**
     * Ricorda il segreto dell'applicazione legato all'indirizzo a cui si manda: un profilo
     * cambiato da altri non lo porta altrove.
     */
    public CredentialService.Change rememberingClientSecret(ConnectionProfile profile, Secret secret,
            boolean persist) {
        try (Secret bound = Secret.of(binding(profile.options().signIn()) + "\n" + secret.reveal())) {
            return credentials.rememberingSecret(CredentialKeys.signInSecret(profile.id()), bound, persist);
        }
    }

    private static String binding(SignIn s) {
        return s.tokenUrl() + " " + s.clientId();
    }

    /** Il segreto salvato sotto la chiave, se è per questo indirizzo. */
    private Optional<String> bound(String key, SignIn s) throws DatabaseException {
        try {
            Optional<Secret> stored = credentials.secret(key);
            if (stored.isEmpty()) {
                return Optional.empty();
            }
            try (Secret value = stored.get()) {
                String[] parts = value.reveal().split("\n", 2);
                return parts.length == 2 && parts[0].equals(binding(s)) ? Optional.of(parts[1]) : Optional.empty();
            }
        } catch (CredentialException e) {
            throw new DatabaseException(e.getMessage(), e);
        }
    }

    private char[] browserToken(ConnectionProfile profile, SignIn s, boolean interactive,
            BooleanSupplier cancelled) throws DatabaseException {
        require(s.authorizationUrl(), s.tokenUrl(), s.clientId());
        String key = CredentialKeys.signInToken(profile.id());
        Optional<String> refresh = bound(key, s);
        if (refresh.isPresent()) {
            Map<String, String> form = form("grant_type", "refresh_token", "client_id", s.clientId(),
                    "refresh_token", refresh.get());
            Reply reply = post(s, form);
            if (reply.ok()) {
                return keep(profile, s, reply.body(), refresh.get(), "");
            }
            if (!reply.body().path("error").asText().equals("invalid_grant")) {
                throw refused(reply.body());
            }
            signOut(profile.id());
        }
        if (browser == null) {
            throw problem(SignInProblem.BROWSER_REQUIRED);
        }
        if (!interactive) {
            throw problem(SignInProblem.EXPIRED);
        }
        return authorize(profile, s, cancelled);
    }

    /** Codice di autorizzazione con PKCE, ricevuto su una porta di questo computer. */
    private char[] authorize(ConnectionProfile profile, SignIn s, BooleanSupplier cancelled)
            throws DatabaseException {
        String verifier = random();
        String state = random();
        URI authorization = checked(s.authorizationUrl(), false);
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(300);
            String redirect = "http://localhost:" + server.getLocalPort() + "/";
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            String query = encode(form("response_type", "code", "client_id", s.clientId(), "redirect_uri", redirect,
                    "scope", s.scope().isEmpty() ? "openid profile offline_access" : s.scope(), "state", state,
                    "code_challenge", challenge, "code_challenge_method", "S256", "prompt", "select_account"));
            browser.open(URI.create(authorization + (authorization.getQuery() == null ? "?" : "&") + query));
            Map<String, String> answer = await(server, state, cancelled);
            if (answer.containsKey("error")) {
                throw refused(JSON.valueToTree(answer));
            }
            Reply reply = post(s, form("grant_type", "authorization_code", "client_id", s.clientId(),
                    "code", answer.getOrDefault("code", ""), "redirect_uri", redirect, "code_verifier", verifier));
            if (!reply.ok()) {
                throw refused(reply.body());
            }
            return keep(profile, s, reply.body(), "", "");
        } catch (DatabaseException e) {
            throw e;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw problem(SignInProblem.UNREACHABLE, String.valueOf(e.getMessage()));
        }
    }

    private Map<String, String> await(ServerSocket server, String state, BooleanSupplier cancelled)
            throws IOException, DatabaseException {
        Instant end = Instant.now().plus(browserTimeout);
        while (Instant.now().isBefore(end) && !cancelled.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(2000);
                String line = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                        StandardCharsets.US_ASCII)).readLine();
                int q = line == null ? -1 : line.indexOf('?');
                Map<String, String> params = new HashMap<>();
                if (q >= 0) {
                    for (String pair : line.substring(q + 1).split(" ")[0].split("&")) {
                        String[] kv = pair.split("=", 2);
                        params.put(kv[0], kv.length < 2 ? "" : URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
                    }
                }
                boolean mine = state.equals(params.get("state"));
                byte[] body = (mine ? donePage : "").getBytes(StandardCharsets.UTF_8);
                var out = socket.getOutputStream();
                out.write(("HTTP/1.1 " + (mine ? "200 OK" : "404 Not Found")
                        + "\r\nContent-Type: text/plain; charset=utf-8\r\nConnection: close\r\nContent-Length: "
                        + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
                if (mine) {
                    return params;
                }
            } catch (SocketTimeoutException e) {
                LOG.trace("In attesa del browser");
            }
        }
        throw problem(SignInProblem.CANCELLED);
    }

    private static final String AWS_ROLE = "/latest/meta-data/iam/security-credentials";

    private char[] machineToken(ConnectionProfile profile, SignIn s) throws DatabaseException {
        require(s.tokenUrl());
        if (s.tokenUrl().contains(AWS_ROLE)) {
            return awsToken(profile, s);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(checked(s.tokenUrl(), true))
                .timeout(Duration.ofSeconds(20))
                // Le intestazioni che i servizi dei metadati pretendono contro le richieste rimbalzate.
                .header("Metadata", "true").header("Metadata-Flavor", "Google");
        // I servizi applicativi che pubblicano l'identità in due variabili: l'intestazione va solo a loro.
        String endpoint = System.getenv("IDENTITY_ENDPOINT");
        String header = System.getenv("IDENTITY_HEADER");
        if (endpoint != null && header != null && s.tokenUrl().startsWith(endpoint)) {
            request.header("X-IDENTITY-HEADER", header);
        }
        Reply reply = send(request.GET().build());
        if (!reply.ok()) {
            throw refused(reply.body());
        }
        return keep(profile, s, reply.body(), "", s.clientId());
    }

    /**
     * L'identità di una macchina AWS: le credenziali temporanee del ruolo, con il servizio dei metadati
     * a sessione, firmano il gettone del database. L'ambito è la regione.
     */
    private char[] awsToken(ConnectionProfile profile, SignIn s) throws DatabaseException {
        require(s.scope(), profile.host(), profile.user());
        URI url = checked(s.tokenUrl(), true);
        String session = text(HttpRequest.newBuilder(url.resolve("/latest/api/token"))
                .header("X-aws-ec2-metadata-token-ttl-seconds", "60")
                .PUT(HttpRequest.BodyPublishers.noBody()));
        String base = s.tokenUrl().endsWith("/") ? s.tokenUrl() : s.tokenUrl() + "/";
        String role = text(HttpRequest.newBuilder(URI.create(base)).header("X-aws-ec2-metadata-token", session))
                .lines().findFirst().orElse("");
        require(role);
        Reply reply = send(HttpRequest.newBuilder(checked(base + role.strip(), true))
                .timeout(Duration.ofSeconds(20)).header("X-aws-ec2-metadata-token", session).GET().build());
        JsonNode body = reply.body();
        AwsDatabaseToken.Keys keys = new AwsDatabaseToken.Keys(body.path("AccessKeyId").asText(),
                body.path("SecretAccessKey").asText(), body.path("Token").asText());
        if (!reply.ok() || keys.accessKey().isEmpty() || keys.secretKey().isEmpty()) {
            throw refused(body);
        }
        int port = profile.port() > 0 ? profile.port() : profile.driverId().startsWith("postgres") ? 5432 : 3306;
        String token = AwsDatabaseToken.of(profile.host(), port, profile.user(), s.scope(), keys, Instant.now());
        tokens.put(profile.id(), new Token(s, token.toCharArray(),
                new Status(role.strip(), Instant.now().plusSeconds(900))));
        return token.toCharArray();
    }

    /** Una risposta di testo del servizio dei metadati. */
    private String text(HttpRequest.Builder request) throws DatabaseException {
        HttpRequest built = request.timeout(Duration.ofSeconds(20)).build();
        try {
            HttpResponse<String> response = client().send(built, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw problem(SignInProblem.UNREACHABLE, built.uri().getHost());
            }
            return response.body().strip();
        } catch (IOException e) {
            throw problem(SignInProblem.UNREACHABLE, built.uri().getHost());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw problem(SignInProblem.CANCELLED);
        }
    }

    private synchronized HttpClient client() {
        if (http == null) {
            http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        }
        return http;
    }

    private char[] applicationToken(ConnectionProfile profile, SignIn s) throws DatabaseException {
        Reply reply = applicationReply(profile, s, s.scope());
        if (!reply.ok()) {
            throw refused(reply.body());
        }
        return keep(profile, s, reply.body(), "", s.clientId());
    }

    private char[] applicationToken(ConnectionProfile profile, SignIn s, String scope) throws DatabaseException {
        return access(applicationReply(profile, s, scope));
    }

    private Reply applicationReply(ConnectionProfile profile, SignIn s, String scope) throws DatabaseException {
        require(s.tokenUrl(), s.clientId());
        String secret = bound(CredentialKeys.signInSecret(profile.id()), s)
                .orElseThrow(() -> problem(SignInProblem.SECRET_MISSING));
        Map<String, String> form = form("grant_type", "client_credentials", "client_id", s.clientId());
        if (ClientCertificate.is(secret)) {
            form.put("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
            form.put("client_assertion", ClientCertificate.assertion(secret, s.clientId(), s.tokenUrl()));
        } else {
            form.put("client_secret", secret);
        }
        if (!scope.isEmpty()) {
            form.put("scope", scope);
        }
        return post(s, form);
    }

    private char[] keep(ConnectionProfile profile, SignIn s, JsonNode body, String oldRefresh, String fallback)
            throws DatabaseException {
        String access = body.path("access_token").asText();
        if (access.isEmpty()) {
            throw refused(body);
        }
        long in = body.path("expires_in").asLong(0);
        long on = body.path("expires_on").asLong(0);
        Instant expires = in > 0 ? Instant.now().plusSeconds(in)
                : on > 0 ? Instant.ofEpochSecond(on) : Instant.now().plusSeconds(3600);
        String account = account(body.path("id_token").asText())
                .or(() -> Optional.ofNullable(tokens.get(profile.id())).map(t -> t.status().account()))
                .or(() -> account(access)).orElse(fallback);
        tokens.put(profile.id(), new Token(s, access.toCharArray(), new Status(account, expires)));
        String refresh = body.path("refresh_token").asText(oldRefresh);
        if (s.kind() == SignIn.Kind.BROWSER && !refresh.isEmpty()) {
            try (Secret bound = Secret.of(binding(s) + "\n" + refresh)) {
                credentials.rememberSecret(CredentialKeys.signInToken(profile.id()), bound, true);
            } catch (CredentialException e) {
                LOG.warn("Gettone di rinnovo non salvato, resta in memoria: {}", e.getMessage());
            }
        }
        return access.toCharArray();
    }

    /** Il nome dell'account dentro un gettone JWT; serve solo a mostrarlo. */
    private static Optional<String> account(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            return Optional.empty();
        }
        try {
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            for (String name : new String[] {"preferred_username", "upn", "email", "appid", "sub"}) {
                String value = claims.path(name).asText();
                if (!value.isEmpty()) {
                    return Optional.of(value);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            LOG.debug("Gettone non leggibile come JWT");
        }
        return Optional.empty();
    }

    private record Reply(boolean ok, JsonNode body) {}

    private Reply post(SignIn s, Map<String, String> form) throws DatabaseException {
        return send(HttpRequest.newBuilder(checked(s.tokenUrl(), false)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(encode(form))).build());
    }

    private Reply send(HttpRequest request) throws DatabaseException {
        try {
            HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode() / 100 == 2, JSON.readTree(response.body()));
        } catch (IOException e) {
            // Il testo di un errore di lettura può ripetere la risposta: si dice solo l'host.
            throw problem(SignInProblem.UNREACHABLE, request.uri().getHost());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw problem(SignInProblem.CANCELLED);
        }
    }

    /** https, salvo questo computer e, per l'identità della macchina, il servizio dei metadati. */
    private static URI checked(String url, boolean metadata) throws DatabaseException {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw problem(SignInProblem.INSECURE_URL, url);
        }
        String host = uri.getHost() == null ? "" : uri.getHost();
        boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]")
                || metadata && (host.equals("169.254.169.254") || host.equals("metadata.google.internal"));
        if (host.isEmpty() || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) && local)) {
            throw problem(SignInProblem.INSECURE_URL, url);
        }
        return uri;
    }

    private static void require(String... values) throws DatabaseException {
        for (String v : values) {
            if (v.isEmpty()) {
                throw problem(SignInProblem.NOT_CONFIGURED);
            }
        }
    }

    private static DatabaseException refused(JsonNode body) {
        String error = body.path("error").asText();
        String description = body.path("error_description").asText();
        String all = (error + " " + description).toLowerCase(java.util.Locale.ROOT);
        if (all.contains("mfa") || all.contains("aadsts50076") || all.contains("aadsts50079")
                || all.contains("multi-factor")) {
            return problem(SignInProblem.SECOND_FACTOR);
        }
        if (error.equals("access_denied")) {
            return problem(SignInProblem.CANCELLED);
        }
        String shown = description.isEmpty() ? error : description;
        return problem(SignInProblem.REFUSED, shown.length() > 200 ? shown.substring(0, 200) : shown);
    }

    private static DatabaseException problem(SignInProblem code, String... args) {
        return new ExplainedDatabaseException(Explanation.of(code, (Object[]) args));
    }

    private static Map<String, String> form(String... pairs) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static String encode(Map<String, String> form) {
        return form.entrySet().stream().map(e -> e.getKey() + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
