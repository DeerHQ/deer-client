package deer.client.app.shell;

import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Rectangle;

/**
 * Le sezioni delle preferenze: l'elenco a sinistra, la pagina scelta a
 * destra. Le pagine stanno tutte nella scena e si vede solo quella scelta: la
 * ricerca e i nomi per i lettori di schermo le raggiungono anche da chiuse.
 */
public final class PreferencesSections extends HBox {
    /** Una sezione: il titolo nell'elenco, la sua icona e la pagina. */
    public record Section(String title, Icon icon, Node content) {}

    private final List<Section> all;
    private final ListView<Section> list = new ListView<>();
    private final StackPane pages = new StackPane();

    /**
     * @param name il nome dell'elenco per i lettori di schermo
     * @param sections le sezioni, nell'ordine dell'elenco; si apre la prima
     */
    public PreferencesSections(String name, List<Section> sections) {
        all = List.copyOf(sections);
        list.getStyleClass().add("prefs-sections");
        A11y.name(list, name);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(Section section, boolean empty) {
                super.updateItem(section, empty);
                boolean none = empty || section == null;
                setText(none ? null : section.title());
                setGraphic(none ? null : Icons.get(section.icon()));
            }
        });
        for (Section s : all) {
            s.content().setVisible(false);
            pages.getChildren().add(s.content());
        }
        pages.getStyleClass().add("prefs-pages");
        // Come in un pannello a schede: la pagina parte dall'alto, non allarga la finestra e non ne esce.
        pages.setAlignment(Pos.TOP_LEFT);
        pages.setMinSize(0, 0);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(pages.widthProperty());
        clip.heightProperty().bind(pages.heightProperty());
        pages.setClip(clip);
        HBox.setHgrow(pages, Priority.ALWAYS);
        // Un Ctrl+clic toglie la scelta dall'elenco: la pagina resta quella di prima.
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null) {
                all.forEach(s -> s.content().setVisible(s == b));
            }
        });
        list.getItems().setAll(all);
        list.getSelectionModel().select(0);
        getChildren().addAll(list, pages);
    }

    /** Tutte le sezioni, anche quelle che la ricerca ha tolto dall'elenco. */
    public List<Section> all() {
        return all;
    }

    /** Le sezioni nell'elenco. */
    public List<Section> listed() {
        return List.copyOf(list.getItems());
    }

    /** La sezione scelta, o {@code null}. */
    public Section selected() {
        return list.getSelectionModel().getSelectedItem();
    }

    /** Apre questa sezione, se è nell'elenco. */
    public void select(Section section) {
        list.getSelectionModel().select(section);
    }

    /** Lascia nell'elenco queste sezioni; resta aperta quella scelta, o la prima. */
    void keepOnly(List<Section> keep) {
        Section selected = selected();
        if (!keep.equals(list.getItems())) {
            list.getItems().setAll(keep);
        }
        if (keep.isEmpty()) {
            all.forEach(s -> s.content().setVisible(false));
        } else {
            list.getSelectionModel().select(selected != null && keep.contains(selected) ? selected : keep.getFirst());
        }
    }
}
