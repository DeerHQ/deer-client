package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Il formato di {@code --export} viene dall'estensione: una sconosciuta non diventa un CSV di nascosto. */
class FormatoExportTest {
    private static CliArgs.Command export(String file) throws CliArgs.UsageException {
        return CliArgs.parse(List.of("run", "--connection", "Due", "--script", "q.sql", "--export", file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dati.pdf", "dati.ignoto", "uscita/dati.csv.bak", "dati."})
    void unEstensioneSconosciutaEUnArgomentoSbagliato(String file) {
        var e = assertThrows(CliArgs.UsageException.class, () -> export(file));
        assertTrue(e.getMessage().contains(Path.of(file).getFileName().toString()), e.getMessage());
        assertTrue(e.getMessage().contains("csv, tsv, json, jsonl, xlsx, sql, md, html, xml, txt"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dati.csv", "DATI.XLSX", "dati.2026.jsonl", "uscita.d/dati", ".dati", "dati"})
    void iFormatiConosciutiEIFileSenzaEstensioneRestano(String file) throws Exception {
        assertEquals(Optional.of(Path.of(file)), ((CliArgs.RunScript) export(file)).export());
    }
}
