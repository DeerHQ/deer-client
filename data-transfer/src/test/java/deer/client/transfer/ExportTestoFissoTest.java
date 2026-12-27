package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExportTestoFissoTest {

    @Test
    void leColonneSonoLargheQuantoIlValorePiuLungoEINumeriVannoADestra() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.TXT, bytes, ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
                    new ColumnInfo("nome", "VARCHAR", Types.VARCHAR),
                    new ColumnInfo("nota", "VARCHAR", Types.VARCHAR)));
            w.row(Arrays.asList(1, "Ada", "a capo\nqui"));
            w.row(Arrays.asList(1234, "Beatrice", null));
            w.end();
        }
        String text = bytes.toString(StandardCharsets.UTF_8);
        assertEquals("""
                  id  nome      nota
                ----  --------  ----------
                   1  Ada       a capo qui
                1234  Beatrice  \n""", text);
        assertTrue(ExportFormat.TXT.fileName("x").endsWith(".txt"));
    }

    @Test
    void senzaIntestazioneRestanoSoloLeRighe() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.TXT, bytes, ExportOptions.defaults().withHeader(false))) {
            w.start(List.of(new ColumnInfo("a", "VARCHAR", Types.VARCHAR), new ColumnInfo("b", "VARCHAR",
                    Types.VARCHAR)));
            w.row(Arrays.asList("x", "😀😀"));
            w.row(Arrays.asList("lungo", "y"));
            w.end();
        }
        assertEquals("x      😀😀\nlungo  y\n", bytes.toString(StandardCharsets.UTF_8));
    }

    @Test
    void ilCampioneComuneSiEsportaSenzaErrori() throws IOException {
        String text = Samples.export(ExportFormat.TXT, ExportOptions.defaults());
        assertEquals(4, text.split("\n").length, "intestazione, trattini e due righe: gli a capo dei valori spariscono");
    }
}
