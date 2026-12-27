package deer.client.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.ai.ContextItem;
import deer.client.app.ai.AiMeta;
import deer.client.app.ai.SchemaContexts;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.SchemaDocumentation;
import deer.client.app.navigator.NavValue;
import deer.client.app.notes.NoteBook;
import deer.client.app.notes.NoteDialog;
import deer.client.app.notes.NoteKey;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.privacy.Masking;
import deer.client.app.tools.ConnectionImportDialog;
import deer.client.app.tools.ProjectFile;
import deer.client.app.tools.ProjectOpen;
import deer.client.app.tools.SchemaDocDialog;
import deer.client.app.widgets.CompletionItem;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.TreeCell;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Il modo «note» di {@link UiSmoke}: le note sugli oggetti condivise nel
 * progetto. Apre una cartella di progetto con la connessione di prova (che
 * c'è già, quindi resta com'è ma si lega al progetto), scrive dalla finestra
 * la nota sulla colonna {@code ordini.importo}, la ritrova nel file del
 * progetto e, dopo un commit e un clone con Git, nella copia; poi la cerca
 * nel navigator (segno e suggerimento), nel completamento, nella
 * documentazione dello schema (Markdown e HTML) e nel contesto dell'AI, dove
 * la nota di una colonna mascherata non deve esserci.
 */
final class NoteSmoke {
    private static final String NOTE = "In euro, **IVA inclusa**.\n\nMai negativo: i resi stanno in `resi`.";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private Path project;

    NoteSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-note") : Path.of(home, "note");
            // Ogni giro parte da una cartella vuota: il repository Git della prova si rifà.
            if (Files.exists(work)) {
                try (var all = Files.walk(work)) {
                    for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        Files.delete(p);
                    }
                }
            }
            project = Files.createDirectories(work.resolve("progetto"));
            openProject();
        } catch (Exception e) {
            fail("progetto: " + e);
            end();
            return;
        }
        dialog();
    }

    /** Un progetto con la connessione di prova: c'è già, quindi non si importa ma si lega al progetto. */
    private void openProject() throws IOException {
        ObjectMapper json = JsonFileStore.newMapper();
        ObjectNode root = json.createObjectNode();
        root.put("format", 1);
        root.put("name", "Negozio");
        root.putArray("connections").add(json.valueToTree(profile));
        Files.writeString(project.resolve(ProjectFile.FILE), json.writeValueAsString(root));
        ProjectOpen.Outcome o = ProjectOpen.run(app, ProjectFile.read(project),
                c -> ConnectionImportDialog.Choice.SKIP, dir -> false);
        check(o.imported().isEmpty() && o.skipped().contains(profile.name()), "progetto: esito " + o);
        check(ObjectNotes.project(profile.id()).isPresent(), "progetto: connessione non legata");
        System.out.println("SMOKE note progetto: già presenti=" + o.skipped() + " legata="
                + ObjectNotes.project(profile.id()).isPresent());
    }

    // ------------------------------------------------------------------ finestra della nota

    private void dialog() {
        MetaNode importo = new MetaNode(MetaKind.COLUMN, "importo", null, null, "ordini", null, "REAL", true);
        NoteDialog d = NoteDialog.open(app, profile, importo);
        later(0.6, () -> {
            check(d.where().contains(NoteBook.PROJECT_FILE), "finestra: non dice il file del progetto: " + d.where());
            // SQLite non ha commenti sugli oggetti: la proposta del COMMENT non c'è.
            check(!d.offersComment(), "finestra: propone COMMENT su SQLite");
            d.textArea().setText(NOTE);
            later(0.3, () -> {
                snapshot(d.window().getScene(), base + "-dialog.png");
                d.pressSave();
                later(0.3, this::afterSave);
            });
        });
    }

    private void afterSave() {
        Path file = project.resolve(NoteBook.PROJECT_FILE);
        try {
            String text = Files.readString(file);
            check(text.contains("\"column\" : \"importo\"") && text.contains("IVA inclusa"),
                    "file del progetto senza la nota: " + text);
            System.out.println("SMOKE note file: " + file.getFileName() + " " + text.length() + " caratteri");
            // Le altre note della prova: la tabella e una colonna da mascherare.
            ObjectNotes.put(profile.id(), NoteKey.table("", "ordini"), "Un ordine per riga, mai cancellato.");
            ObjectNotes.put(profile.id(), NoteKey.column("", "clienti", "citta"), "Citta di residenza, dato personale.");
            Masking.setPatterns(profile.id(), List.of("*citta*"));
        } catch (IOException e) {
            fail("file: " + e);
        }
        git(file);
        untouched();
    }

    // ------------------------------------------------------------------ la nota cambiata da un altro

    private static final MetaNode CLIENTI = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", true);

    /** «Salva» su una finestra mai toccata lascia la nota scritta intanto da un'altra. */
    private void untouched() {
        NoteDialog d = NoteDialog.open(app, profile, CLIENTI);
        later(0.6, () -> {
            check(d.textArea().getText().isEmpty(), "conflitto: la nota di partenza non è vuota");
            elsewhere("303 clienti da verificare");
            d.pressSave();
            later(0.5, () -> {
                check(!d.showing(), "conflitto: la finestra non toccata non si chiude");
                check(current().equals("303 clienti da verificare"), "conflitto: la nota è «" + current() + "»");
                tooLong();
            });
        });
    }

    /** Una nota troppo lunga non si salva e la bozza resta nella finestra; poi il conflitto, da confermare. */
    private void tooLong() {
        NoteDialog d = NoteDialog.open(app, profile, CLIENTI);
        String draft = "x".repeat(NoteBook.MAX_NOTE_CHARS + 1);
        later(0.6, () -> {
            d.textArea().setText(draft);
            d.pressSave();
            later(0.6, () -> {
                check(press(javafx.scene.control.ButtonType.OK.getText()), "troppo lunga: nessun avviso");
                check(d.showing() && d.textArea().getText().equals(draft) && d.textArea().isEditable(),
                        "troppo lunga: la bozza si perde");
                d.textArea().setText("La mia versione");
                elsewhere("Arrivata intanto");
                d.pressSave();
                later(0.6, () -> conflict(d));
            });
        });
    }

    private void conflict(NoteDialog d) {
        javafx.stage.Window alert = javafx.stage.Window.getWindows().getLast();
        snapshot(alert.getScene(), base + "-conflitto.png");
        check(press(I18n.t("notes.keepEditing")), "conflitto: nessuna domanda");
        check(d.showing() && d.textArea().getText().equals("La mia versione"), "conflitto: la bozza si perde");
        check(current().equals("Arrivata intanto"), "conflitto: scritta senza conferma");
        later(0.3, () -> {
            d.pressSave();
            later(0.6, () -> {
                check(press(I18n.t("notes.replace")), "conflitto: la seconda volta non chiede");
                later(0.5, () -> {
                    check(!d.showing() && current().equals("La mia versione"), "conflitto: «Sostituisci» non salva");
                    System.out.println("SMOKE note conflitto: nota=" + current());
                    elsewhere("");
                    navigator();
                });
            });
        });
    }

    private String current() {
        return ObjectNotes.text(profile.id(), NoteKey.table("", "clienti"));
    }

    private void elsewhere(String text) {
        try {
            ObjectNotes.put(profile.id(), NoteKey.table("", "clienti"), text);
        } catch (IOException e) {
            fail("conflitto: " + e);
        }
    }

    /** Preme il pulsante della finestra aperta per ultima. */
    private static boolean press(String button) {
        Parent root = javafx.stage.Window.getWindows().getLast().getScene().getRoot();
        for (Node n : root.lookupAll(".button")) {
            if (n instanceof javafx.scene.control.Button b && button.equals(b.getText())) {
                b.fire();
                return true;
            }
        }
        return false;
    }

    /** Commit nel progetto e clone in un'altra cartella: la nota viaggia con Git. */
    private void git(Path file) {
        Path clone = work.resolve("clone");
        try {
            run(project, "git", "init", "-q");
            run(project, "git", "add", ProjectFile.FILE, NoteBook.PROJECT_FILE);
            run(project, "git", "-c", "user.name=smoke", "-c", "user.email=smoke@example.invalid", "commit", "-q",
                    "-m", "note");
            run(work, "git", "clone", "-q", project.toString(), clone.toString());
            NoteBook copy = NoteBook.read(clone.resolve(NoteBook.PROJECT_FILE));
            check(copy.get(profile.id(), NoteKey.column("", "ordini", "importo")).orElse("").contains("IVA inclusa"),
                    "git: la nota non arriva nel clone");
            System.out.println("SMOKE note git: clone con la nota="
                    + copy.get(profile.id(), NoteKey.column("", "ordini", "importo")).isPresent());
        } catch (IOException | InterruptedException e) {
            fail("git: " + e);
        }
    }

    private static void run(Path dir, String... command) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0) {
            throw new IOException(String.join(" ", command) + ": " + out.strip());
        }
    }

    // ------------------------------------------------------------------ navigator

    private void navigator() {
        Parent root = stage.getScene().getRoot();
        UiSmoke.expand(root, List.of("Prove", profile.name(), "Tabelle", "ordini", "Colonne"), 0, null, () ->
                later(0.8, () -> {
                    int marks = root.lookupAll(".nav-note-mark").size();
                    String tip = tooltip(root, "ordini");
                    String colTip = tooltip(root, "importo");
                    System.out.println("SMOKE note navigator: segni=" + marks + " suggerimento ordini="
                            + (tip != null && tip.contains("mai cancellato")) + " importo="
                            + (colTip != null && colTip.contains("IVA inclusa")));
                    check(marks >= 2, "navigator: segni " + marks);
                    check(tip != null && tip.contains("mai cancellato"), "navigator: suggerimento di ordini " + tip);
                    check(colTip != null && colTip.contains("IVA inclusa") && !colTip.contains("**"),
                            "navigator: suggerimento di importo " + colTip);
                    UiSmoke.snapshot(stage, base + "-navigator.png");
                    completion();
                }));
    }

    @SuppressWarnings("unchecked")
    private static String tooltip(Parent root, String label) {
        for (Node n : root.lookupAll(".tree-cell")) {
            if (n instanceof TreeCell<?> c && c.getItem() instanceof NavValue v && v.label().equals(label)) {
                return c.getTooltip() == null ? null : c.getTooltip().getText();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ completamento

    private void completion() {
        // Senza prefisso: con una sola proposta il completamento la inserirebbe senza aprire l'elenco.
        window.openEditor(profile, "SELECT  FROM ordini", false);
        later(1.0, () -> {
            SqlEditorTab tab = UiSmoke.editors(stage.getScene().getRoot()).getLast();
            tab.code().moveTo("SELECT ".length());
            tab.code().requestFocus();
            tab.complete();
        });
        later(2.5, () -> UiSmoke.editors(stage.getScene().getRoot()).getLast().complete());
        later(3.5, () -> {
            var list = UiSmoke.findPopupList();
            CompletionItem item = list == null ? null : list.getItems().stream()
                    .filter(i -> i instanceof CompletionItem c && c.label().equals("importo"))
                    .map(i -> (CompletionItem) i).findFirst().orElse(null);
            System.out.println("SMOKE note completamento: lista=" + (list == null ? "nessuna" : list.getItems().size()
                    + " " + list.getItems().stream().limit(5).map(i -> ((CompletionItem) i).label()).toList()));
            System.out.println("SMOKE note completamento: " + (item == null ? "nessuna proposta importo"
                    : item.detail() + " | nota=" + !item.note().isEmpty()));
            check(item != null && item.detail().contains("In euro, IVA inclusa.") && item.note().contains("resi"),
                    "completamento: nota assente");
            if (list != null && list.getScene() != null) {
                snapshot(list.getScene(), base + "-completion.png");
            }
            documentation();
        });
    }

    // ------------------------------------------------------------------ documentazione

    private void documentation() {
        SchemaDocDialog d = SchemaDocDialog.show(app, profile, null);
        waitFor(() -> d.schema() != null, 50, () -> {
            d.setFormat(SchemaDocumentation.Format.MARKDOWN);
            d.write(work.resolve("doc.md")).whenComplete((files, e) -> Platform.runLater(() -> {
                try {
                    check(e == null, "documentazione: " + e);
                    String md = Files.readString(work.resolve("doc.md"));
                    check(md.contains("In euro, **IVA inclusa**.<br>Mai negativo"), "documentazione: Markdown senza nota");
                    check(md.contains("> Un ordine per riga"), "documentazione: Markdown senza nota della tabella");
                } catch (IOException ex) {
                    fail("documentazione: " + ex);
                }
                d.setFormat(SchemaDocumentation.Format.HTML_FILE);
                d.write(work.resolve("doc.html")).whenComplete((f2, e2) -> Platform.runLater(() -> {
                    try {
                        String html = Files.readString(work.resolve("doc.html"));
                        check(html.contains("<td class=\"note\"><p>In euro, <strong>IVA inclusa</strong>.</p>"),
                                "documentazione: HTML senza nota");
                        System.out.println("SMOKE note documentazione: markdown e html con la nota; " + d.status());
                    } catch (IOException ex) {
                        fail("documentazione: " + ex);
                    }
                    UiSmoke.snapshot(d.stage(), base + "-doc.png");
                    d.stage().close();
                    ai();
                }));
            }));
        });
    }

    // ------------------------------------------------------------------ contesto dell'AI

    private void ai() {
        Fx.on(AiMeta.tableInfo(app, profile, null, "ordini").thenCombine(AiMeta.tableInfo(app, profile, null,
                "clienti"), List::of).thenCompose(infos -> SchemaContexts.tables(app, profile, infos))
                .thenApply(tables -> tables.stream().map(t -> ContextItem.table("SQLite", t).text())
                        .collect(java.util.stream.Collectors.joining("\n\n"))), text -> {
                            check(text.contains("-- note: In euro, **IVA inclusa**."), "AI: nota di importo assente");
                            check(text.contains("-- note: Un ordine per riga"), "AI: nota di ordini assente");
                            check(!text.contains("residenza"), "AI: la nota della colonna mascherata parte");
                            System.out.println("SMOKE note AI: nota importo=" + text.contains("IVA inclusa")
                                    + " nota mascherata=" + text.contains("residenza"));
                            try {
                                Files.writeString(work.resolve("contesto-ai.txt"), text);
                            } catch (IOException e) {
                                fail("AI: " + e);
                            }
                            end();
                        }, e -> {
                            fail("AI: " + e);
                            end();
                        });
    }

    // ------------------------------------------------------------------ aiuti

    private static void snapshot(Scene scene, String path) {
        WritableImage image = scene.snapshot(null);
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        try {
            ImageIO.write(out, "png", new File(path));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE note problema: " + what);
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
        } else if (tries <= 0) {
            fail("attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void end() {
        try {
            Masking.setPatterns(profile.id(), List.of());
        } catch (IOException e) {
            fail("mascheramento: " + e);
        }
        System.out.println("SMOKE note: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
