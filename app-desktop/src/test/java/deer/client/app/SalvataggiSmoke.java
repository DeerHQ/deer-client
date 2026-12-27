package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.core.JsonFileStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Il modo «salvataggi»: i salvataggi di script, sessione e preferenze
 * con i loro file fermi, nell'app vera. Gli script fermi sono FIFO, che non si
 * scrivono finché nessuno le legge; sessione e preferenze sono fermate con una
 * scrittura che aspetta davanti alle altre. Poi i file cambiati da fuori, con il timer vero della finestra.
 * Alla fine chiude finestra e applicazione con uno script fermo. Serve {@code mkfifo}: Linux e macOS.
 *
 * <p>Ciò che deve succedere da sé (un salvataggio, un avviso, un testo arrivato)
 * si aspetta, con un limite largo: con la macchina ferma per qualche secondo un
 * tempo fisso scadeva prima dell'esito.
 *
 * <p>La prova non resta appesa: una finestra che non aspettava la fa fallire con
 * il suo testo, come un'eccezione sul thread JavaFX, e oltre
 * {@link #LIMIT_MINUTES} minuti esce dicendo dove è ferma.
 */
final class SalvataggiSmoke {
    /** Oltre questo tempo i file si sbloccano da soli: il thread JavaFX li stava aspettando. */
    private static final int EXPIRY_SECONDS = 60;
    private static final int LIMIT_MINUTES = 5;
    private static final String WORKSPACE = "salvataggi";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final Runnable done;
    private final List<String> failures = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicBoolean expired = new AtomicBoolean();
    /** Ciò che arriva alle due FIFO dei primi salvataggi. */
    private final Pipe first = new Pipe();
    private final Pipe second = new Pipe();
    /** Che cosa si sta aspettando: lo dice il limite di tempo. */
    private volatile String step = "avvio";
    private final PauseTransition watcher = new PauseTransition(javafx.util.Duration.millis(100));
    private final List<Window> seen = new ArrayList<>();
    /** La risposta alla prossima domanda, dato il suo testo; {@code null}: nessuna domanda è attesa. */
    private java.util.function.Function<String, ButtonType> onQuestion;
    /** Gli errori attesi finiscono qui; {@code null}: un errore è un fallimento. */
    private List<String> expectedErrors;
    private Path dir;
    private Path script;
    private Path other;
    private Path renamed;
    private SqlEditorTab tab;
    private SqlEditorTab moved;
    /** Lo script che, salvato dal timer, dice che un giro è passato. */
    private Path witness;

    SalvataggiSmoke(Stage stage, AppContext app, MainWindow window, Runnable done) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.done = done;
    }

    List<String> failures() {
        return failures;
    }

    void run() {
        guard();
        window.restoreWorkspace();
        // Prima gli script, i notebook e i modelli con i loro file fermi: chiude ciò che apre.
        new FileUtenteFinestreSmoke(app, window, answers -> onQuestion = answers, errors -> expectedErrors = errors,
                this::fail, what -> step = what, this::scripts).run();
    }

    private void scripts() {
        try {
            dir = Files.createTempDirectory("deer-salvataggi");
            script = Files.writeString(dir.resolve("fermo.sql"), "select 1;\n");
            other = Files.writeString(dir.resolve("da-spostare.sql"), "select 2;\n");
            renamed = dir.resolve("spostato.sql");
        } catch (IOException e) {
            fail("file di prova: " + e);
            done.run();
            return;
        }
        window.openFile(script);
        window.openFile(other);
        until("le due schede", () -> find(script) != null && find(other) != null, this::stall);
    }

    /** Ferma i file e fa tutto ciò che salva: il thread JavaFX deve restare libero. */
    private void stall() {
        tab = find(script);
        moved = find(other);
        try {
            Files.delete(script);
            fifo(script);
            fifo(renamed);
        } catch (IOException | InterruptedException e) {
            fail("mkfifo: " + e);
            done.run();
            return;
        }
        autoSaveEvery(1);
        hold(app.platform().directories().config().resolve("settings.json"));
        hold(app.platform().directories().data().resolve("session.json"));
        Thread.ofPlatform().daemon().start(() -> {
            try {
                if (!release.await(EXPIRY_SECONDS, TimeUnit.SECONDS)) {
                    expired.set(true);
                    unstall();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        tab.code().appendText("-- uno\n");
        timed("salvataggio dello spazio di lavoro", window::saveWorkspace);
        timed("salvataggio a mano", () -> tab.save(false));
        timed("salva tutto", window::saveAll);
        timed("preferenze", () -> app.updateSettings(app.settings()));
        timed("salva con nome", () -> moved.saveTo(renamed));
        check(other.equals(moved.file()) && renamed.equals(moved.destination()),
                "«Salva con nome» fermo: il file della scheda non deve cambiare prima della scrittura");
        // Dieci battute, una ogni 300 ms, mentre il salvataggio automatico chiede di salvare ogni secondo.
        type(10, () -> {
            check(tab.unsaved() && tab.getText().endsWith("•"), "la scheda risulta salvata con il file fermo");
            check(!expired.get(), "il thread JavaFX ha aspettato un file fermo");
            session(tab.code().getText());
            closeTheTab();
        });
    }

    /** «Non salvare» nella domanda sulle schede con modifiche. */
    private static ButtonType discard() {
        return new ButtonType(I18n.t("editor.unsaved.discard"));
    }

    private void type(int left, Runnable then) {
        if (left == 0) {
            later(2.0, then);
            return;
        }
        tab.code().appendText("-- battuta " + left + "\n");
        later(0.3, () -> type(left - 1, then));
    }

    /** La sessione ancora in scrittura si rilegge con il testo di adesso, da salvare. */
    private void session(String text) {
        window.saveWorkspace();
        WorkspaceState state = app.readWorkspace();
        WorkspaceState.Editor saved = state.editors().stream()
                .filter(e -> e.file().equals(script.toString())).findFirst().orElse(null);
        check(saved != null && saved.text().equals(text) && saved.unsaved(),
                "nella sessione manca il testo di adesso, segnato da salvare: " + saved);
        check(state.editors().stream().anyMatch(e -> e.file().equals(renamed.toString()) && e.unsaved()),
                "nella sessione «Salva con nome» in corso non punta al file nuovo");
    }

    /** La scheda si chiude con la scrittura in coda: chiede conferma, e la scrittura arriva lo stesso. */
    private void closeTheTab() {
        String last = tab.code().getText();
        check(!app.writes().drain(Duration.ofMillis(200)), "alla chiusura: le scritture ferme risultano finite");
        boolean[] asked = new boolean[1];
        onQuestion = text -> {
            asked[0] = true;
            return discard();
        };
        check(window.closeTab(tab), "la scheda non si chiude");
        onQuestion = null;
        check(asked[0], "chiusa con la scrittura in coda senza chiedere");
        check(!expired.get(), "il thread JavaFX ha aspettato un file fermo alla chiusura");
        unstall();
        until("le scritture dopo lo sblocco", () -> app.writes().drain(Duration.ZERO) && moved.file().equals(renamed),
                () -> arrived(last));
    }

    private void arrived(String last) {
        // Una FIFO consegna a chi legge: le letture arrivano nelle liste dopo le scritture. Poi ancora un
        // attimo, per contare anche ciò che non doveva arrivare.
        until("l'ultimo testo alle due FIFO", () -> first.text().endsWith(last)
                && second.text().equals("select 2;\n"), () -> later(1.0, () -> {
            // La FIFO può consegnare due scritture in una lettura: ognuna comincia con la prima riga dello script.
            String all = first.text();
            int count = all.split("select 1;", -1).length - 1;
            check(all.endsWith(last), "al file fermo non è arrivato per ultimo l'ultimo testo: " + all);
            // Quella in corso quando il file si è fermato e, dietro, una sola con lo stato più recente.
            check(count >= 1 && count <= 2, "salvataggi accumulati sul file fermo: " + count);
            check(second.text().equals("select 2;\n"), "«Salva con nome»: " + second.text());
            check(!moved.unsaved() && moved.getText().equals("spostato.sql"),
                    "«Salva con nome» riuscito: scheda " + moved.getText());
            try {
                check(Files.readString(other).equals("select 2;\n"), "il file di prima è stato riscritto");
            } catch (IOException e) {
                fail(String.valueOf(e));
            }
            System.out.println("SMOKE salvataggi: scritture arrivate al file fermo=" + count);
            restored();
        }));
    }

    /** Una sessione con un testo mai arrivato al file: la scheda torna da salvare. */
    private void restored() {
        autoSaveEvery(0);
        Path crashed;
        try {
            crashed = Files.writeString(dir.resolve("arresto.sql"), "vecchio\n");
            MainWindowExtras.workspaces(app).write(WORKSPACE, new WorkspaceState(List.of(new WorkspaceState.Editor(
                    "arresto.sql", "", "nuovo\n", crashed.toString(), "", true),
                    new WorkspaceState.Editor("mai salvato", "", "select 512;\n", ""),
                    new WorkspaceState.Editor("vuoto", "", " \n", "")), 0));
        } catch (IOException e) {
            fail(String.valueOf(e));
            done.run();
            return;
        }
        check(window.switchWorkspace(WORKSPACE), "non si cambia workspace");
        until("la scheda ripristinata", () -> find(crashed) != null, () -> {
            SqlEditorTab back = find(crashed);
            check(back.code().getText().equals("nuovo\n") && back.unsaved() && back.getText().endsWith("•"),
                    "ripristino: la scheda non è da salvare");
            // Una sessione senza l'impronta del file, come quelle delle prime versioni: non si sa se il
            // file è cambiato, quindi «Salva» chiede.
            startAnswering();
            withoutFile();
            reply = ButtonType.OK;
            back.save(false);
            until("il salvataggio dopo il ripristino", () -> !back.unsaved(), () -> {
                check(questions.size() == 1, "sessione di prima: «Salva» non ha chiesto: " + questions);
                reply = ButtonType.CANCEL;
                questions.clear();
                try {
                    check(Files.readString(crashed).equals("nuovo\n"), "ripristino: file non scritto");
                } catch (IOException e) {
                    fail(String.valueOf(e));
                }
                check(window.switchWorkspace(""), "non si torna al predefinito");
                outsideClean();
            });
        });
    }

    /** Uno script senza file torna da salvare e chiudendolo si chiede; uno vuoto e una console no. */
    private void withoutFile() {
        SqlEditorTab text = titled("mai salvato");
        SqlEditorTab empty = titled("vuoto");
        check(text.unsaved() && text.getText().equals("mai salvato •"), "senza file: non è da salvare: "
                + text.getText());
        check(!empty.unsaved(), "un editor vuoto torna da salvare");
        check(!window.closeTab(text) && questions.size() == 1 && questions.getFirst().contains("mai salvato"),
                "senza file: chiuso senza chiedere: " + questions);
        reply = discard();
        check(window.closeTab(text), "senza file: con «Non salvare» non si chiude");
        questions.clear();
        empty.code().appendText("  ");
        check(window.closeTab(empty) && questions.isEmpty(), "un editor vuoto ha chiesto: " + questions);
        window.newConsole();
        SqlEditorTab console = (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
        console.code().appendText("select 1");
        check(window.closeTab(console) && questions.isEmpty(), "una console ha chiesto: " + questions);
        System.out.println("SMOKE salvataggi: script senza file provati");
    }

    private SqlEditorTab titled(String title) {
        return window.editorTabs().getTabs().stream().filter(SqlEditorTab.class::isInstance)
                .map(SqlEditorTab.class::cast).filter(t -> t.editorTitle().equals(title)).findFirst().orElseThrow();
    }

    // ------------------------------------------------ file cambiati da fuori

    /** Il pulsante con cui rispondere alle domande, e il testo di quelle arrivate. */
    private ButtonType reply = ButtonType.CANCEL;
    private final List<String> questions = new ArrayList<>();
    /** La scheda lasciata con il cambio da fuori fino alla chiusura dell'applicazione. */
    private Path conflicting;

    private void startAnswering() {
        onQuestion = text -> {
            questions.add(text);
            return reply;
        };
    }

    /** Una scheda senza modifiche: il timer della finestra non la scrive. */
    private void outsideClean() {
        Path file = newFile("pulita.sql");
        window.openFile(file);
        until("la scheda di pulita.sql", () -> find(file) != null, () -> {
            autoSaveEvery(1);
            write(file, "da fuori\n");
            later(2.5, () -> {
                SqlEditorTab t = find(file);
                check(read(file).equals("da fuori\n"), "scheda senza modifiche: file riscritto: " + read(file));
                check(!t.unsaved() && !banner(t, ""), "scheda senza modifiche: segnata o con l'avviso");
                window.saveAll();
                later(1.0, () -> {
                    check(read(file).equals("da fuori\n"), "«Salva tutto» ha scritto una scheda senza modifiche");
                    check(questions.isEmpty(), "domande per una scheda senza modifiche: " + questions);
                    outsideModified(file);
                });
            });
        });
    }

    /** Con modifiche: il timer non sovrascrive e lo dice una volta; «Salva tutto» e «Salva» chiedono. */
    private void outsideModified(Path file) {
        SqlEditorTab t = find(file);
        t.code().appendText("-- mio\n");
        write(file, "da fuori, ancora\n");
        afterAutoSave("l'avviso del cambio da fuori", () -> banner(t, "pulita.sql"), () -> {
            check(read(file).equals("da fuori, ancora\n"), "il timer ha sovrascritto il file cambiato da fuori");
            check(t.unsaved() && banner(t, "pulita.sql"), "manca l'avviso del cambio da fuori");
            check(said(t, "pulita.sql") == 1, "il cambio è stato detto " + said(t, "pulita.sql") + " volte");
            check(questions.isEmpty(), "il salvataggio automatico ha chiesto: " + questions);
            window.saveAll();
            until("la domanda di «Salva tutto»", () -> questions.size() == 1, () -> later(0.5, () -> {
                check(questions.getFirst().contains(file.toString()), "la domanda non nomina il file: " + questions);
                check(read(file).equals("da fuori, ancora\n") && t.unsaved(), "«Annulla» ha scritto");
                reply = ButtonType.OK;
                t.save(false);
                until("«Salva» con il sì", () -> !t.unsaved(), () -> {
                    check(read(file).equals(t.code().getText()), "«Salva» con il sì: " + read(file));
                    check(!banner(t, ""), "l'avviso resta dopo il salvataggio");
                    reply = ButtonType.CANCEL;
                    questions.clear();
                    vimQuit(file);
                });
            }));
        });
    }

    /** «:wq» con il file cambiato da fuori: chiede; con «no» la scheda resta. */
    private void vimQuit(Path file) {
        SqlEditorTab t = find(file);
        autoSaveEvery(0);
        t.code().appendText("-- vim\n");
        write(file, "da fuori prima di :wq\n");
        deer.client.app.editor.VimSmokeAccess.command(t, "wq");
        until("la domanda di «:wq»", () -> questions.size() == 1, () -> later(0.5, () -> {
            check(find(file) == t && t.unsaved(), "«:wq» con «Annulla» ha chiuso la scheda");
            check(read(file).equals("da fuori prima di :wq\n"), "«:wq» con «Annulla» ha scritto");
            String text = t.code().getText();
            reply = ButtonType.OK;
            deer.client.app.editor.VimSmokeAccess.command(t, "wq");
            until("«:wq» con il sì", () -> find(file) == null, () -> {
                check(read(file).equals(text), "«:wq» con il sì: " + read(file));
                reply = ButtonType.CANCEL;
                questions.clear();
                deleted();
            });
        }));
    }

    /** Un file tolto da fuori non si ricrea da solo. */
    private void deleted() {
        Path file = newFile("tolto.sql");
        window.openFile(file);
        until("la scheda di tolto.sql", () -> find(file) != null, () -> {
            SqlEditorTab t = find(file);
            autoSaveEvery(1);
            t.code().appendText("-- mio\n");
            delete(file);
            afterAutoSave("l'avviso del file cancellato", () -> banner(t, "tolto.sql"), () -> {
                check(!Files.exists(file), "il file cancellato è stato ricreato dal timer");
                check(t.unsaved() && banner(t, "tolto.sql"), "file cancellato: manca l'avviso");
                t.save(false);
                until("la domanda per il file cancellato", () -> questions.size() == 1, () -> later(0.5, () -> {
                    check(!Files.exists(file), "file cancellato ricreato con «Annulla»");
                    questions.clear();
                    secondWindow();
                }));
            });
        });
    }

    /** Due finestre sullo stesso file: il salvataggio dell'altra non si perde. */
    private void secondWindow() {
        Path file = newFile("due.sql");
        window.openFile(file);
        MainWindow extra = window.newWindow();
        extra.openFile(file);
        until("le due schede di due.sql", () -> find(file) != null && shows(extra, file), () -> {
            autoSaveEvery(0);
            SqlEditorTab here = find(file);
            SqlEditorTab there = (SqlEditorTab) extra.editorTabs().getSelectionModel().getSelectedItem();
            there.code().appendText("-- dall'altra finestra\n");
            there.save(false);
            until("il salvataggio nell'altra finestra", () -> !there.unsaved(), () -> {
                String theirs = read(file);
                autoSaveEvery(1);
                later(2.5, () -> {
                    check(read(file).equals(theirs) && !here.unsaved() && !banner(here, ""),
                            "due finestre, scheda senza modifiche: scritta o con l'avviso");
                    here.code().appendText("-- di qui\n");
                    secondWindowModified(file, theirs, here, extra);
                });
            });
        });
    }

    private void secondWindowModified(Path file, String theirs, SqlEditorTab here, MainWindow extra) {
        afterAutoSave("l'avviso nella seconda finestra", () -> banner(here, "due.sql"), () -> {
            check(read(file).equals(theirs), "il salvataggio dell'altra finestra è perso: " + read(file));
            check(here.unsaved() && banner(here, "due.sql"), "due finestre: manca l'avviso");
            check(extra.close(), "la finestra in più non si chiude");
            extra.stage().hide();
            check(window.closeTab(here) == false && questions.size() == 1, "chiusa senza chiedere");
            reply = discard();
            check(window.closeTab(here), "la scheda non si chiude");
            check(read(file).equals(theirs), "chiudendo la scheda il file è cambiato");
            reply = ButtonType.CANCEL;
            questions.clear();
            autoSaveInAnotherWindow();
        });
    }

    /** Il salvataggio automatico vale anche nelle finestre in più, con le stesse regole. */
    private void autoSaveInAnotherWindow() {
        autoSaveEvery(1);
        Path mine = newFile("altra-finestra.sql");
        Path clean = newFile("altra-pulita.sql");
        MainWindow extra = window.newWindow();
        extra.openFile(clean);
        until("altra-pulita.sql nella finestra in più", () -> shows(extra, clean), () -> {
            extra.openFile(mine);
            until("altra-finestra.sql nella finestra in più", () -> shows(extra, mine), () ->
                    autoSaveInAnotherWindow(extra, mine, clean));
        });
    }

    private void autoSaveInAnotherWindow(MainWindow extra, Path mine, Path clean) {
        SqlEditorTab untouched = find(extra, clean);
        SqlEditorTab there = find(extra, mine);
        there.code().appendText("-- di là\n");
        write(clean, "cambiato da fuori\n");
        afterAutoSave("il salvataggio automatico nella finestra in più", () -> !there.unsaved(), () -> {
            check(read(mine).endsWith("-- di là\n") && !there.unsaved(),
                    "finestra in più: lo script modificato non si è salvato da solo: " + read(mine));
            check(read(clean).equals("cambiato da fuori\n"), "finestra in più: scritta una scheda senza modifiche");
            write(mine, "di un altro\n");
            there.code().appendText("-- ancora\n");
            afterAutoSave("l'avviso nella finestra in più", () -> banner(there, "altra-finestra.sql"), () -> {
                check(read(mine).equals("di un altro\n") && there.unsaved() && banner(there, "altra-finestra.sql"),
                        "finestra in più: sovrascritto il file cambiato da fuori, o senza avviso");
                autoSaveEvery(0);
                untouched.code().appendText("-- spento\n");
                write(clean, "select 4;\n");
                later(2.0, () -> {
                    check(read(clean).equals("select 4;\n") && untouched.unsaved(),
                            "finestra in più: salvata con la preferenza spenta");
                    reply = discard();
                    check(extra.close(), "la finestra in più con schede da salvare non si chiude");
                    extra.stage().hide();
                    reply = ButtonType.CANCEL;
                    questions.clear();
                    System.out.println("SMOKE salvataggi: finestra in più provata");
                    unreadable();
                });
            });
        });
    }

    /**
     * Un file che non si riesce a leggere (qui un collegamento a se stesso, che ferma anche root): il timer
     * non lo scrive, lo dice una volta e non apre finestre.
     */
    private void unreadable() {
        Path file = newFile("illeggibile.sql");
        window.openFile(file);
        until("la scheda di illeggibile.sql", () -> find(file) != null, () -> {
            SqlEditorTab t = find(file);
            t.code().appendText("-- mio\n");
            delete(file);
            try {
                Files.createSymbolicLink(file, file);
            } catch (IOException e) {
                fail(String.valueOf(e));
            }
            autoSaveEvery(1);
            afterAutoSave("l'avviso del file illeggibile", () -> banner(t, "illeggibile.sql"), () -> {
                check(Files.isSymbolicLink(file), "il file che non si legge è stato sostituito");
                check(t.unsaved() && banner(t, "illeggibile.sql"), "file illeggibile: manca l'avviso");
                check(said(t, "illeggibile.sql ") == 1, "file illeggibile detto " + said(t, "illeggibile.sql ")
                        + " volte");
                check(questions.isEmpty(), "file illeggibile: il timer ha aperto finestre: " + questions);
                autoSaveEvery(0);
                reply = discard();
                check(window.closeTab(t), "la scheda non si chiude");
                reply = ButtonType.CANCEL;
                questions.clear();
                delete(file);
                unwritable();
            });
        });
    }

    /**
     * Un file che non si riesce a scrivere (qui una cartella al suo posto, che ferma anche root): un avviso
     * nella scheda con percorso e causa, nessuna finestra a ogni giro, e appena si può si salva.
     */
    private void unwritable() {
        Path file = newFile("non-scrivibile.sql");
        window.openFile(file);
        until("la scheda di non-scrivibile.sql", () -> find(file) != null, () -> {
            SqlEditorTab t = find(file);
            t.code().appendText("-- mio\n");
            delete(file);
            try {
                Files.createDirectory(file);
            } catch (IOException e) {
                fail(String.valueOf(e));
            }
            autoSaveEvery(1);
            afterAutoSave("l'avviso del file non scrivibile", () -> banner(t, file.toString()), () -> {
                check(t.unsaved() && banner(t, file.toString()), "file non scrivibile: manca l'avviso");
                check(said(t, file + " ") == 1, "file non scrivibile detto " + said(t, file + " ") + " volte");
                delete(file);
                write(file, "select 4;\n");
                until("il salvataggio dopo l'errore", () -> !t.unsaved(), () -> {
                    check(read(file).equals("select 4;\n-- mio\n"), "dopo l'errore il file ha " + read(file));
                    check(!banner(t, file.toString()), "dopo il salvataggio l'avviso resta");
                    autoSaveEvery(0);
                    window.closeTab(t);
                    delete(file);
                    session();
                });
            });
        });
    }

    /**
     * Testi non salvati che tornano con la sessione: quello del file fermo si salva ancora (con il
     * timer della finestra), quello del file cambiato ad applicazione chiusa no.
     */
    private void session() {
        autoSaveEvery(0);
        Path same = newFile("ritorna.sql");
        Path changed = newFile("ritorna-cambiato.sql");
        check(switchTo("da-fuori"), "non si cambia workspace");
        window.openFile(same);
        window.openFile(changed);
        // L'impronta si calcola in sottofondo: una sessione salvata prima che sia pronta non la porta, e al
        // ripristino il testo non si sovrascrive. La prova cambia workspace solo quando ci sono entrambe.
        until("le schede da ripristinare, con la loro impronta", () -> stamped(same) && stamped(changed), () -> {
            find(same).code().appendText("-- non salvato\n");
            find(changed).code().appendText("-- non salvato\n");
            String text = find(same).code().getText();
            // La sessione con tutte le schede aperte, come la lascerebbe una chiusura dell'applicazione.
            // Cambiando workspace le schede si chiudono una a una con le loro domande, e il salvataggio dei
            // 30 secondi, se scatta nel mezzo, riscrive il workspace di partenza con le sole rimaste: succede
            // anche su main, e qui non è ciò che si prova.
            window.saveWorkspace();
            WorkspaceState open;
            try {
                open = app.readWorkspace("da-fuori");
            } catch (IOException e) {
                fail(String.valueOf(e));
                done.run();
                return;
            }
            check(open.editors().stream().filter(e -> e.unsaved() && e.fileStamp().startsWith("sha256:")
                    && (e.file().equals(same.toString()) || e.file().equals(changed.toString()))).count() == 2,
                    "nella sessione mancano i testi non salvati con la loro impronta: " + open);
            check(switchTo(""), "non si torna al predefinito");
            app.writeWorkspace("da-fuori", open);
            check(read(same).equals("select 4;\n"), "cambiando workspace il file è stato scritto");
            write(changed, "cambiato mentre era chiusa\n");
            autoSaveEvery(1);
            check(switchTo("da-fuori"), "non si torna al workspace");
            until("il testo ripristinato sul file", () -> read(same).equals(text), () -> afterAutoSave(
                    "l'avviso del file cambiato ad applicazione chiusa",
                    () -> find(changed) != null && banner(find(changed), "ritorna-cambiato.sql"), () -> {
                SqlEditorTab back = find(changed);
                check(back != null && back.unsaved(), "ripristino: la scheda del file cambiato è salvata");
                window.editorTabs().getSelectionModel().select(back);
                later(0.5, () -> {
                    check(read(changed).equals("cambiato mentre era chiusa\n"),
                            "ripristino: sovrascritto il file cambiato ad applicazione chiusa");
                    check(banner(back, "ritorna-cambiato.sql"), "ripristino: manca l'avviso");
                    check(switchTo(""), "non si torna al predefinito");
                    leaveConflict();
                });
            }));
        });
    }

    /** Un cambio da fuori ancora aperto quando l'applicazione si chiude. */
    private void leaveConflict() {
        autoSaveEvery(0);
        conflicting = newFile("in-conflitto.sql");
        window.openFile(conflicting);
        until("la scheda di in-conflitto.sql", () -> find(conflicting) != null, () -> {
            find(conflicting).code().appendText("-- mio\n");
            write(conflicting, "di un altro\n");
            onQuestion = null;
            quitAndStay();
        });
    }

    private boolean stamped(Path file) {
        SqlEditorTab t = find(file);
        return t != null && !t.fileStamp().isEmpty();
    }

    /** Cambia workspace confermando la chiusura delle schede da salvare. */
    private boolean switchTo(String name) {
        reply = ButtonType.OK;
        boolean done = window.switchWorkspace(name);
        reply = ButtonType.CANCEL;
        questions.clear();
        return done;
    }

    /**
     * Aspetta che il salvataggio automatico abbia fatto ciò che deve, poi altri due giri del timer con le
     * loro scritture finite: ciò che non deve succedere, o deve succedere una volta sola, si controlla dopo.
     */
    private void afterAutoSave(String what, BooleanSupplier happened, Runnable then) {
        until(what, happened, () -> rounds(2, () -> until("le scritture dei giri del timer",
                // L'esito arriva alla scheda con un runLater, chiesto prima che la scrittura risulti finita.
                () -> app.writes().drain(Duration.ZERO), () -> later(0.1, then))));
    }

    /** {@code left} giri del timer: a ognuno uno script modificato di questa finestra torna salvato. */
    private void rounds(int left, Runnable then) {
        if (left == 0) {
            then.run();
            return;
        }
        if (witness == null) {
            witness = newFile("giro.sql");
        }
        Tab selected = window.editorTabs().getSelectionModel().getSelectedItem();
        window.openFile(witness);
        until("la scheda di giro.sql", () -> shows(window, witness), () -> {
            SqlEditorTab t = find(witness);
            window.editorTabs().getSelectionModel().select(selected);
            t.code().appendText("-- giro\n");
            until("un giro del salvataggio automatico", () -> !t.unsaved(), () -> rounds(left - 1, then));
        });
    }

    private void autoSaveEvery(int seconds) {
        Settings s = app.settings();
        Settings.Editor e = s.editor();
        app.updateSettings(s.withEditor(new Settings.Editor(e.fontFamily(), e.fontSize(), e.gridFontFamily(),
                e.gridFontSize(), seconds, e.autoCompletion())));
        window.restartScriptAutosave();
    }

    private Path newFile(String name) {
        Path file = dir.resolve(name);
        write(file, "select 4;\n");
        return file;
    }

    private void write(Path file, String text) {
        try {
            Files.writeString(file, text);
        } catch (IOException e) {
            fail(String.valueOf(e));
        }
    }

    private void delete(Path file) {
        try {
            Files.delete(file);
        } catch (IOException e) {
            fail(String.valueOf(e));
        }
    }

    private String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return "non si legge: " + e;
        }
    }

    /** Vero se la scheda mostra l'avviso del cambio da fuori con quel testo. */
    private static boolean banner(SqlEditorTab t, String text) {
        javafx.scene.Node banner = t.getContent() == null ? null : t.getContent().lookup("#external-change-banner");
        return banner instanceof javafx.scene.layout.HBox box && box.isVisible()
                && box.getChildren().getFirst() instanceof javafx.scene.control.Label label
                && label.getText().contains(text);
    }

    /** Quante righe dell'output della scheda nominano il file. */
    private static int said(SqlEditorTab t, String name) {
        // La zona dei risultati si costruisce dopo la scheda: qui serve adesso.
        t.mainResults();
        javafx.scene.control.TabPane bottom = (javafx.scene.control.TabPane) t.getContent().lookup(".results-tabs");
        for (Tab tab : bottom.getTabs()) {
            if (deer.client.app.ui.LateNodes.content(tab) instanceof javafx.scene.control.TextArea area
                    && area.getStyleClass().contains("output")) {
                return area.getText().split(java.util.regex.Pattern.quote(name), -1).length - 1;
            }
        }
        return -1;
    }

    /** Uscire con uno script fermo: l'app lo dice; «no» la lascia aperta e il testo arriva allo sblocco. */
    private void quitAndStay() {
        stalledSave("resta.sql", (file, editor) -> {
            List<String> asked = new ArrayList<>();
            long start = System.nanoTime();
            boolean closed = close(asked, () -> { }, ButtonType.CANCEL);
            long waited = (System.nanoTime() - start) / 1_000_000;
            System.out.println("SMOKE salvataggi: chiusura rifiutata dopo " + waited + " ms");
            check(!closed, "«no»: la finestra si è chiusa");
            check(asked.size() == 1 && asked.getFirst().contains(file.toString()),
                    "uscita con uno script fermo: la domanda non lo nomina: " + asked);
            check(stage.isShowing() && find(file) == editor && editor.unsaved(), "«no»: l'app non è rimasta com'era");
            released(file, editor, this::askAgain);
        });
    }

    /**
     * Il «sì» vale per i file elencati: se dopo si ferma anche la sessione, si
     * chiede di nuovo, nominando lei e non lo script già accettato.
     */
    private void askAgain() {
        stalledSave("seconda.sql", (file, editor) -> {
            Path session = app.platform().directories().data().resolve("session.json");
            CountDownLatch free = new CountDownLatch(1);
            List<String> asked = new ArrayList<>();
            boolean closed = close(asked, () -> slow(session, free), ButtonType.OK, ButtonType.CANCEL);
            check(!closed, "seconda domanda, «no»: la finestra si è chiusa");
            check(asked.size() == 2 && asked.getLast().contains(session.toString())
                    && !asked.getLast().contains(file.toString()),
                    "sessione ferma dopo il «sì»: manca la seconda domanda, con la sola sessione: " + asked);
            free.countDown();
            if (closed) {
                done.run();
                return;
            }
            released(file, editor, this::quitAnyway);
        });
    }

    /**
     * «Sì» esce senza aspettare ancora lo script; la sessione, chiesta dopo, si
     * aspetta: sul disco ha l'ultimo testo, da salvare.
     */
    private void quitAnyway() {
        stalledSave("lasciato.sql", (file, editor) -> {
            // Con un disco lento le scritture dei passi di prima possono essere ancora in coda, e il limite della
            // chiusura conterebbe anche loro: si aspettano, e di fermo resta solo lo script.
            java.util.Set<Path> stalled = java.util.Set.of(file.toAbsolutePath().normalize());
            until("le scritture dei passi di prima", () -> app.writes().drain(Duration.ZERO, stalled), () -> {
                Path session = app.platform().directories().data().resolve("session.json");
                List<String> asked = new ArrayList<>();
                CountDownLatch free = new CountDownLatch(1);
                // La sessione si rallenta di mezzo secondo, e il testo cambia mentre la domanda è aperta:
                // solo il salvataggio chiesto dopo il «sì» lo può portare sul disco.
                check(close(asked, () -> {
                    slow(session, free);
                    Thread.ofPlatform().daemon().start(() -> {
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        free.countDown();
                    });
                    editor.code().appendText("-- scritto mentre chiede\n");
                }, ButtonType.OK), "«sì»: la finestra non si chiude");
                check(asked.size() == 1, "«sì»: più di una domanda: " + asked);
                long start = System.nanoTime();
                app.close();
                long waited = (System.nanoTime() - start) / 1_000_000;
                System.out.println("SMOKE salvataggi: chiusura dell'applicazione dopo il «sì», " + waited + " ms");
                check(waited < 4000, "dopo il «sì» la chiusura ha aspettato ancora: " + waited + " ms");
                try {
                    WorkspaceState.Editor saved = new JsonFileStore<>(session, WorkspaceState.class).read()
                            .orElseThrow().editors().stream().filter(e -> e.file().equals(file.toString()))
                            .findFirst().orElse(null);
                    check(saved != null && saved.text().equals(editor.code().getText()) && saved.unsaved(),
                            "dopo il «sì» la sessione sul disco non ha l'ultimo testo, da salvare: " + saved);
                    // Il cambio da fuori ancora aperto: il file resta, e la sessione ricorda com'era.
                    check(read(conflicting).equals("di un altro\n"), "alla chiusura: sovrascritto il file in conflitto");
                    WorkspaceState.Editor open = new JsonFileStore<>(session, WorkspaceState.class).read()
                            .orElseThrow().editors().stream().filter(e -> e.file().equals(conflicting.toString()))
                            .findFirst().orElse(null);
                    check(open != null && open.unsaved() && open.text().endsWith("-- mio\n")
                            && open.fileStamp().startsWith("sha256:"), "sessione della scheda in conflitto: " + open);
                } catch (IOException e) {
                    fail(String.valueOf(e));
                }
                System.out.println("SMOKE salvataggi: problemi=" + failures);
                done.run();
            }, 600);
        });
    }

    /** Sblocca lo script fermo e controlla che il suo testo arrivi. */
    private void released(Path file, SqlEditorTab editor, Runnable then) {
        Pipe arrived = new Pipe();
        arrived.open(file);
        until("il testo di " + file.getFileName() + " dopo lo sblocco",
                () -> !editor.unsaved() && arrived.text().equals(editor.code().getText()), () -> later(1.0, () -> {
                    check(arrived.text().equals(editor.code().getText()), "«no»: testo arrivato " + arrived.text());
                    then.run();
                }));
    }

    /** Ferma un file di stato con una scrittura che aspetta {@code free}, davanti a quelle chieste dopo. */
    private void slow(Path file, CountDownLatch free) {
        CountDownLatch started = new CountDownLatch(1);
        app.writes().save(file, "lento", value -> {
            started.countDown();
            try {
                free.await(EXPIRY_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return false;
        });
        try {
            // Se non fosse cominciata, lo stato chiesto dopo prenderebbe il suo posto.
            check(started.await(10, TimeUnit.SECONDS), "la scrittura lenta non comincia");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Un file nuovo, aperto e poi fermo, con un salvataggio a mano in scrittura. */
    private void stalledSave(String name, java.util.function.BiConsumer<Path, SqlEditorTab> then) {
        Path file = dir.resolve(name);
        try {
            Files.writeString(file, "select 3;\n");
        } catch (IOException e) {
            fail(String.valueOf(e));
            done.run();
            return;
        }
        window.openFile(file);
        until("la scheda di " + name, () -> find(file) != null, () -> {
            SqlEditorTab editor = find(file);
            try {
                Files.delete(file);
                fifo(file);
            } catch (IOException | InterruptedException e) {
                fail("mkfifo: " + e);
                done.run();
                return;
            }
            editor.code().appendText("-- " + name + "\n");
            editor.save(false);
            then.accept(file, editor);
        });
    }

    /**
     * Chiude la finestra rispondendo alle domande nell'ordine di {@code answers},
     * di cui raccoglie il testo; {@code first} gira con la prima domanda aperta.
     */
    private boolean close(List<String> asked, Runnable first, ButtonType... answers) {
        onQuestion = text -> {
            asked.add(text);
            if (asked.size() == 1) {
                first.run();
            }
            return answers[Math.min(asked.size(), answers.length) - 1];
        };
        boolean closed = window.close();
        onQuestion = null;
        return closed;
    }

    private void hold(Path file) {
        app.writes().save(file, "fermo", value -> {
            try {
                release.await(EXPIRY_SECONDS + 30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return false;
        });
    }

    private void unstall() {
        release.countDown();
        first.open(script);
        second.open(renamed);
    }

    /**
     * Ciò che arriva a una FIFO. Il lettore la tiene aperta, in lettura e scrittura, per tutta la prova:
     * tra due scritture non c'è né una fine del file né un momento senza lettore. Chiudendo e riaprendo, la
     * scrittura successiva poteva aprirla in mezzo e finire in «Broken pipe».
     */
    private static final class Pipe {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final AtomicBoolean opened = new AtomicBoolean();

        void open(Path fifo) {
            if (!opened.compareAndSet(false, true)) {
                return;
            }
            Thread.ofPlatform().daemon().start(() -> {
                try (RandomAccessFile both = new RandomAccessFile(fifo.toFile(), "rw")) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = both.read(buffer)) >= 0) {
                        synchronized (this) {
                            bytes.write(buffer, 0, read);
                        }
                    }
                } catch (IOException e) {
                    System.out.println("SMOKE salvataggi ERRORE: lettura di " + fifo + ": " + e);
                }
            });
        }

        synchronized String text() {
            return bytes.toString(StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------ la prova non resta appesa

    private void guard() {
        Thread fx = Thread.currentThread();
        fx.setUncaughtExceptionHandler((t, e) -> {
            e.printStackTrace();
            abort("eccezione sul thread JavaFX: " + e);
        });
        Thread.ofPlatform().daemon().start(() -> {
            try {
                Thread.sleep(Duration.ofMinutes(LIMIT_MINUTES));
            } catch (InterruptedException e) {
                return;
            }
            for (StackTraceElement line : fx.getStackTrace()) {
                System.out.println("\tat " + line);
            }
            abort("oltre " + LIMIT_MINUTES + " minuti, ferma a: " + step);
        });
        watcher.setOnFinished(e -> {
            try {
                answerDialogs();
            } finally {
                watcher.playFromStart();
            }
        });
        watcher.play();
    }

    /** Esce subito con errore: senza aspettare il thread JavaFX, che può essere fermo. */
    private static void abort(String why) {
        System.out.println("SMOKE salvataggi ERRORE: " + why);
        System.out.println("SMOKE esito=FALLITO");
        System.out.flush();
        Runtime.getRuntime().halt(1);
    }

    /** Risponde alle domande attese; ogni altra finestra è un fallimento, con il suo testo, e si chiude. */
    private void answerDialogs() {
        // Su Windows una finestra si vede già mentre si apre, prima che showAndWait aspetti: chiusa lì,
        // l'attesa non finirebbe più.
        if (!javafx.application.Platform.isNestedLoopRunning()) {
            return;
        }
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w == stage || !w.isShowing() || seen.contains(w)
                    || !(w.getScene().getRoot() instanceof DialogPane pane)
                    // Con un disco lento l'app dice di aspettare, e finisce da sé: non è una domanda.
                    || ProvaFile.waiting(pane)) {
                continue;
            }
            seen.add(w);
            String text = pane.getContent() instanceof javafx.scene.control.TextArea area ? area.getText()
                    : pane.getContentText();
            boolean question = pane.lookupButton(ButtonType.CANCEL) != null;
            ButtonType answer;
            if (question && onQuestion != null) {
                answer = onQuestion.apply(text);
                if (answer == null) {
                    // Non ancora: si richiede al prossimo giro.
                    seen.remove(w);
                    return;
                }
            } else if (!question && expectedErrors != null) {
                expectedErrors.add(text);
                answer = pane.getButtonTypes().getFirst();
            } else {
                fail("finestra inattesa: «" + pane.getHeaderText() + "» " + text);
                answer = question ? ButtonType.CANCEL : pane.getButtonTypes().getFirst();
            }
            // I pulsanti che la finestra costruisce da sé si riconoscono dal testo.
            String wanted = answer.getText();
            ButtonType shown = pane.lookupButton(answer) != null ? answer : pane.getButtonTypes().stream()
                    .filter(t -> t.getText().equals(wanted)).findFirst().orElse(answer);
            if (pane.lookupButton(shown) instanceof Button button) {
                button.fire();
            } else {
                fail("la finestra «" + pane.getHeaderText() + "» non ha il pulsante " + answer.getText());
                w.hide();
            }
            return;
        }
    }

    private static void fifo(Path path) throws IOException, InterruptedException {
        if (new ProcessBuilder("mkfifo", path.toString()).inheritIO().start().waitFor() != 0) {
            throw new IOException("mkfifo " + path);
        }
    }

    /** Vero se la finestra mostra la scheda del file: si legge in sottofondo e arriva dopo. */
    private static boolean shows(MainWindow w, Path file) {
        SqlEditorTab t = find(w, file);
        return t != null && w.editorTabs().getSelectionModel().getSelectedItem() == t;
    }

    private SqlEditorTab find(Path file) {
        return find(window, file);
    }

    private static SqlEditorTab find(MainWindow w, Path file) {
        for (Tab t : w.editorTabs().getTabs()) {
            if (t instanceof SqlEditorTab e && file.equals(e.file())) {
                return e;
            }
        }
        return null;
    }

    private void timed(String what, Runnable action) {
        long start = System.nanoTime();
        action.run();
        System.out.println("SMOKE salvataggi: " + what + " con i file fermi, "
                + (System.nanoTime() - start) / 1_000_000 + " ms sul thread JavaFX");
    }

    private void until(String what, BooleanSupplier ready, Runnable then) {
        until(what, ready, then, 300);
    }

    private void until(String what, BooleanSupplier ready, Runnable then, int tries) {
        step = what;
        if (ready.getAsBoolean()) {
            then.run();
        } else if (tries == 0) {
            fail("non arriva: " + what);
            done.run();
        } else {
            later(0.1, () -> until(what, ready, then, tries - 1));
        }
    }

    private static void later(double seconds, Runnable action) {
        PauseTransition pause = new PauseTransition(javafx.util.Duration.seconds(seconds));
        // Fuori dal giro delle animazioni: la prova può aprire una finestra e aspettarla.
        pause.setOnFinished(e -> javafx.application.Platform.runLater(action));
        pause.play();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE salvataggi ERRORE: " + what);
    }
}
