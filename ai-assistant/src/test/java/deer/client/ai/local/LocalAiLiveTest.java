package deer.client.ai.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.ai.AiConfig;
import deer.client.ai.AiProvider;
import deer.client.ai.AiProviders;
import deer.client.ai.PromptBuilder;
import deer.client.ai.ProviderPreset;
import deer.client.ai.SchemaContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il modello vero con un {@code llama-server} vero, dall'assistente: parte solo
 * se {@code DEER_CLIENT_LLAMA_SERVER} indica il server e
 * {@code DEER_CLIENT_TEST_GGUF} il file deer-ai-sql-1.gguf.
 */
class LocalAiLiveTest {
    @TempDir
    Path dir;

    @Test
    void ilModelloSulComputerScriveLaQueryDallAssistente() throws Exception {
        String gguf = System.getenv("DEER_CLIENT_TEST_GGUF");
        assumeTrue(gguf != null && LocalAi.configuredServer().isPresent(), "serve un llama-server e il modello");
        Path models = Files.createDirectories(dir.resolve("models"));
        Files.createSymbolicLink(models.resolve(LocalModel.DEER_AI_SQL_1.fileName()), Path.of(gguf));
        Files.writeString(models.resolve(LocalModel.DEER_AI_SQL_1.fileName() + ".ready"),
                LocalModel.DEER_AI_SQL_1.sha256());
        LocalAi.configure(dir);
        try {
            LocalAi local = LocalAi.shared().orElseThrow();
            assertTrue(local.status().ready());
            AiProvider provider = AiProviders.create(AiConfig.of(ProviderPreset.DEER_AI, "", ""), null);
            SchemaContext.Table clienti = new SchemaContext.Table("public", "clienti", false, List.of(
                    new SchemaContext.Column("id", "integer", false),
                    new SchemaContext.Column("nome", "varchar(80)", false),
                    new SchemaContext.Column("citta", "varchar(60)", true)), List.of("id"), List.of());
            String reply = provider.send(new PromptBuilder("Italian").generate(
                    new SchemaContext("PostgreSQL", List.of(clienti), Map.of(), false),
                    "Quanti clienti ci sono per ogni città?")).get(2, TimeUnit.MINUTES);
            String sql = reply.toLowerCase(java.util.Locale.ROOT);
            assertTrue(sql.contains("```sql"), reply);
            assertTrue(sql.contains("count(") && sql.contains("group by") && sql.contains("citta"), reply);
            assertTrue(local.status().running());
            // Una seconda richiesta usa lo stesso server.
            String fix = provider.send(new PromptBuilder("Italian").fixError(
                    new SchemaContext("PostgreSQL", List.of(clienti), Map.of(), false),
                    "SELEC nome FROM clienti", "ERROR: syntax error at or near \"SELEC\"")).get(2, TimeUnit.MINUTES);
            assertTrue(fix.toLowerCase(java.util.Locale.ROOT).contains("select nome"), fix);
            System.out.println("[deer-ai-sql-1] generate:\n" + reply + "\n[deer-ai-sql-1] fix:\n" + fix);
            local.stop();
            assertEquals(false, local.status().running());
        } finally {
            LocalAi.shared().ifPresent(LocalAi::close);
        }
    }
}
