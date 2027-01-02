package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.SchemaScript;
import deer.client.engine.SchemaSnapshot;
import deer.client.engine.ScriptRunner;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.scene.control.ChoiceDialog;
import javafx.stage.Window;

/**
 * La prova dello script: si crea la struttura in uno schema vuoto scelto dall'utente, si rilegge e si confronta
 * con l'originale. Parte solo su conferma, e solo se lo schema non ha oggetti.
 */
final class SchemaTrial {
    private SchemaTrial() {}

    private record Plan(DatabaseSession session, List<SchemaScript.Item> source, List<String> statements) {}

    static void run(AppContext app, ConnectionProfile profile, SchemaRef source, List<SchemaRef> schemas,
            Set<MetaKind> kinds, Window owner, Consumer<String> status,
            BiConsumer<SchemaSnapshot, SchemaSnapshot> show) {
        String title = I18n.t("script.trial");
        List<SchemaRef> others = schemas.stream().filter(r -> !r.equals(source) && r.schema() != null).toList();
        if (source == null || source.schema() == null || others.isEmpty()) {
            status.accept(I18n.t("script.trial.noTarget"));
            return;
        }
        List<String> labels = others.stream().map(SchemaRef::label).toList();
        ChoiceDialog<String> choose = new ChoiceDialog<>(labels.getFirst(), labels);
        choose.initOwner(owner);
        choose.setTitle(title);
        choose.setHeaderText(I18n.t("script.trial.choose"));
        SchemaRef target = choose.showAndWait().map(l -> others.get(labels.indexOf(l))).orElse(null);
        if (target == null || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        if (profile.readOnly()) {
            status.accept(I18n.t("objects.readOnlyConnection"));
            return;
        }
        status.accept(I18n.t("doc.reading"));
        SchemaScript.Place from = new SchemaScript.Place(source.catalog(), source.schema());
        SchemaScript.Place to = new SchemaScript.Place(target.catalog(), target.schema());
        CompletableFuture<Plan> plan = app.sessions().connect(profile)
                .thenCompose(s -> s.readAside(c -> {
                    if (!SchemaScript.read(s.plugin(), c, List.of(to), kinds, false).items().isEmpty()) {
                        return new Plan(s, List.of(), List.of());
                    }
                    var items = SchemaScript.order(SchemaScript.read(s.plugin(), c, List.of(from), kinds, false)
                            .items()).items();
                    var rewrite = new SchemaScript.Rewrite(source.schema(), target.schema(), null);
                    List<String> statements = new ArrayList<>();
                    items.stream().filter(SchemaScript.Item::readable).forEach(i -> statements.addAll(
                            ScriptRunner.statements(SchemaScript.rewrite(i.ddl(), rewrite), s.plugin().flavor())));
                    return new Plan(s, items, statements);
                }));
        Fx.on(plan, p -> {
            if (p.source().isEmpty()) {
                status.accept(I18n.t("script.trial.notEmpty", target.label()));
                return;
            }
            if (!Fx.confirm(title, I18n.t("script.trial.confirm", p.statements().size(), target.label(),
                    profile.name()))) {
                status.accept("");
                return;
            }
            status.accept(I18n.t("script.writing"));
            List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());
            Fx.on(new ScriptRunner(p.session()).run(p.statements(), false, ExecutionOptions.DEFAULT.confirm(),
                    step -> {
                        if (!step.error().isEmpty()) {
                            failures.add(step.error());
                        }
                    }).thenCompose(done -> p.session().readAside(c -> SchemaScript.read(p.session().plugin(), c,
                            List.of(to), kinds, false).items())), created -> {
                var back = new SchemaScript.Rewrite(target.schema(), source.schema(), null);
                List<SchemaScript.Item> renamed = created.stream().map(i -> new SchemaScript.Item(
                        new deer.client.db.MetaNode(i.node().kind(), i.node().name(), source.catalog(),
                                source.schema(), i.node().table(), i.node().folderOf(), i.node().detail(),
                                i.node().leaf()),
                        SchemaScript.rewrite(i.ddl(), back), i.grants(), i.info(), i.readable())).toList();
                String now = LocalDateTime.now().withNano(0).toString();
                show.accept(SchemaSnapshot.of(now, p.source()), SchemaSnapshot.of(now, renamed));
                if (!failures.isEmpty()) {
                    status.accept(I18n.t("script.trial.failed", failures.size(), failures.getFirst()));
                }
            }, e -> status.accept(Fx.message(e)));
        }, e -> status.accept(Fx.message(e)));
    }
}
