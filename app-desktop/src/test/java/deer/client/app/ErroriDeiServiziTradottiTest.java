package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiConfig;
import deer.client.ai.AiException;
import deer.client.ai.AiProviders;
import deer.client.connections.ConnectionStore;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.AdminPolicy;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DriverSource;
import deer.client.drivers.DriverLibrary;
import deer.client.history.QueryHistory;
import deer.client.platform.CredentialException;
import deer.client.platform.ExplainedCredentialException;
import deer.client.platform.PlatformProblem;
import deer.client.updater.ManifestSignature;
import deer.client.updater.UpdateException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Gli errori di assistente, aggiornamenti, connessioni, driver, piattaforma e cronologia:
 * {@link Fx#message} li dice nella lingua dell'interfaccia e il messaggio dell'eccezione resta italiano.
 */
class ErroriDeiServiziTradottiTest {
    @TempDir
    Path dir;

    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    /** Il messaggio italiano dell'errore e quello mostrato nella lingua scelta. */
    private static List<String> said(String lang, org.junit.jupiter.api.function.Executable action) {
        I18n.init(lang);
        Throwable e = assertThrows(Throwable.class, action);
        return List.of(e.getMessage(), Fx.message(e));
    }

    @Test
    void assistente() {
        assertEquals(List.of("Nessun provider configurato", "No provider configured"),
                said("en", () -> AiProviders.create(AiConfig.none(), null)));
        assertEquals(List.of("L'indirizzo del servizio deve cominciare con http:// o https://",
                "Die Dienst-URL muss mit http:// oder https:// beginnen"),
                said("de", () -> AiConfig.checkBaseUrl("ftp://host", false)));
    }

    @Test
    void aggiornamenti() throws Exception {
        var key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();
        I18n.init("es");
        UpdateException e = assertThrows(UpdateException.class,
                () -> ManifestSignature.verify(new byte[] {1}, "!".getBytes(StandardCharsets.US_ASCII), key));
        assertEquals("La firma del manifiesto no está en base64: actualización rechazada", Fx.message(e));
        assertEquals("La firma del manifesto non è in base64: aggiornamento rifiutato", e.getMessage());
    }

    @Test
    void connessioniEProfiliDiRete() throws IOException {
        ConnectionStore store = new ConnectionStore(dir);
        ConnectionProfile clear = new ConnectionProfile("a", "vendite", "postgresql", "h", 5432, "d", "u",
                "jdbc:postgresql://h/d?password=segretissima", null, null, null, false, false, false, null);
        List<String> messages = said("en", () -> store.save(clear));
        assertTrue(messages.get(1).startsWith("Connection “vendite” has a password in the URL."), messages.get(1));
        assertFalse(messages.toString().contains("segretissima"));

        Files.writeString(dir.resolve("network-profiles.json"), "{\"format\": 99, \"profiles\": []}");
        assertEquals("network-profiles.json a été écrit par une version plus récente de Deer Client",
                said("fr", () -> new NetworkProfileStore(dir).load()).get(1));
    }

    @Test
    void driver() {
        try (DriverLibrary drivers = new DriverLibrary(dir)) {
            var source = new DriverSource.LocalJars(List.of(dir.resolve("manca.jar").toString()), "x.Driver");
            assertEquals("Die Treiberdatei existiert nicht: " + dir.resolve("manca.jar"),
                    said("de", () -> drivers.driver(source)).get(1));
        }
    }

    @Test
    void unTestoGiaTradottoRestaComE() {
        I18n.init("pt");
        assertEquals("testo già tradotto", Fx.message(new AiException("testo già tradotto")));
    }

    @Test
    void policyArchivioDelleCredenzialiECronologia() throws IOException {
        AdminPolicy policy = AdminPolicy.parse("{\"forbidExprot\": true}".getBytes(StandardCharsets.UTF_8), "p.json");
        I18n.init("en");
        assertEquals("p.json: unknown field “forbidExprot”", ExplanationTexts.text(policy.errors().getFirst()));
        assertEquals("p.json: campo sconosciuto «forbidExprot»", policy.errors().getFirst().message());

        CredentialException refused =
                new ExplainedCredentialException(Explanation.of(PlatformProblem.KEYCHAIN_REFUSED, "errore 1"));
        assertEquals("The keychain rejected the password: errore 1", Fx.message(refused));

        // La cartella dei dati non si crea: al suo posto c'è un file.
        Path file = Files.writeString(dir.resolve("occupato"), "x");
        SQLException e = assertThrows(SQLException.class, () -> new QueryHistory(file.resolve("dati")));
        I18n.init("it");
        HistoryProblem problem = HistoryProblem.of(e);
        I18n.init("es");
        assertTrue(problem.text().contains("No se puede crear " + file.resolve("dati")), problem.text());
        assertTrue(problem.cause().startsWith("Impossibile creare "), problem.cause());
    }
}
