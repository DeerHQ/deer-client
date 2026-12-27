package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.junit.jupiter.api.Test;

/** L'anteprima delle finestre che cambiano il database: ciò che si legge è ciò che si esegue. */
class ShownValueTest {

    /** Come «Crea indice»: le colonne scelte e il nome proposto li tiene un ascoltatore delle caselle. */
    @Test
    void lAnteprimaMostraLeColonneAppenaSpuntate() {
        List<String> chosen = new ArrayList<>();
        SimpleStringProperty name = new SimpleStringProperty("");
        SimpleBooleanProperty city = new SimpleBooleanProperty();
        SimpleBooleanProperty credit = new SimpleBooleanProperty();
        follow(city, "citta", chosen, name);
        follow(credit, "credito", chosen, name);
        Supplier<String> sql = () -> chosen.isEmpty() ? "" : name.get() + " (" + String.join(", ", chosen) + ")";
        List<String> preview = new ArrayList<>();
        ShownValue<String> shown = new ShownValue<>(sql, List.of(name, city, credit), preview::add);

        city.set(true);
        assertEquals("t_citta (citta)", preview.getLast());
        credit.set(true);
        assertEquals("t_citta_credito (citta, credito)", preview.getLast());
        city.set(false);
        assertEquals("t_credito (credito)", preview.getLast());
        // Con un nome scritto a mano cambia solo la casella: niente altro avvisa l'anteprima.
        name.set("mio");
        city.set(true);
        assertEquals("mio (credito, citta)", preview.getLast());
        assertEquals(sql.get(), shown.get());
    }

    private static void follow(SimpleBooleanProperty box, String column, List<String> chosen,
            SimpleStringProperty name) {
        box.addListener((o, a, on) -> {
            if (on) {
                chosen.add(column);
            } else {
                chosen.remove(column);
            }
            if (!name.get().equals("mio")) {
                name.set(chosen.isEmpty() ? "" : "t_" + String.join("_", chosen));
            }
        });
    }

    @Test
    void siEsegueCioCheSiVedeAncheSeIlModuloCambiaSenzaAvvisare() {
        String[] value = {"uno"};
        SimpleStringProperty dependency = new SimpleStringProperty("");
        List<String> preview = new ArrayList<>();
        ShownValue<String> shown = new ShownValue<>(() -> value[0], List.of(dependency), preview::add);
        value[0] = "due";
        assertEquals("uno", shown.get());
        assertEquals("uno", preview.getLast());
        dependency.set("x");
        assertEquals("due", shown.get());
        assertEquals("due", preview.getLast());
    }

    @Test
    void seguePureUnaLista() {
        ObservableList<String> rows = FXCollections.observableArrayList("a");
        List<String> preview = new ArrayList<>();
        new ShownValue<>(() -> String.join(",", rows), List.of(rows), preview::add);
        rows.add("b");
        assertEquals("a,b", preview.getLast());
    }
}
