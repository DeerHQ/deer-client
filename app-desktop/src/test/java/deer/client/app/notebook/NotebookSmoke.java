package deer.client.app.notebook;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.grid.ChartKind;
import deer.client.app.privacy.Masking;
import deer.client.app.widgets.CompletionItem;
import deer.client.core.ConnectionProfile;
import deer.client.db.Aggregation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «notebook» della prova dell'interfaccia, sul database d'esempio:
 * dal menu File un notebook nuovo con una cella di testo, due celle SQL
 * (la seconda legge la prima con {@code ${top.nome}}) e un grafico; il
 * completamento nella cella; «Esegui tutto»; il salvataggio con i valori
 * di una colonna mascherata che non finiscono nel file; l'export HTML e
 * PDF; la chiusura e la riapertura, dove nulla si esegue da solo e il
 * grafico torna dai risultati salvati; l'arresto al primo errore e
 * «Continua dopo un errore». Uno screenshot per passo, accanto a {@code png}.
 */
public final class NotebookSmoke {
    private static final String TOP = "SELECT c.nome, c.citta, COUNT(*) AS ordini, ROUND(SUM(o.importo), 2) AS totale\n"
            + "FROM clienti c JOIN ordini o ON o.cliente_id = c.id\nGROUP BY c.nome, c.citta\nORDER BY totale DESC";
    private static final String DETAIL = "SELECT COUNT(*) AS ordini_del_primo, MAX(importo) AS massimo\n"
            + "FROM ordini WHERE cliente_id = (SELECT id FROM clienti WHERE nome = ${top.nome})";

    private final Stage stage;
    private final AppContext app;
    private final Supplier<NotebookTab> newNotebook;
    private final BiConsumer<Path, Consumer<NotebookTab>> openNotebook;
    private final ConnectionProfile sqlite;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private Path file;

    public NotebookSmoke(Stage stage, AppContext app, Supplier<NotebookTab> newNotebook,
            BiConsumer<Path, Consumer<NotebookTab>> openNotebook, ConnectionProfile sqlite, String png,
            Consumer<Boolean> finish, BiConsumer<Stage, String> snapshot) {
        this.stage = stage;
        this.app = app;
        this.newNotebook = newNotebook;
        this.openNotebook = openNotebook;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-notebook") : Files.createDirectories(Path.of(home,
                    "notebook-smoke"));
            file = work.resolve("vendite.deernb");
            Files.deleteIfExists(file);
            // La città dei clienti è un dato sensibile: nel file non deve finire in chiaro.
            Masking.setPatterns(sqlite.id(), List.of("clienti.citta"));
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        List<String> menu = menuTexts();
        check(menu.contains(I18n.t("notebook.new")) && menu.contains(I18n.t("notebook.open")),
                "voci del menu File: " + menu);
        NotebookTab tab = newNotebook.get();
        check(tab.getTabPane() != null && tab.getTabPane().getSelectionModel().getSelectedItem() == tab,
                "il notebook nuovo non è nella scheda scelta");
        List<CellView> views = tab.views();
        check(views.size() == 2 && views.get(0) instanceof CellView.Markdown && views.get(1) instanceof CellView.Sql,
                "celle del notebook nuovo: " + views);
        tab.title().setText("Vendite per cliente");
        CellView.Markdown intro = (CellView.Markdown) views.get(0);
        intro.source.setText("# Vendite per cliente\n\nI clienti con il **totale** più alto e, per il primo, "
                + "gli ordini.\n\n- dati: `negozio.db`\n- città *mascherata*");
        intro.show(false);
        CellView.Sql top = (CellView.Sql) views.get(1);
        top.label.setText("top");
        top.connection.setValue(sqlite);
        top.editor.area().replaceText("SEL");
        List<CompletionItem> items = top.editor.completionsAt(3);
        check(items.stream().anyMatch(i -> i.label().equalsIgnoreCase("SELECT")), "completamento in una cella: "
                + items.stream().limit(5).map(CompletionItem::label).toList());
        top.editor.area().replaceText(TOP);
        tab.select(top);
        CellView.Sql detail = (CellView.Sql) tab.addCell(Notebook.Kind.SQL);
        check(detail.connection.getValue() != null && detail.connection.getValue().id().equals(sqlite.id()),
                "la cella nuova non prende la connessione della cella scelta");
        detail.label.setText("primo");
        detail.editor.area().replaceText(DETAIL);
        tab.select(detail);
        CellView.Chart chart = (CellView.Chart) tab.addCell(Notebook.Kind.CHART);
        chart.source.setValue("top");
        check(tab.views().size() == 4, "celle dopo le aggiunte: " + tab.views().size());
        check(tab.executions() == 0, "qualcosa si è eseguito prima di «Esegui tutto»");
        tab.runAll();
        waitFor(() -> !tab.isRunning(), 20, () -> afterRun(tab, top, detail, chart));
    }

    private void afterRun(NotebookTab tab, CellView.Sql top, CellView.Sql detail, CellView.Chart chart) {
        Notebook.Result r = top.result();
        check(r != null && r.error() == null && r.rowCount() == 3, "risultato di top: " + r);
        if (r != null && r.error() == null) {
            check(List.of("citta").equals(r.masked()), "colonne mascherate: " + r.masked());
            check(r.rows().stream().allMatch(row -> Masking.MASK.equals(row.get(1))), "città in chiaro nel risultato");
        }
        Notebook.Result d = detail.result();
        check(d != null && d.error() == null && d.rows().size() == 1 && Integer.parseInt(d.rows().getFirst()
                .getFirst()) > 300, "la variabile ${top.nome} non ha dato gli ordini del primo: " + d);
        chart.panel.configure(ChartKind.BAR, "nome", List.of("totale"), Aggregation.SUM);
        check(chart.panel.chart() != null, "il grafico non c'è: " + chart.panel.status());
        System.out.println("SMOKE notebook eseguito: " + tab.statusText() + " · top=" + (r == null ? null
                : NotebookExport.summary(r)) + " · primo=" + (d == null ? null : d.rows()));
        later(0.8, () -> {
            snapshot.accept(stage, base + "-notebook-eseguito.png");
            saveAndExport(tab);
        });
    }

    /** Salva ed esporta: ogni file si scrive fuori dal thread JavaFX, i controlli vengono dopo. */
    private void saveAndExport(NotebookTab tab) {
        Path html = work.resolve("vendite.html");
        Path pdf = work.resolve("vendite.pdf");
        tab.saveTo(file)
                .thenCompose(ok -> tab.export(html, false))
                .thenCompose(ok -> tab.export(pdf, true))
                .thenRun(() -> checkWritten(tab, html, pdf));
    }

    /** Le due query di «Esegui tutto» sono nella cronologia, e la variabile non è diventata un dato. */
    private void checkHistory() {
        var history = app.history().orElseThrow();
        List<String> found = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return history.recent(10, "FROM").stream().map(e -> e.sql()).toList();
            } catch (java.sql.SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, app.background()).join();
        check(found.equals(List.of(DETAIL, TOP)), "nella cronologia ci sono " + found);
    }

    private void checkWritten(NotebookTab tab, Path html, Path pdf) {
        checkHistory();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            for (String city : List.of("Londra", "New York", "Manchester")) {
                check(!json.contains(city), "la città «" + city + "» è nel file in chiaro");
            }
            check(json.contains(Masking.MASK) && json.contains("\"masked\""), "nel file manca il segno della maschera");
            check(json.contains("\"kind\" : \"sql\"") && json.contains("\"kind\" : \"markdown\"")
                    && json.contains("\"kind\" : \"chart\""), "nel file mancano tipi di cella");
            check(json.contains("\"ranAt\"") && json.contains("\"rowCount\" : 3"), "nel file mancano data e righe");
            check(!json.contains("password") && !json.contains("\r"), "il file ha testo inatteso");
            check(!tab.isDirty(), "dopo il salvataggio il notebook è ancora modificato");
            String h = Files.readString(html, StandardCharsets.UTF_8);
            check(h.contains("data:image/png;base64,") && h.contains("<style>") && !h.contains("<script")
                    && !h.contains("Londra"), "export HTML");
            byte[] p = Files.readAllBytes(pdf);
            check(p.length > 1000 && new String(p, 0, 8, StandardCharsets.ISO_8859_1).startsWith("%PDF-1.4"),
                    "export PDF");
            System.out.println("SMOKE notebook salvato: " + Files.size(file) + " byte, HTML " + Files.size(html)
                    + " byte, PDF " + p.length + " byte");
        } catch (Exception e) {
            fail("salvataggio o export: " + e);
        }
        TabPane pane = tab.getTabPane();
        pane.getTabs().remove(tab);
        if (tab.getOnClosed() != null) {
            tab.getOnClosed().handle(new javafx.event.Event(tab, tab, javafx.scene.control.Tab.CLOSED_EVENT));
        }
        later(0.4, this::reopen);
    }

    private void reopen() {
        // Il file si legge in sottofondo: la scheda arriva dopo.
        NotebookTab[] opened = new NotebookTab[1];
        openNotebook.accept(file, tab -> {
            opened[0] = tab;
            reopened(tab);
        });
        later(20, () -> {
            if (opened[0] == null) {
                fail("il notebook salvato non si riapre");
                end();
            }
        });
    }

    private void reopened(NotebookTab tab) {
        List<CellView> views = tab.views();
        check(views.size() == 4 && views.get(0) instanceof CellView.Markdown m && m.rendered()
                && views.get(1) instanceof CellView.Sql && views.get(2) instanceof CellView.Sql
                && views.get(3) instanceof CellView.Chart, "celle riaperte: " + views);
        check(tab.executions() == 0 && !tab.isRunning(), "all'apertura qualcosa si è eseguito");
        check("Vendite per cliente".equals(tab.title().getText()), "titolo riaperto: " + tab.title().getText());
        if (views.size() == 4 && views.get(1) instanceof CellView.Sql top && views.get(3) instanceof CellView.Chart c) {
            check(top.result() != null && top.result().rowCount() == 3, "risultato salvato di top: " + top.result());
            check(top.connection.getValue() != null, "connessione della cella non ritrovata");
            check(c.panel.chart() != null, "il grafico non torna dai risultati salvati: " + c.panel.status());
            check("nome".equals(c.spec().x()) && c.spec().y().contains("totale"), "scelte del grafico: " + c.spec());
        }
        check(!tab.isDirty(), "il notebook appena aperto risulta modificato");
        later(0.8, () -> {
            snapshot.accept(stage, base + "-notebook-riaperto.png");
            stopOnError(tab);
        });
    }

    /** Una cella in errore in cima: «Esegui tutto» si ferma lì; con «Continua» va avanti. */
    private void stopOnError(NotebookTab tab) {
        List<CellView> views = tab.views();
        tab.select(views.getFirst());
        CellView.Sql bad = (CellView.Sql) tab.addCell(Notebook.Kind.SQL);
        bad.label.setText("rotta");
        bad.editor.area().replaceText("SELECT * FROM tabella_che_non_esiste");
        CellView.Sql top = (CellView.Sql) tab.views().get(2);
        String before = top.result() == null ? "" : top.result().ranAt();
        tab.runAll();
        waitFor(() -> !tab.isRunning(), 20, () -> {
            check(bad.result() != null && bad.result().error() != null, "la cella rotta non ha l'errore");
            check(tab.executions() == 1, "dopo l'errore si è andati avanti: esecuzioni=" + tab.executions());
            check(top.result() != null && before.equals(top.result().ranAt()), "top eseguita dopo l'errore");
            snapshot.accept(stage, base + "-notebook-errore.png");
            tab.continueOnErrorBox().setSelected(true);
            tab.runAll();
            waitFor(() -> !tab.isRunning(), 20, () -> {
                check(tab.executions() == 4, "con «Continua» non si è andati avanti: esecuzioni=" + tab.executions());
                System.out.println("SMOKE notebook errore: " + tab.statusText());
                runWithoutSavedRows(tab, top);
            });
        });
    }

    /** Con «Righe salvate» già a 0, la cella eseguita mostra comunque tutte le righe lette. */
    private void runWithoutSavedRows(NotebookTab tab, CellView.Sql top) {
        tab.savedRowsBox().getValueFactory().setValue(0);
        tab.run(top);
        waitFor(() -> !tab.isRunning(), 20, () -> {
            check(top.result().rows().size() == 3 && !top.result().truncated(),
                    "righe a schermo eseguendo con «Righe salvate» a 0: " + top.result());
            tab.saveTo(file).thenAccept(ok -> {
                Notebook.Cell saved = savedTop();
                check(saved != null && saved.result().rows().isEmpty() && saved.result().rowCount() == 3,
                        "file eseguendo con «Righe salvate» a 0: " + saved);
                fewerRows(tab, top);
            });
        });
    }

    /** «Righe salvate» vale per i risultati che ci sono già, e una query cambiata si vede. */
    private void fewerRows(NotebookTab tab, CellView.Sql top) {
        CellView.Chart chart = (CellView.Chart) tab.views().stream().filter(CellView.Chart.class::isInstance)
                .findFirst().orElseThrow();
        String ran = I18n.t("notebook.result.outdated");
        // Scritto nel campo senza uscirne, come chi preme subito Ctrl+S.
        tab.savedRowsBox().getEditor().setText("1");
        tab.saveTo(file).thenAccept(ok -> {
            Notebook.Cell saved = savedTop();
            check(saved != null && saved.result().rows().size() == 1 && saved.result().rowCount() == 3,
                    "righe nel file dopo «Righe salvate» a 1: " + saved);
            check(top.result().rows().size() == 3, "le righe a schermo restano: " + top.result().rows().size());
            check(summary(top).contains(I18n.t("notebook.result.saved", 1)), "riga sopra il risultato: " + summary(top));
            check(!chart.outdated() && !summary(top).contains(ran), "segnalata una query non cambiata: " + summary(top));
            String text = top.editor.text();
            top.editor.area().replaceText("SELECT 42 AS prova;");
            check(chart.outdated() && summary(top).contains(ran), "query cambiata non segnalata: " + summary(top));
            snapshot.accept(stage, base + "-notebook-superato.png");
            tab.savedRowsBox().getValueFactory().setValue(0);
            tab.saveTo(file).thenAccept(ok2 -> {
                Notebook.Cell changed = savedTop();
                check(changed != null && changed.result().rows().isEmpty() && changed.outdated(),
                        "file con la query cambiata: " + changed);
                top.editor.area().replaceText(text);
                check(!chart.outdated() && !summary(top).contains(ran), "testo tornato com'era: " + summary(top));
                changeConnection(tab, top, chart);
            });
        });
    }

    /** Cambiare la connessione toglie il vecchio risultato anche dai grafici e dalle variabili. */
    private void changeConnection(NotebookTab tab, CellView.Sql top, CellView.Chart chart) {
        CellView.Sql detail = tab.views().stream().filter(CellView.Sql.class::isInstance)
                .map(CellView.Sql.class::cast).filter(c -> c.label().equals("primo")).findFirst().orElseThrow();
        ConnectionProfile other = sqlite.withId("altra-sede").withName("Altra sede");
        chart.panel.configure(ChartKind.LINE, "nome", List.of("ordini"), Aggregation.SUM);
        Notebook.ChartSpec choices = chart.spec();
        int before = tab.executions();
        top.connection.setValue(other);
        Notebook.Cell saved = tab.notebook().cell("top").orElseThrow();
        check(other.id().equals(saved.connection().id()) && saved.result() == null, "risultato trasferito: " + saved);
        check(top.result() == null && chart.panel.chart() == null, "risultato o grafico della vecchia connessione");
        check(choices.equals(chart.spec()), "cambio di connessione: perse le scelte del grafico");
        tab.run(detail);
        waitFor(() -> !tab.isRunning(), 20, () -> {
            check(tab.executions() == before && detail.result() != null
                    && I18n.t("notebook.var.noRow", "${top.nome}", "top").equals(detail.result().error()),
                    "la variabile usa ancora il vecchio risultato: " + detail.result());
            tab.markSaved();
            titles();
        });
    }

    private static String summary(CellView.Sql cell) {
        return ((javafx.scene.control.Label) cell.lookup(".nb-summary")).getText();
    }

    private Notebook.Cell savedTop() {
        try {
            return NotebookFile.read(file).cell("top").orElse(null);
        } catch (Exception e) {
            fail("file riletto: " + e);
            return null;
        }
    }

    /** Senza file la linguetta e la domanda alla chiusura seguono il titolo mentre si scrive. */
    private void titles() {
        for (String name : List.of("Ordini", "Offerte")) {
            NotebookTab tab = newNotebook.get();
            tab.title().setText("");
            for (char c : name.toCharArray()) {
                tab.title().appendText(String.valueOf(c));
            }
            check(tab.getText().equals(name + " •") && tab.closingName().equals(name), "linguetta: " + tab.getText());
            if (name.equals("Ordini")) {
                tab.markSaved();
                continue;
            }
            Path other = work.resolve("altro.deernb");
            tab.saveTo(other).thenAccept(ok -> {
                tab.title().appendText(" nuove");
                check(tab.getText().equals("altro.deernb •"), "linguetta dopo il salvataggio: " + tab.getText());
                tab.markSaved();
                end();
            });
        }
    }

    private List<String> menuTexts() {
        List<String> out = new ArrayList<>();
        if (stage.getScene().getRoot().lookup(".menu-bar") instanceof MenuBar bar) {
            for (MenuItem i : bar.getMenus().getFirst().getItems()) {
                out.add(i.getText());
            }
        }
        return out;
    }

    private void waitFor(BooleanSupplier done, double seconds, Runnable then) {
        long deadline = System.nanoTime() + (long) (seconds * 1e9);
        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            if (done.getAsBoolean()) {
                then.run();
            } else if (System.nanoTime() > deadline) {
                fail("tempo scaduto");
                end();
            } else {
                later(0.2, poll[0]);
            }
        };
        later(0.3, poll[0]);
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE notebook problema: " + what);
    }

    private void end() {
        try {
            Masking.setPatterns(sqlite.id(), List.of());
        } catch (Exception e) {
            failures.add("maschera: " + e);
        }
        System.out.println("SMOKE notebook: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
