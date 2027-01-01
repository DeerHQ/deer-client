package deer.client.app.objects;

import deer.client.app.I18n;
import deer.client.app.editor.CodeAssist;
import deer.client.app.ui.A11y;
import deer.client.sql.CodeStructure;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** L'albero di routine, variabili, cursori e blocchi, con la ricerca: un clic o Invio porta alla riga. */
final class CodeOutline extends VBox {
    private final TextField search = A11y.name(new TextField(), I18n.t("code.search"));
    private final TreeView<CodeStructure.Node> tree = A11y.name(new TreeView<>(), I18n.t("code.outline"));
    private List<CodeStructure.Node> shown = List.of();

    CodeOutline(Consumer<CodeStructure.Node> jump) {
        super(4);
        search.setPromptText(I18n.t("code.search"));
        search.textProperty().addListener((o, a, b) -> rebuild());
        tree.setShowRoot(false);
        tree.setCellFactory(v -> new TreeCell<>() {
            @Override
            protected void updateItem(CodeStructure.Node node, boolean empty) {
                super.updateItem(node, empty);
                setText(empty || node == null ? null : CodeAssist.describe(node));
            }
        });
        Runnable go = () -> {
            TreeItem<CodeStructure.Node> item = tree.getSelectionModel().getSelectedItem();
            if (item != null && item.getValue() != null) {
                jump.accept(item.getValue());
            }
        };
        tree.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                go.run();
            }
        });
        tree.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                go.run();
                e.consume();
            }
        });
        VBox.setVgrow(tree, Priority.ALWAYS);
        getChildren().addAll(search, tree);
    }

    void show(List<CodeStructure.Node> nodes) {
        shown = nodes;
        rebuild();
    }

    private void rebuild() {
        TreeItem<CodeStructure.Node> root = new TreeItem<>();
        add(root, shown, search.getText().strip().toUpperCase(Locale.ROOT));
        tree.setRoot(root);
    }

    /** Aggiunge gli elementi che contengono il testo cercato, con chi li contiene. */
    private static void add(TreeItem<CodeStructure.Node> parent, List<CodeStructure.Node> nodes, String wanted) {
        for (CodeStructure.Node node : nodes) {
            TreeItem<CodeStructure.Node> item = new TreeItem<>(node);
            boolean matches = node.name().toUpperCase(Locale.ROOT).contains(wanted);
            add(item, node.children().stream().filter(c -> c.kind() != CodeStructure.Kind.PARAMETER).toList(),
                    matches ? "" : wanted);
            // Aperti package e tipi; le routine si aprono a richiesta, salvo durante una ricerca.
            item.setExpanded(!wanted.isEmpty() || !node.routine() && node.kind() != CodeStructure.Kind.BLOCK);
            if (matches || !item.getChildren().isEmpty()) {
                parent.getChildren().add(item);
            }
        }
    }
}
