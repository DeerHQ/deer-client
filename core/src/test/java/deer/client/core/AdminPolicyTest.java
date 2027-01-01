package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdminPolicyTest {

    private static AdminPolicy parse(String json) {
        return AdminPolicy.parse(json.getBytes(StandardCharsets.UTF_8), "policy.json");
    }

    private static boolean allOn(AdminPolicy p) {
        return p.readOnlyAll() && p.forbidExport() && p.forbidAiAssistant() && p.forbidPlugins()
                && p.forceConfirmations();
    }

    @Test
    void senzaFileNonCeNessunaRestrizione(@TempDir Path dir) {
        AdminPolicy p = AdminPolicy.load(List.of(dir.resolve("a/policy.json"), dir.resolve("policy.json")));
        assertSame(AdminPolicy.NONE, p);
        assertFalse(p.restricts());
        ConnectionProfile c = ConnectionProfile.create("x", "d");
        assertSame(c, p.apply(c));
    }

    @Test
    void laDurataMassimaNonSiSupera() {
        AdminPolicy p = parse("{\"maxStatementSeconds\": 60}");
        assertTrue(p.restricts());
        ConnectionProfile c = ConnectionProfile.create("x", "d");
        for (int wanted : new int[] {0, ConnectionOptions.NO_STATEMENT_TIMEOUT, 61, 60}) {
            ConnectionProfile asked = c.withOptions(c.options().withStatementTimeout(wanted));
            assertEquals(60, p.apply(asked).options().statementTimeoutSeconds(), "chiesti " + wanted);
        }
        assertEquals(5, p.apply(c.withOptions(c.options().withStatementTimeout(5))).options()
                .statementTimeoutSeconds());
        assertEquals(30, p.union(parse("{\"maxStatementSeconds\": 30}")).maxStatementSeconds());
        assertEquals(60, p.union(parse("{\"forbidExport\": true}")).maxStatementSeconds());
        assertTrue(allOn(parse("{\"maxStatementSeconds\": 0}")));
        assertTrue(allOn(parse("{\"maxStatementSeconds\": \"60\"}")));
    }

    @Test
    void ogniCampoAccendeLaSuaRestrizione() {
        assertTrue(parse("{\"forbidExport\": true}").forbidExport());
        assertTrue(parse("{\"forbidAiAssistant\": true}").forbidAiAssistant());
        assertTrue(parse("{\"forbidPlugins\": true}").forbidPlugins());
        assertTrue(parse("{\"forceConfirmations\": true}").forceConfirmations());
        assertTrue(parse("{\"readOnly\": true}").readOnlyAll());
        AdminPolicy envs = parse("{\"format\": 1, \"readOnly\": [\"PROD\", \"uat\"]}");
        assertEquals(Set.of(Environment.PROD, Environment.UAT), envs.readOnlyEnvironments());
        assertFalse(envs.readOnlyAll());
        assertFalse(envs.forbidExport());
        assertTrue(envs.errors().isEmpty());
        AdminPolicy off = parse("{\"forbidExport\": false, \"readOnly\": false}");
        assertFalse(off.restricts());
    }

    @Test
    void laSolaLetturaPerAmbienteValeSoloPerQuegliAmbienti() {
        AdminPolicy p = parse("{\"readOnly\": [\"PROD\"]}");
        ConnectionProfile prod = new ConnectionProfile("prod-1", "p", "d", "", 0, "", "", "", null, Environment.PROD, "", false, true,
                false);
        ConnectionProfile dev = ConnectionProfile.create("d", "d");
        ConnectionProfile applied = p.apply(prod);
        assertTrue(applied.readOnly());
        assertFalse(prod.readOnly());
        assertEquals(prod.withReadOnly(true), applied);
        assertSame(dev, p.apply(dev));
        assertTrue(parse("{\"readOnly\": true}").apply(dev).readOnly());
    }

    @Test
    void dueFileDannoLUnioneDelleRestrizioni(@TempDir Path dir) throws Exception {
        Path app = dir.resolve("app/policy.json");
        Path cfg = dir.resolve("cfg/policy.json");
        Files.createDirectories(app.getParent());
        Files.createDirectories(cfg.getParent());
        Files.writeString(app, "{\"forbidExport\": true, \"readOnly\": [\"PROD\"]}");
        Files.writeString(cfg, "{\"forbidPlugins\": true, \"readOnly\": [\"UAT\"]}");
        AdminPolicy p = AdminPolicy.load(List.of(app, cfg));
        assertTrue(p.forbidExport());
        assertTrue(p.forbidPlugins());
        assertFalse(p.forbidAiAssistant());
        assertEquals(Set.of(Environment.PROD, Environment.UAT), p.readOnlyEnvironments());
        assertEquals(2, p.sources().size());
        assertTrue(p.errors().isEmpty());
    }

    @Test
    void unFileMalformatoAccendeTutteLeRestrizioni(@TempDir Path dir) throws Exception {
        for (String bad : List.of("{ non json", "[]", "\"x\"", "{\"forbidExprot\": true}",
                "{\"forbidExport\": \"si\"}", "{\"readOnly\": [\"PRODUZIONE\"]}", "{\"readOnly\": 3}",
                "{\"format\": 2}", "")) {
            AdminPolicy p = parse(bad);
            assertTrue(allOn(p), bad);
            assertEquals(1, p.errors().size(), bad);
            assertTrue(p.readOnly(Environment.DEV), bad);
        }
        Path f = dir.resolve("policy.json");
        Files.writeString(f, "{ rotto");
        AdminPolicy merged = AdminPolicy.load(List.of(f, dir.resolve("assente.json")));
        assertTrue(allOn(merged));
        assertTrue(merged.errors().getFirst().message().contains(f.toString()));
    }

    @Test
    void unFileIlleggibileAccendeTutteLeRestrizioni(@TempDir Path dir) throws Exception {
        Path folder = dir.resolve("policy.json");
        Files.createDirectories(folder);
        AdminPolicy p = AdminPolicy.read(folder);
        assertTrue(allOn(p));
        assertFalse(p.errors().isEmpty());
    }

    @Test
    void lePosizioniSonoAccantoAllApplicazioneEPoiNellaConfigurazione() {
        Path launcher = Path.of("/opt/deer-client/bin/deer-client").toAbsolutePath();
        Path config = Path.of("/cfg").toAbsolutePath();
        List<Path> where = AdminPolicy.locations(Optional.of(launcher), config);
        assertEquals(List.of(launcher.getParent().resolve("policy.json"),
                launcher.getParent().getParent().resolve("policy.json"),
                launcher.getParent().getParent().getParent().resolve("policy.json"),
                config.resolve("policy.json")), where);
        assertEquals(List.of(config.resolve("policy.json")), AdminPolicy.locations(Optional.empty(), config));
    }
}
