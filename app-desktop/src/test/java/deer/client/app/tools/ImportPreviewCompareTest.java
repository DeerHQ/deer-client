package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ImportPreviewCompareTest {
    @Test
    void distingueNuovoEsistenteEIdentico() {
        Function<String, String> name = s -> s.split(":")[0];
        Function<String, String> content = s -> s.split(":")[1];
        var out = ImportPreviewDialog.compare(List.of("a:1", "b:2"), List.of("A:1", "b:3", "c:4"), name, content);
        assertEquals(List.of(ImportPreviewDialog.State.SAME, ImportPreviewDialog.State.EXISTS,
                ImportPreviewDialog.State.NEW), out.stream().map(ImportPreviewDialog.Item::state).toList());
    }
}
