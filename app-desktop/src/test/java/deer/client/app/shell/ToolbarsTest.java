package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ToolbarsTest {
    private static final Set<String> KNOWN = Set.of("menu.newConnection", "menu.save", "menu.open", "menu.tour");

    @Test
    void senzaSceltaLaBarraEQuellaDiSempre() {
        assertEquals(Toolbars.DEFAULT, Toolbars.effective(null, KNOWN));
    }

    @Test
    void comandiSconosciutiDoppioniESeparatoriRipetutiSiTolgono() {
        List<String> chosen = Arrays.asList("menu.save", "menu.inesistente", Toolbars.SEPARATOR, Toolbars.SEPARATOR,
                "menu.save", null, Toolbars.SPACER, "menu.open", Toolbars.SPACER, Toolbars.THEME);
        assertEquals(List.of("menu.save", Toolbars.SEPARATOR, Toolbars.SPACER, "menu.open", Toolbars.THEME),
                Toolbars.effective(chosen, KNOWN));
    }

    @Test
    void ogniComandoHaUnIcona() {
        for (String id : List.of("menu.newConnection", "menu.tour", "qualcosa.di.nuovo")) {
            assertEquals(true, Toolbars.icon(id) != null, id);
        }
    }
}
