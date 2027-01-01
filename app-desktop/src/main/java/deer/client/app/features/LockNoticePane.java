package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.app.editor.LockNotice;
import deer.client.app.ui.A11y;
import deer.client.app.Fx;
import deer.client.engine.DatabaseSession;
import deer.client.engine.LockAdvisor;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/** L'avviso sui blocchi sotto uno script del progettista o del confronto; senza DDL rischiosi non si vede. */
final class LockNoticePane extends VBox {
    private final TextArea text = A11y.name(new TextArea(), I18n.t("lock.title"));
    private final Button propose = new Button(I18n.t("lock.propose"));
    private int token;

    LockNoticePane() {
        super(4);
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(6);
        getChildren().addAll(text, propose);
        hide();
    }

    private void hide() {
        setVisible(false);
        setManaged(false);
    }

    /** Legge l'avviso di ogni istruzione; la proposta va in un editor, senza essere eseguita. */
    void show(Supplier<CompletableFuture<DatabaseSession>> session, List<String> statements,
            Consumer<String> open) {
        int current = ++token;
        hide();
        if (statements.stream().noneMatch(s -> deer.client.db.lock.DdlStatement.parse(s).isPresent())) {
            return;
        }
        CompletableFuture<List<Optional<LockAdvisor.Advice>>> all = session.get().thenCompose(s -> {
            List<CompletableFuture<Optional<LockAdvisor.Advice>>> each =
                    statements.stream().map(sql -> LockAdvisor.advise(s, sql)).toList();
            return CompletableFuture.allOf(each.toArray(new CompletableFuture<?>[0]))
                    .thenApply(v -> each.stream().map(CompletableFuture::join).toList());
        });
        Fx.on(all, answers -> {
            if (current != token) {
                return;
            }
            StringBuilder notice = new StringBuilder();
            StringBuilder proposal = new StringBuilder();
            for (int i = 0; i < answers.size(); i++) {
                Optional<LockAdvisor.Advice> advice = answers.get(i);
                // Le istruzioni senza avviso restano nella proposta, nello stesso ordine.
                String plain = statements.get(i).strip().replaceAll(";+$", "") + ";\n";
                proposal.append(advice.flatMap(LockAdvisor.Advice::proposal).orElse(plain));
                advice.ifPresent(a -> notice.append(a.statement().sql().lines().findFirst().orElse("")).append('\n')
                        .append(LockNotice.text(a)).append("\n\n"));
            }
            text.setText(notice.toString().strip());
            propose.setOnAction(e -> open.accept(proposal.toString()));
            setVisible(true);
            setManaged(true);
        }, e -> hide());
    }
}
