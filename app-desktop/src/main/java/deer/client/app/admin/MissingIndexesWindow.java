package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.MetaNode;
import deer.client.db.advisor.IndexSuggestion;
import deer.client.db.advisor.MissingIndex;
import deer.client.db.advisor.MissingIndexes;
import deer.client.db.advisor.QueryAdvisor;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.ServerMissingIndexes;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Gli indici mancanti secondo le viste del server, riuniti per tabella e
 * confrontati con quelli che ci sono. Le istruzioni si aprono nell'editor:
 * niente parte da qui.
 */
public final class MissingIndexesWindow extends VBox {
    private record Read(String since, List<IndexSuggestion> suggestions, Map<String, List<IndexDef>> existing) {}

    private MissingIndexesWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        super(8);
        setPadding(new Insets(10));
        QueryPlans plans = plugin.admin().queryPlans().orElseThrow();
        Label status = wrapped(I18n.t("advisor.running"));
        Label note = wrapped(I18n.t("advisor.missing.note"));
        VBox cards = new VBox(10);
        ScrollPane scroll = new ScrollPane(cards);
        scroll.setFitToWidth(true);
        A11y.name(scroll, I18n.t("advisor.missing.title"));
        getChildren().addAll(status, note, scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        CompletableFuture<Read> work = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(connection -> {
                    ServerMissingIndexes server = plans.missingIndexes(connection);
                    Map<String, List<IndexDef>> existing = new LinkedHashMap<>();
                    for (MissingIndex m : server.indexes()) {
                        MetaNode t = m.table();
                        String key = QueryAdvisor.key(t.schema(), t.name());
                        if (!existing.containsKey(key)) {
                            try {
                                existing.put(key, plugin.tableInfo(connection, t).indexes());
                            } catch (SQLException e) {
                                // Senza i suoi indici non si può dire se è un doppione: la tabella si salta.
                                existing.put(key, null);
                            }
                        }
                    }
                    List<MissingIndex> known = server.indexes().stream()
                            .filter(m -> existing.get(QueryAdvisor.key(m.table().schema(), m.table().name())) != null)
                            .toList();
                    return new Read(server.since(), MissingIndexes.merge(plugin, plans, known,
                            t -> existing.get(QueryAdvisor.key(t.schema(), t.name()))), existing);
                });
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        });
        Fx.on(work, read -> {
            String count = read.suggestions().isEmpty() ? I18n.t("advisor.missing.none")
                    : I18n.t("advisor.missing.found", read.suggestions().size());
            status.setText(count + "\n" + I18n.t("advisor.missing.since", read.since()));
            for (IndexSuggestion s : read.suggestions()) {
                cards.getChildren().add(card(s,
                        read.existing().get(QueryAdvisor.key(s.table().schema(), s.table().name())), openInEditor));
            }
        }, e -> {
            status.setText(I18n.t("advisor.failed", Fx.message(e)));
            if (plans.missingIndexesPermission() != null) {
                note.setText(ExplanationTexts.text(plans.missingIndexesPermission()));
            }
        });
    }

    /** Apre la finestra e legge le viste del server. */
    public static void show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        AdminWindows.open(I18n.t("advisor.missing.title"),
                new MissingIndexesWindow(app, profile, plugin, openInEditor), 860, 640);
    }

    private static VBox card(IndexSuggestion s, List<IndexDef> existing, Consumer<String> openInEditor) {
        Label title = new Label(s.table().schema() + "." + s.table().name() + " ("
                + String.join(", ", s.keys()) + ")");
        title.getStyleClass().add("advisor-title");
        VBox box = new VBox(6, title);
        box.getStyleClass().add("advisor-card");
        box.getChildren().add(wrapped(I18n.t("advisor.missing.uses", QueryAdvisorPane.number(s.uses()),
                QueryAdvisorPane.number(s.impact()))));
        List<String> covered = new ArrayList<>(s.covers().stream().map(MissingIndex::describe).toList());
        box.getChildren().add(wrapped(I18n.t("advisor.missing.covers", String.join("; ", covered))));
        box.getChildren().add(wrapped(I18n.t("advisor.missing.existing", existing.isEmpty() ? "—"
                : String.join("; ", existing.stream().map(i -> i.name() + " " + i.description()).toList()))));
        if (!s.coveredBy().isEmpty()) {
            box.getChildren().add(wrapped(I18n.t("advisor.missing.covered", s.coveredBy())));
            return box;
        }
        if (!s.extended().isEmpty()) {
            box.getChildren().add(wrapped(I18n.t("advisor.missing.extend", s.extended())));
        }
        Label code = wrapped(s.script());
        code.getStyleClass().add("mono");
        Button open = new Button(I18n.t("advisor.openScript"));
        open.setOnAction(e -> openInEditor.accept(s.script() + "\n"));
        box.getChildren().addAll(code, open);
        return box;
    }

    private static Label wrapped(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        return l;
    }
}
