package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.plan.PlanCapture;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;

/** «Includi il piano misurato»: l'interruttore di una scheda e i piani raccolti durante un'esecuzione. */
final class MeasuredPlans {
    /** Oltre questo numero i piani si contano e si scartano. */
    static final int LIMIT = 100;

    /** Un risultato senza i piani, e i piani che conteneva; {@code result} è vuoto se c'erano solo piani. */
    record Split(Optional<ExecutionResult> result, List<ExecutionResult.Rows> plans) {}

    private final ToggleButton toggle = new ToggleButton(I18n.t("plan.measured.toggle"));
    private final List<ExecutionResult.Rows> collected = new ArrayList<>();
    private PlanCapture capture;
    private boolean active;
    /** Vero per i motori che misurano solo eseguendo la query una seconda volta. */
    private boolean twice;
    private int dropped;

    MeasuredPlans() {
        toggle.setOnAction(e -> {
            if (toggle.isSelected()
                    && !Fx.confirm(I18n.t("plan.measured.toggle"), I18n.t(twice ? "plan.measured.warningTwice"
                            : "plan.measured.warning", LIMIT))) {
                toggle.setSelected(false);
            }
        });
    }

    ToggleButton toggle() {
        return toggle;
    }

    /** Spento, con il motivo, sui motori che non sanno misurare un piano. */
    void engine(Optional<DatabasePlugin> plugin) {
        capture = plugin.flatMap(DatabasePlugin::planCapture).orElse(null);
        twice = capture == null && plugin.map(p -> p.planReader().isPresent()
                && !p.explain("SELECT 1", true).equals(p.explain("SELECT 1", false))).orElse(false);
        boolean unsupported = plugin.isPresent() && capture == null && !twice;
        toggle.setDisable(unsupported);
        if (unsupported) {
            toggle.setSelected(false);
        }
        toggle.setTooltip(new Tooltip(I18n.t(unsupported ? "plan.measured.unsupported"
                : twice ? "plan.measured.helpTwice" : "plan.measured.help")));
    }

    boolean wanted() {
        return toggle.isSelected() && (capture != null || twice);
    }

    PlanCapture capture() {
        return capture;
    }

    /** Comincia un'esecuzione; {@code allowed} è falso se mancano i permessi. */
    void start(boolean allowed) {
        active = allowed;
        collected.clear();
        dropped = 0;
    }

    boolean active() {
        return active;
    }

    /** Toglie i piani dal risultato e li tiene da parte. */
    Optional<ExecutionResult> take(ExecutionResult result) {
        if (!active || capture == null) {
            return Optional.of(result);
        }
        Split split = split(result, capture);
        split.plans().forEach(this::add);
        return split.result();
    }

    /** Un piano in più, entro il limite. */
    void add(ExecutionResult.Rows plan) {
        if (collected.size() < LIMIT) {
            collected.add(plan);
        } else {
            dropped++;
        }
    }

    static Split split(ExecutionResult result, PlanCapture capture) {
        List<ExecutionResult> all = new ArrayList<>();
        all.add(result);
        all.addAll(result.following());
        List<ExecutionResult.Rows> plans = new ArrayList<>();
        List<ExecutionResult> others = new ArrayList<>();
        for (ExecutionResult r : all) {
            if (r instanceof ExecutionResult.Rows rows
                    && capture.isPlan(rows.columns().stream().map(ColumnInfo::label).toList())) {
                plans.add(rows);
            } else {
                others.add(r);
            }
        }
        if (plans.isEmpty()) {
            return new Split(Optional.of(result), plans);
        }
        if (others.isEmpty()) {
            return new Split(Optional.empty(), plans);
        }
        // Resta in testa il primo con righe, come fa il motore.
        ExecutionResult main = others.stream().filter(ExecutionResult.Rows.class::isInstance).findFirst()
                .orElse(others.getFirst());
        others.remove(main);
        ExecutionResult clean = switch (main) {
            // Gli avvisi dell'istruzione stanno sul risultato di testa, che può essere stato un piano.
            case ExecutionResult.Rows r -> new ExecutionResult.Rows(r.sql(), r.kind(), result.elapsed(),
                    result.warnings(), r.columns(), r.rows(), r.hasMore(), r.fullColumns(), r.cursor(), r.origin(),
                    List.copyOf(others));
            case ExecutionResult.Update u -> new ExecutionResult.Update(u.sql(), u.kind(), result.elapsed(),
                    result.warnings(), u.count(), List.copyOf(others));
        };
        return new Split(Optional.of(clean), plans);
    }

    /** I piani dell'esecuzione finita; da quel momento non se ne raccolgono altri. */
    List<ExecutionResult.Rows> finish() {
        active = false;
        List<ExecutionResult.Rows> plans = List.copyOf(collected);
        collected.clear();
        return plans;
    }

    int dropped() {
        return dropped;
    }

    private static final Pattern TEXT = Pattern.compile("StatementText=\"([^\"]*)\"");
    private static final Pattern ELAPSED = Pattern.compile("<QueryTimeStats[^>]*ElapsedTime=\"(\\d+)\"");
    private static final Pattern ROWS = Pattern.compile("ActualRows=\"(\\d+)\"");

    /** Il nome di un piano nell'elenco: numero, tempo, righe della radice e istruzione. */
    static String label(int number, String xml) {
        String text = found(TEXT, xml).replace("&#xd;", " ").replace("&#xa;", " ").replace("&#x9;", " ")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&").strip();
        String elapsed = found(ELAPSED, xml);
        String rows = found(ROWS, xml);
        return "#" + number + (elapsed.isEmpty() ? "" : " · " + elapsed + " ms")
                + (rows.isEmpty() ? "" : " · " + I18n.t("results.rows", Long.parseLong(rows)))
                + (text.isEmpty() ? "" : " · " + text);
    }

    /** Il nome di un piano che il motore riassume da sé. */
    static String label(int number, PlanCapture.Summary summary) {
        String text = summary.statement().replaceAll("\\s+", " ").strip();
        return "#" + number + (summary.millis() == null ? "" : " · " + Math.round(summary.millis()) + " ms")
                + (summary.rows() == null ? "" : " · " + I18n.t("results.rows", summary.rows()))
                + (text.isEmpty() ? "" : " · " + text);
    }

    /** Il tempo scritto in un piano XML, per mettere in testa il più pesante; -1 se non c'è. */
    static double millis(String xml) {
        String elapsed = found(ELAPSED, xml);
        return elapsed.isEmpty() ? -1 : Double.parseDouble(elapsed);
    }

    private static String found(Pattern pattern, String xml) {
        Matcher m = pattern.matcher(xml);
        return m.find() ? m.group(1) : "";
    }
}
