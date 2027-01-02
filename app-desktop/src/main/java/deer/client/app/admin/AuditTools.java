package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;

/** I comandi in più degli elenchi di audit e oscuramento. */
final class AuditTools {

    private AuditTools() {}

    private static CompletableFuture<List<List<String>>> query(AppContext app, ConnectionProfile profile,
            String sql) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, 500);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(rows -> rows.rows());
    }

    /** {@code schema.tabella} scritto dall'utente; {@code null} se manca lo schema. */
    private static String[] table(String written) {
        int dot = written.indexOf('.');
        return dot <= 0 || dot == written.length() - 1 ? null
                : new String[] {written.substring(0, dot).strip(), written.substring(dot + 1).strip()};
    }

    private static TextField field(String key) {
        TextField field = A11y.name(new TextField(), I18n.t(key));
        field.setPromptText(I18n.t(key));
        field.setPrefColumnCount(10);
        return field;
    }

    /** Periodo filtrato dal server e controllo della copertura di una tabella. */
    static List<Node> logFilter(AppContext app, ConnectionProfile profile, AdminDialect admin, Label status,
            Consumer<String> show) {
        List<Node> out = new ArrayList<>();
        DatePicker from = A11y.name(new DatePicker(LocalDate.now().minusDays(7)), I18n.t("audit.from"));
        DatePicker to = A11y.name(new DatePicker(LocalDate.now()), I18n.t("audit.to"));
        from.setPrefWidth(130);
        to.setPrefWidth(130);
        if (admin.auditLogSql("2000-01-01", "2000-01-01", "", "", "").isPresent()) {
            TextField user = field("audit.user");
            TextField object = field("audit.object");
            TextField action = field("audit.action");
            Button apply = new Button(I18n.t("audit.period"));
            apply.setOnAction(e -> {
                if (from.getValue() != null && to.getValue() != null) {
                    admin.auditLogSql(from.getValue().toString(), to.getValue().toString(), user.getText().strip(),
                            object.getText().strip(), action.getText().strip()).ifPresent(show);
                }
            });
            out.addAll(List.of(from, to, user, object, action, apply));
        }
        if (admin.auditCoverageSql("s", "t").isPresent()) {
            TextField target = A11y.name(new TextField(), I18n.t("audit.table"));
            target.setPromptText(I18n.t("audit.table"));
            Button check = new Button(I18n.t("audit.coverage"));
            check.setOnAction(e -> {
                String[] t = table(target.getText());
                if (t == null) {
                    return;
                }
                LocalDate since = from.getValue();
                Fx.on(query(app, profile, admin.auditCoverageSql(t[0], t[1]).orElseThrow()), rows -> {
                    String count = rows.getFirst().get(0);
                    String oldest = rows.getFirst().get(1);
                    boolean covered = !"0".equals(count.strip());
                    // Senza copertura, o prima della prima registrazione, «nessuna riga» non vuol dire «nessun accesso».
                    boolean period = oldest != null && oldest.matches("\\d{4}-\\d{2}-\\d{2}") && since != null
                            && !since.isBefore(LocalDate.parse(oldest));
                    String table = t[0] + "." + t[1];
                    status.setText(!covered ? I18n.t("audit.notCovered", table)
                            : period ? I18n.t("audit.covered", table, count)
                                    : I18n.t("audit.periodNotCovered", table, String.valueOf(oldest)));
                }, error -> status.setText(Fx.message(error)));
            });
            out.addAll(List.of(target, check));
        }
        return out;
    }

    /** La creazione guidata di una regola di audit: il comando si vede prima di eseguirlo. */
    static Node newRule(AppContext app, ConnectionProfile profile, AdminDialect admin, Consumer<String> openInEditor,
            Runnable done) {
        Button button = new Button(I18n.t("audit.newRule"));
        button.setVisible(admin.auditRuleSql("s", "t", List.of("SELECT"), "n", "a").isPresent());
        button.setOnAction(e -> {
            TextField target = A11y.name(new TextField(), I18n.t("audit.table"));
            TextField name = A11y.name(new TextField(), I18n.t("comp.name"));
            TextField audit = A11y.name(new TextField(), I18n.t("audit.server"));
            List<CheckBox> actions = List.of(new CheckBox("SELECT"), new CheckBox("INSERT"), new CheckBox("UPDATE"),
                    new CheckBox("DELETE"));
            actions.getFirst().setSelected(true);
            GridPane form = new GridPane();
            form.setHgap(8);
            form.setVgap(6);
            form.addRow(0, new Label(I18n.t("audit.table")), target);
            form.addRow(1, new Label(I18n.t("comp.name")), name);
            form.addRow(2, new Label(I18n.t("audit.server")), audit);
            form.add(new HBox(8, actions.toArray(CheckBox[]::new)), 1, 3);
            List<javafx.beans.Observable> watched = new ArrayList<>(List.of(target.textProperty(),
                    name.textProperty(), audit.textProperty()));
            actions.forEach(a -> watched.add(a.selectedProperty()));
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("audit.newRule"),
                    I18n.t("audit.newRule.header"), form, () -> {
                        String[] t = table(target.getText());
                        List<String> chosen = actions.stream().filter(CheckBox::isSelected).map(CheckBox::getText)
                                .toList();
                        if (t == null || name.getText().isBlank() || chosen.isEmpty()) {
                            return List.of();
                        }
                        return List.of(AdminStatement.of(admin.auditRuleSql(t[0], t[1], chosen,
                                name.getText().strip(), audit.getText().strip()).orElseThrow()));
                    }, watched), openInEditor, done);
        });
        return button;
    }

    /** Chi legge la tabella, come testo da aggiungere a una conferma; vuoto se il motore non lo dice. */
    static void readersThen(AppContext app, ConnectionProfile profile, AdminDialect admin, String target,
            Consumer<String> then) {
        String[] t = table(target);
        var sql = t == null ? java.util.Optional.<String>empty() : admin.tableReadersSql(t[0], t[1]);
        if (sql.isEmpty()) {
            then.accept("");
            return;
        }
        Fx.on(query(app, profile, sql.get()), rows -> then.accept("\n\n" + I18n.t("audit.willSee",
                String.join(", ", rows.stream().map(List::getFirst).toList()))), e -> then.accept(""));
    }

    /** Per la colonna oscurata scelta: anteprima su poche righe e chi vede solo il valore oscurato. */
    static List<Node> maskButtons(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            AdminDialect admin, Supplier<List<String>> selected) {
        Button preview = new Button(I18n.t("audit.maskPreview"));
        preview.setOnAction(e -> {
            List<String> row = selected.get();
            if (row != null && row.size() >= 4) {
                preview(app, profile, plugin, admin, row.get(0), row.get(1), row.get(2), row.get(3));
            }
        });
        return List.of(preview);
    }

    /** Prima o dopo aver oscurato: l'effetto sui primi valori e chi non li vedrà. Legge soltanto. */
    static void preview(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, AdminDialect admin,
            String schema, String table, String name, String function) {
        var readers = admin.maskedReadersSql(schema, table);
        String sample = plugin.limitRows("SELECT " + plugin.quoteIdentifier(name) + " FROM "
                + plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(table), 5);
        var who = readers.map(s -> query(app, profile, s))
                .orElseGet(() -> CompletableFuture.completedFuture(List.of()));
        Fx.on(query(app, profile, sample).thenCombine(who, (values, names) -> List.of(values, names)), both -> {
            StringBuilder text = new StringBuilder();
            for (List<String> value : both.get(0)) {
                text.append(value.getFirst()).append("  →  ").append(masked(function, value.getFirst())).append('\n');
            }
            text.append('\n').append(I18n.t("audit.wontSee",
                    String.join(", ", both.get(1).stream().map(List::getFirst).toList())));
            Fx.info(I18n.t("audit.maskPreview"), text.toString());
        }, error -> Fx.error(I18n.t("audit.maskPreview"), error));
    }

    /** L'effetto delle funzioni di oscuramento, per l'anteprima. */
    static String masked(String function, String value) {
        if (value == null) {
            return "NULL";
        }
        String f = function.replace(" ", "");
        if (f.startsWith("email")) {
            return value.isEmpty() ? "" : value.charAt(0) + "XXX@XXXX.com";
        }
        var partial = java.util.regex.Pattern.compile("partial\\((\\d+),\"(.*)\",(\\d+)\\)").matcher(f);
        if (partial.matches()) {
            int head = Integer.parseInt(partial.group(1));
            int tail = Integer.parseInt(partial.group(3));
            return value.length() <= head + tail ? partial.group(2)
                    : value.substring(0, head) + partial.group(2) + value.substring(value.length() - tail);
        }
        if (f.startsWith("random")) {
            return "(random)";
        }
        return value.matches("-?\\d+(\\.\\d+)?") ? "0" : "xxxx";
    }
}
