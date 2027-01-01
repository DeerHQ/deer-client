package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.search.SpecialIndexes;
import java.util.List;
import java.util.function.Consumer;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/** Crea un indice XML, JSON o vettoriale: ciò che non si può fare dice il motivo, prima dell'SQL. */
public final class SpecialIndexDialog {
    private SpecialIndexDialog() {}

    public static void show(AppContext app, ConnectionProfile profile, SpecialIndexes support, MetaNode table,
            Consumer<String> editor, Runnable done) {
        var read = TextSearchWindow.read(app, profile, c -> support.offers(c, table));
        Fx.on(read, offers -> open(app, profile, support, table, offers, editor, done),
                e -> Fx.error(I18n.t("specialindex.title"), e));
    }

    private static void open(AppContext app, ConnectionProfile profile, SpecialIndexes support, MetaNode table,
            List<SpecialIndexes.Offer> offers, Consumer<String> editor, Runnable done) {
        ComboBox<SpecialIndexes.Kind> kind = A11y.name(new ComboBox<>(), I18n.t("specialindex.kind"));
        kind.getItems().setAll(offers.stream().map(SpecialIndexes.Offer::kind).toList());
        ComboBox<String> column = A11y.name(new ComboBox<>(), I18n.t("specialindex.column"));
        TextField name = A11y.name(new TextField(), I18n.t("textsearch.name"));
        ComboBox<String> extra = A11y.name(new ComboBox<>(), I18n.t("specialindex.extra"));
        extra.setEditable(true);
        Label reason = new Label();
        reason.setWrapText(true);
        kind.valueProperty().addListener((o, a, value) -> offers.stream().filter(f -> f.kind() == value)
                .findFirst().ifPresent(offer -> {
                    column.getItems().setAll(offer.columns());
                    column.getSelectionModel().selectFirst();
                    extra.getItems().setAll(switch (value) {
                        case XML_PATH, XML_VALUE, XML_PROPERTY -> offer.primaries();
                        case VECTOR -> List.of("cosine", "euclidean", "dot");
                        default -> List.<String>of();
                    });
                    extra.setValue(extra.getItems().isEmpty() ? "" : extra.getItems().getFirst());
                    extra.setDisable(value == SpecialIndexes.Kind.XML_PRIMARY);
                    reason.setText(offer.unavailable().map(ExplanationTexts::text).orElse(""));
                }));
        kind.getSelectionModel().selectFirst();
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("specialindex.kind")), kind);
        grid.addRow(1, new Label(I18n.t("textsearch.name")), name);
        grid.addRow(2, new Label(I18n.t("specialindex.column")), column);
        grid.addRow(3, new Label(I18n.t("specialindex.extra")), extra);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("specialindex.title"),
                table.qualifiedName(), new VBox(8, grid, reason), () -> {
                    String written = extra.getEditor().getText() == null ? "" : extra.getEditor().getText().strip();
                    if (!reason.getText().isEmpty() || name.getText().isBlank() || column.getValue() == null) {
                        return "";
                    }
                    return support.createSql(table, kind.getValue(), name.getText().strip(), column.getValue(),
                            written);
                }, List.of(kind.valueProperty(), name.textProperty(), column.valueProperty(),
                        extra.getEditor().textProperty(), reason.textProperty())), editor, done);
    }
}
