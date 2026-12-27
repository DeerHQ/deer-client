package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import org.junit.jupiter.api.Test;

/** Le celle del progettista: il testo scritto si conferma, Esc lo scarta. */
class CellDraftTest {
    @Test
    void laConfermaScriveUnaVoltaSolaEIlTestoScartatoNonSiScrive() {
        StringProperty name = new SimpleStringProperty("citta");
        List<String> seen = new ArrayList<>();
        name.addListener((o, a, b) -> seen.add(b));
        CellDraft draft = new CellDraft();

        draft.begin(name);
        draft.confirm("comune");
        draft.confirm("comune");
        draft.begin(name);
        draft.discard();
        draft.confirm("provincia");

        assertEquals("comune", name.get());
        assertEquals(List.of("comune"), seen);
    }
}
