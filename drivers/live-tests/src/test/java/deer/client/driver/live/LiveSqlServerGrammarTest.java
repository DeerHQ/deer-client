package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.SyntaxProblem;
import deer.client.engine.DatabaseSession;
import deer.client.engine.SyntaxCheck;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Le raccolte dell'analizzatore T-SQL a confronto con il server, con
 * {@code SET PARSEONLY ON}: i validi li deve accettare, e degli sbagliati deve
 * indicare la stessa riga. Non si esegue nulla.
 */
@Tag(LiveEngine.TAG)
class LiveSqlServerGrammarTest {
    private static final Path CORPUS = Path.of("../../sql-parser/src/test/resources/deer/client/sql/tsql");

    @Test
    void ilServerAccettaIValidiERifiutaGliSbagliatiSullaStessaRiga() throws IOException, Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "solo SQL Server ha PARSEONLY");
        List<String> failed = new ArrayList<>();
        try (DatabaseSession s = engine.open()) {
            for (String script : read("validi.sql").split("(?m)^====\\R")) {
                // I segnaposto sono del client: al server non arrivano mai.
                // E gli interruttori della sola analisi il controllo li rifiuta di proposito.
                if (script.contains("${") || script.matches("(?s).*\\b(PARSEONLY|NOEXEC|FMTONLY)\\b.*")) {
                    continue;
                }
                List<SyntaxProblem> problems = SyntaxCheck.run(s, script).join();
                if (!problems.isEmpty()) {
                    failed.add("valido rifiutato: " + script.strip() + " -> " + problems);
                }
            }
            for (String part : read("sbagliati.sql").split("(?m)^==== ")) {
                if (part.isBlank()) {
                    continue;
                }
                int cut = part.indexOf('\n');
                int line = Integer.parseInt(part.substring(0, cut).strip());
                String script = part.substring(cut + 1);
                List<Integer> server = SyntaxCheck.run(s, script).join().stream().map(SyntaxProblem::line).toList();
                if (!server.contains(line)) {
                    failed.add("attesa riga " + line + ", il server " + server + ": " + script.strip());
                }
            }
        }
        assertEquals("", String.join("\n", failed));
    }

    private static String read(String name) throws IOException {
        return Files.readString(CORPUS.resolve(name), StandardCharsets.UTF_8);
    }
}
