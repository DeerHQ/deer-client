package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import org.junit.jupiter.api.Test;

class JoinedTabsTest {
    @Test
    void leModificheVannoAlGruppoGiustoEGliAvvisiSeguonoLePosizioni() {
        ObservableList<String> first = FXCollections.observableArrayList("a", "b");
        ObservableList<String> second = FXCollections.observableArrayList("c");
        JoinedTabs<String> joined = new JoinedTabs<>(first, second, () -> first);
        List<String> mirror = new ArrayList<>(joined);
        joined.addListener((ListChangeListener<String>) change -> {
            while (change.next()) {
                List<String> range = mirror.subList(change.getFrom(),
                        change.getFrom() + (change.wasPermutated() ? change.getTo() - change.getFrom()
                                : change.getRemovedSize()));
                range.clear();
                mirror.addAll(change.getFrom(), change.getList().subList(change.getFrom(), change.getTo()));
            }
        });
        joined.add("d");
        assertEquals(List.of("a", "b", "d"), first);
        joined.set(3, "e");
        assertEquals(List.of("e"), second);
        second.add("f");
        joined.removeIf("a"::equals);
        FXCollections.reverse(second);
        assertEquals(List.of("b", "d", "f", "e"), joined);
        assertEquals(joined, mirror);
    }
}
