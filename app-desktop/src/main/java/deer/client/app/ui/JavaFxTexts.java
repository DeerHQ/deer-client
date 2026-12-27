package deer.client.app.ui;

import deer.client.app.I18n;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.skin.ColorPickerSkin;
import javafx.scene.layout.Region;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

/**
 * I testi che JavaFX mette da sé (i bottoni standard delle finestre di dialogo,
 * «Mostra dettagli», il menu del tasto destro nei campi di testo, i colori, il
 * segnaposto di una tabella vuota) nella lingua scelta nelle preferenze.
 *
 * <p>JavaFX li prende da {@link Locale#getDefault()}, cioè dalla lingua di
 * sistema; {@code Locale.Category.DISPLAY} non lo guarda. Cambiare il
 * predefinito cambierebbe anche ordinamento, maiuscole e ciò che i driver JDBC
 * dicono al server (Oracle ne ricava {@code NLS_LANGUAGE}). Quindi il
 * predefinito resta del sistema e i testi si riscrivono quando una finestra si
 * apre (i menu e i suggerimenti sono finestre anche loro), con le traduzioni di
 * JavaFX stesso. Un testo messo dall'app non si tocca. Anche le scorciatoie
 * accanto alle voci dei menu le scrive JavaFX, con i nomi inglesi: diventano
 * quelle di {@link KeyText}.
 *
 * <p>Il segnaposto di una tabella e il nome sul selettore di colore stanno
 * dentro la finestra, non ne aprono una: chi crea il controllo lo passa a
 * {@link #placeholder} o {@link #colorPicker}. Cercarli visitando i nodi di
 * ogni finestra costerebbe a ogni griglia dei risultati.
 */
public final class JavaFxTexts {
    private static final String BUNDLE = "com/sun/javafx/scene/control/skin/resources/controls";
    private static boolean installed;

    private JavaFxTexts() {}

    /** Da qui in poi vale per ogni finestra. Va chiamato sul thread dell'interfaccia. */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        for (Window window : List.copyOf(Window.getWindows())) {
            translate(window);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window window : change.getAddedSubList()) {
                    translate(window);
                }
            }
        });
    }

    /**
     * Per una tabella senza un segnaposto suo: «Nessuna colonna» o «Nessun contenuto», come farebbe
     * JavaFX, ma nella lingua scelta. Ogni {@link TableView} dell'app ha questo o un testo proprio.
     */
    public static <T extends TableView<?>> T placeholder(T table) {
        table.setPlaceholder(Rewrite.placeholder(table.getVisibleLeafColumns()));
        return table;
    }

    /** Come {@link #placeholder(TableView)}, per una tabella ad albero. */
    public static <T extends TreeTableView<?>> T placeholder(T table) {
        table.setPlaceholder(Rewrite.placeholder(table.getVisibleLeafColumns()));
        return table;
    }

    /** Il nome del colore scritto sul selettore chiuso nella lingua scelta, anche quando il colore cambia. */
    public static ColorPicker colorPicker(ColorPicker picker) {
        picker.skinProperty().addListener((o, a, b) -> Rewrite.colorName(picker));
        Rewrite.colorName(picker);
        return picker;
    }

    /**
     * Solo lo smistamento: {@link Rewrite}, e le classi dei controlli che usa, si caricano alla
     * prima finestra che ne ha bisogno e non prima di quella principale.
     */
    private static void translate(Window window) {
        Scene scene = window.getScene();
        if (scene == null || scene.getRoot() == null) {
            return;
        }
        Parent root = scene.getRoot();
        // La classe di stile e non instanceof, che caricherebbe DialogPane già per la finestra principale.
        if (window instanceof PopupWindow || root.getStyleClass().contains("dialog-pane")
                || root.getStyleClass().contains("custom-color-dialog")) {
            Rewrite.window(window, root);
        }
    }

    /** La riscrittura dei testi. */
    private static final class Rewrite {
        static void window(Window window, Parent root) {
            if (window instanceof ContextMenu menu) {
                menu(menu);
            } else if (window instanceof Tooltip tooltip) {
                colorTooltip(tooltip);
            } else if (root instanceof DialogPane pane) {
                dialog(pane);
            } else if (root.getStyleClass().contains("custom-color-dialog")) {
                colorTexts(root);
            } else if (root.lookup(".color-palette-region") instanceof Parent palette) {
                colorTexts(palette);
            }
        }

        /**
         * Il menu del tasto destro che JavaFX dà ai campi di testo (un menu dell'app non è suo), e
         * «Rimuovi colore» sui colori personalizzati della tavolozza.
         */
        private static void menu(ContextMenu menu) {
            accelerators(menu);
            Node owner = menu.getOwnerNode();
            if (owner instanceof TextInputControl field && field.getContextMenu() != menu) {
                List<String> keys = keys("TextInputControl.menu.");
                if (menu.getProperties().putIfAbsent(JavaFxTexts.class, Boolean.TRUE) == null) {
                    // Su uno schermo tattile JavaFX cambia le voci a menu aperto.
                    menu.getItems().addListener((ListChangeListener<MenuItem>) change -> items(menu, keys));
                }
                items(menu, keys);
            } else if (owner != null && owner.getStyleClass().contains("color-square")) {
                items(menu, List.of("ColorPicker.removeColor"));
            }
        }

        /** Le scorciatoie accanto alle voci, dove JavaFX scrive {@code getDisplayText()}. */
        private static void accelerators(ContextMenu menu) {
            Map<String, String> names = new HashMap<>();
            for (MenuItem item : menu.getItems()) {
                if (item.getAccelerator() != null) {
                    names.put(item.getAccelerator().getDisplayText(), KeyText.of(item.getAccelerator()));
                }
            }
            if (names.isEmpty()) {
                return;
            }
            Parent root = menu.getScene().getRoot();
            root.applyCss();
            for (Node node : root.lookupAll(".accelerator-text")) {
                if (node instanceof Label label && names.containsKey(label.getText())) {
                    label.setText(names.get(label.getText()));
                }
            }
        }

        private static void items(ContextMenu menu, List<String> keys) {
            for (MenuItem item : menu.getItems()) {
                String text = item.getText() == null || item.textProperty().isBound()
                        ? null : translated(item.getText(), keys);
                if (text != null) {
                    item.setText(text);
                }
            }
        }

        /**
         * Il suggerimento di un colore della tavolozza è «nome #RRGGBB (css: …)»: si cambia il nome.
         * Un colore personalizzato ha solo il codice.
         */
        private static void colorTooltip(Tooltip tooltip) {
            String text = tooltip.getText();
            int hex = text == null ? -1 : text.indexOf(" #");
            if (hex > 0 && !tooltip.textProperty().isBound()) {
                String name = translated(text.substring(0, hex), keys("ColorPicker.colorName."));
                if (name != null) {
                    tooltip.setText(name + text.substring(hex));
                }
            }
        }

        static void colorName(ColorPicker picker) {
            // La skin crea l'etichetta subito ma la mette tra i figli solo alla prima misura.
            if (picker.getSkin() instanceof ColorPickerSkin skin && skin.getDisplayNode() instanceof Labeled label
                    && label.getProperties().putIfAbsent(JavaFxTexts.class, Boolean.TRUE) == null) {
                // Per misurarsi JavaFX scrive sull'etichetta tutti i nomi, uno dopo l'altro: le
                // corrispondenze si calcolano una volta sola.
                ResourceBundle chosen = chosen();
                ResourceBundle system = system();
                Map<String, String> names = new HashMap<>();
                for (String key : keys("ColorPicker.colorName.")) {
                    if (!system.getString(key).equals(chosen.getString(key))) {
                        names.put(system.getString(key), chosen.getString(key));
                    }
                }
                Runnable replace = () -> {
                    String name = names.get(label.getText());
                    if (name != null) {
                        label.setText(name);
                    }
                };
                label.textProperty().addListener(o -> replace.run());
                replace.run();
            }
        }

        static Label placeholder(ObservableList<?> columns) {
            ResourceBundle chosen = chosen();
            Label label = new Label();
            label.textProperty().bind(Bindings.when(Bindings.isEmpty(columns))
                    .then(chosen.getString("TableView.noColumns"))
                    .otherwise(chosen.getString("TableView.noContent")));
            return label;
        }

        private static void dialog(DialogPane pane) {
            if (pane.getProperties().putIfAbsent(JavaFxTexts.class, Boolean.TRUE) == null) {
                // Bottoni aggiunti o cambiati a finestra aperta.
                pane.getButtonTypes().addListener((ListChangeListener<ButtonType>) change -> buttons(pane));
            }
            buttons(pane);
            // «Mostra dettagli» cambia testo ogni volta che si apre o si chiude.
            for (Node child : pane.getChildrenUnmodifiable()) {
                if (child instanceof ButtonBar bar) {
                    for (Node node : bar.getButtons()) {
                        if (node instanceof Hyperlink link) {
                            follow(link, List.of("Dialog.detail.button.more", "Dialog.detail.button.less"));
                        }
                    }
                }
            }
        }

        private static void buttons(DialogPane pane) {
            boolean changed = false;
            for (ButtonType type : pane.getButtonTypes()) {
                String key = key(type);
                // Solo il testo di JavaFX: se l'app ne ha messo uno suo, resta.
                if (key != null && pane.lookupButton(type) instanceof Labeled button
                        && !button.textProperty().isBound() && button.getText().equals(type.getText())) {
                    String text = chosen().getString(key);
                    changed |= !text.equals(button.getText());
                    button.setText(text);
                }
            }
            if (changed) {
                for (Node child : pane.getChildrenUnmodifiable()) {
                    if (child instanceof ButtonBar bar && bar.getSkin() != null) {
                        measureAgain(bar);
                    }
                }
            }
        }

        /**
         * Una barra già misurata ha fissato la larghezza dei bottoni sui testi di prima, e un testo più
         * lungo resterebbe tagliato: si toglie, e si fa rimisurare cambiando per un attimo la minima.
         */
        private static void measureAgain(ButtonBar bar) {
            for (Node node : bar.getButtons()) {
                if (node instanceof Region button && ButtonBar.isButtonUniformSize(node)) {
                    button.setPrefWidth(Region.USE_COMPUTED_SIZE);
                    // Un bottone appena aggiunto non ha ancora la skin: senza, la sua larghezza è zero.
                    button.applyCss();
                }
            }
            double min = bar.getButtonMinWidth();
            bar.setButtonMinWidth(min + 1);
            bar.setButtonMinWidth(min);
        }

        /** La chiave del testo di un bottone standard, o {@code null} per un {@link ButtonType} dell'app. */
        private static String key(ButtonType type) {
            if (type == ButtonType.OK) {
                return "Dialog.ok.button";
            } else if (type == ButtonType.CANCEL) {
                return "Dialog.cancel.button";
            } else if (type == ButtonType.CLOSE) {
                return "Dialog.close.button";
            } else if (type == ButtonType.YES) {
                return "Dialog.yes.button";
            } else if (type == ButtonType.NO) {
                return "Dialog.no.button";
            } else if (type == ButtonType.APPLY) {
                return "Dialog.apply.button";
            } else if (type == ButtonType.PREVIOUS) {
                return "Dialog.previous.button";
            } else if (type == ButtonType.NEXT) {
                return "Dialog.next.button";
            } else if (type == ButtonType.FINISH) {
                return "Dialog.finish.button";
            }
            return null;
        }

        /** I testi della scelta del colore, compresi quelli che JavaFX riscrive cambiando modello di colore. */
        private static void colorTexts(Node node) {
            if (node instanceof Labeled labeled) {
                follow(labeled, keys("ColorPicker."));
            }
            if (node instanceof Parent parent) {
                parent.getChildrenUnmodifiable().forEach(Rewrite::colorTexts);
            }
        }

        /** Traduce il testo se è quello di JavaFX per una di queste chiavi, adesso e quando JavaFX lo cambia. */
        private static void follow(Labeled labeled, List<String> keys) {
            if (labeled.getProperties().putIfAbsent(JavaFxTexts.class, Boolean.TRUE) == null) {
                labeled.textProperty().addListener((o, a, b) -> replace(labeled, keys));
            }
            replace(labeled, keys);
        }

        private static void replace(Labeled labeled, List<String> keys) {
            String text = labeled.textProperty().isBound() ? null : translated(labeled.getText(), keys);
            if (text != null) {
                labeled.setText(text);
            }
        }

        /**
         * La traduzione di un testo di JavaFX per una di queste chiavi; {@code null} se non è un testo
         * di JavaFX o è già nella lingua scelta.
         */
        private static String translated(String text, List<String> keys) {
            ResourceBundle chosen = chosen();
            if (keys.stream().anyMatch(k -> chosen.getString(k).equals(text))) {
                return null;
            }
            ResourceBundle system = system();
            return keys.stream().filter(k -> system.getString(k).equals(text)).findFirst()
                    .map(chosen::getString).orElse(null);
        }

        private static List<String> keys(String prefix) {
            return system().keySet().stream().filter(k -> k.startsWith(prefix)).toList();
        }

        /** Le traduzioni di JavaFX nella lingua di Deer Client; per il portoghese ha solo quello del Brasile. */
        private static ResourceBundle chosen() {
            Locale locale = I18n.locale().getLanguage().equals("pt") ? Locale.of("pt", "BR") : I18n.locale();
            return ResourceBundle.getBundle(BUNDLE, locale,
                    ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        }

        /** Le traduzioni che JavaFX sta usando, quelle del {@link Locale} predefinito. */
        private static ResourceBundle system() {
            return ResourceBundle.getBundle(BUNDLE);
        }
    }
}
