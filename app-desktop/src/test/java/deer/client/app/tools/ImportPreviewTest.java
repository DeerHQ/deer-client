package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.backup.DataPump;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImportPreviewTest {
    @Test
    void separaCreateSovrascritteESaltate() throws Exception {
        var request = new DataPump.Import(DataPump.Scope.SCHEMAS, "", List.of("hr"), DataPump.Content.ALL, "D", "f.dmp",
                "hr", "prova", "", "", DataPump.TableAction.REPLACE, "J");
        ImportPreview out = ImportPreview.of(request, List.of("HR.A", "HR.B", "ALTRO.C"), owner -> List.of("A"));
        assertEquals(List.of("PROVA.A"), out.overwritten());
        assertEquals(List.of("PROVA.B"), out.created());
        assertEquals(List.of(), out.skipped());
    }
}
