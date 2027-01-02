package deer.client.app.tools;

import deer.client.analysis.quality.QualitySettings;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.automation.FileQueue;
import deer.client.app.notes.NoteBook;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.objects.ConnectionFilter;
import deer.client.app.objects.NavigatorStore;
import deer.client.connections.ConnectionImport;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Apre una cartella con {@code deer-client.project.json}: importa le
 * connessioni condivise passando dalla stessa revisione di un'importazione
 * (i campi che eseguono qualcosa entrano solo con una scelta esplicita), una
 * volta sola per id; applica i filtri del navigator e, se l'utente vuole,
 * usa la cartella degli script e quella delle regole di qualità dei dati del
 * progetto; lega le connessioni del progetto al suo file delle note sugli
 * oggetti ({@code deer-client.notes.json}). Il file di progetto non si scrive
 * mai; le password restano nell'archivio di ciascuno.
 *
 * <p>Dalle finestre i file si leggono e si scrivono in una {@code FileQueue}
 * e le domande si fanno sul thread dell'interfaccia: l'apertura è a
 * passi, alternati tra i due.
 */
public final class ProjectOpen {
    private ProjectOpen() {}

    /**
     * L'esito.
     *
     * @param imported le connessioni aggiunte
     * @param skipped i nomi delle connessioni già presenti, che non si toccano
     * @param filters quanti filtri del navigator sono stati applicati
     * @param scripts la cartella degli script scelta, o null
     * @param quality la cartella delle regole di qualità scelta, o null
     * @param notes ciò che l'utente deve sapere
     */
    public record Outcome(List<ConnectionProfile> imported, List<String> skipped, int filters, Path scripts,
            Path quality, List<String> notes) {}

    /**
     * Ciò che l'apertura usa dell'applicazione.
     *
     * @param connections le connessioni, sicure tra thread
     * @param knownDriver dice se un driver è installato
     * @param config la cartella della configurazione
     * @param scriptsFolder la cartella degli script in uso
     * @param useScriptsFolder la cambia; si chiama sul thread dell'interfaccia
     */
    record Services(ConnectionStore connections, Predicate<String> knownDriver, Path config,
            Supplier<Path> scriptsFolder, Consumer<Path> useScriptsFolder) {
        static Services of(AppContext app) {
            return new Services(app.connections(), id -> app.plugins().byId(id).isPresent(),
                    app.platform().directories().config(), app::scriptsFolder,
                    dir -> app.updateSettings(app.settings().withScriptsFolder(dir.toString())));
        }
    }

    /**
     * Le domande all'utente, sul thread dell'interfaccia.
     *
     * @param chooser per le connessioni con campi da confermare
     * @param useScripts se usare la cartella degli script del progetto
     * @param useQuality se usare la cartella delle regole del progetto
     */
    record Questions(Function<ConnectionImport.Candidate, ConnectionImportDialog.Choice> chooser,
            Predicate<Path> useScripts, Predicate<Path> useQuality) {}

    /** Il progetto letto, prima delle domande sulle connessioni. */
    private record Read(ProjectFile project, List<ConnectionImport.Candidate> candidates) {}

    /** Il progetto con le risposte sulle connessioni. */
    private record Chosen(Read read, Map<String, ConnectionImportDialog.Choice> choices) {}

    /** Ciò che è già scritto, e la cartella degli script da proporre, o null. */
    private record Imported(String name, Outcome outcome, Path scripts, Path quality) {}

    /**
     * Con le finestre: chiede per i campi da confermare e per la cartella degli
     * script, poi riassume. Si chiama dal thread dell'interfaccia e non
     * aspetta: il future finisce dopo il riassunto.
     */
    public static CompletableFuture<Outcome> show(AppContext app, Path folder) {
        Questions ask = new Questions(ConnectionImportDialog::ask,
                dir -> Fx.confirm(I18n.t("project.title"), I18n.t("project.useScripts", dir)),
                dir -> Fx.confirm(I18n.t("project.title"), I18n.t("project.useQuality", dir)));
        var style = Automation.of(app).files().submit(() -> ProjectFile.read(folder).style());
        return open(Automation.of(app).files(), Services.of(app), folder, ask, Fx::later)
                .thenApplyAsync(done -> {
                    summary(done.name(), done.outcome());
                    // Il file è già stato letto dalla stessa coda.
                    style.thenAcceptAsync(s -> s.offer(app), Fx::later);
                    return done.outcome();
                }, Fx::later);
    }

    /** L'esito col nome del progetto, per il riassunto. */
    record Opened(String name, Outcome outcome) {}

    /** I passi dell'apertura: i file nella coda, le domande su {@code ui}. */
    static CompletableFuture<Opened> open(FileQueue files, Services services, Path folder, Questions ask,
            Executor ui) {
        return files.submit(() -> read(services, ProjectFile.read(folder)))
                .thenApplyAsync(read -> choose(services, read, ask), ui)
                .thenCompose(chosen -> files.submit(() -> importChosen(services, chosen)))
                .thenComposeAsync(done -> {
                    Path scripts = scripts(services, done, ask);
                    Path quality = done.quality() != null && ask.useQuality().test(done.quality())
                            ? done.quality() : null;
                    Outcome o = done.outcome();
                    Outcome all = new Outcome(o.imported(), o.skipped(), o.filters(), scripts, quality, o.notes());
                    String name = done.name();
                    return files.submit(() -> {
                        setQuality(services, quality);
                        return new Opened(name, all);
                    });
                }, ui);
    }

    private static void summary(String name, Outcome o) {
        StringBuilder text = new StringBuilder(I18n.t("project.summary", name, o.imported().size(),
                o.skipped().size(), o.filters()));
        if (o.scripts() != null) {
            text.append("\n").append(I18n.t("project.scriptsSet", o.scripts()));
        }
        if (o.quality() != null) {
            text.append("\n").append(I18n.t("project.qualitySet", o.quality()));
        }
        if (!o.notes().isEmpty()) {
            text.append("\n\n").append(String.join("\n", o.notes()));
        }
        text.append("\n\n").append(I18n.t("project.readOnly"));
        Fx.info(I18n.t("project.title"), text.toString());
    }

    /**
     * Senza finestre, tutto sul thread che chiama: {@code chooser} decide per le
     * connessioni con campi da confermare, {@code useScripts} se usare la
     * cartella degli script. Le regole di qualità del progetto non si adottano.
     */
    public static Outcome run(AppContext app, ProjectFile project,
            Function<ConnectionImport.Candidate, ConnectionImportDialog.Choice> chooser, Predicate<Path> useScripts)
            throws IOException {
        return run(app, project, chooser, useScripts, dir -> false);
    }

    /**
     * Senza finestre, come sopra; {@code useQuality} dice se leggere e
     * scrivere le regole di qualità dei dati nella cartella del progetto.
     */
    public static Outcome run(AppContext app, ProjectFile project,
            Function<ConnectionImport.Candidate, ConnectionImportDialog.Choice> chooser, Predicate<Path> useScripts,
            Predicate<Path> useQuality) throws IOException {
        Services services = Services.of(app);
        Questions ask = new Questions(chooser, useScripts, useQuality);
        Imported done = importChosen(services, choose(services, read(services, project), ask));
        Path scripts = scripts(services, done, ask);
        Path quality = done.quality() != null && useQuality.test(done.quality()) ? done.quality() : null;
        setQuality(services, quality);
        Outcome o = done.outcome();
        return new Outcome(o.imported(), o.skipped(), o.filters(), scripts, quality, o.notes());
    }

    private static Read read(Services services, ProjectFile project) throws IOException {
        Path tmpDir = Files.createTempDirectory("deer-client-progetto");
        try {
            Path tmp = project.connectionsFile(tmpDir);
            try {
                return new Read(project, services.connections().readImport(tmp, services.knownDriver()));
            } finally {
                Files.deleteIfExists(tmp);
            }
        } finally {
            Files.deleteIfExists(tmpDir);
        }
    }

    private static Set<String> existing(Services services) {
        return services.connections().all().stream().map(ConnectionProfile::id).collect(Collectors.toSet());
    }

    private static Chosen choose(Services services, Read read, Questions ask) {
        Set<String> existing = existing(services);
        Map<String, ConnectionImportDialog.Choice> choices = new LinkedHashMap<>();
        for (ConnectionImport.Candidate c : read.candidates()) {
            if (!existing.contains(c.profile().id()) && c.importable() && c.risky()) {
                choices.put(c.profile().id(), ask.chooser().apply(c));
            }
        }
        return new Chosen(read, choices);
    }

    /** Importa, applica i filtri e lega le note. */
    private static Imported importChosen(Services services, Chosen answers) throws IOException {
        ProjectFile project = answers.read().project();
        List<ConnectionImport.Candidate> candidates = answers.read().candidates();
        // Si rilegge qui: tra le domande e questo passo può essere arrivata la stessa connessione.
        Set<String> existing = existing(services);
        List<ConnectionProfile> chosen = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String> noteLinks = new ArrayList<>();
        for (ConnectionImport.Candidate c : candidates) {
            String id = c.profile().id();
            if (existing.contains(id)) {
                skipped.add(c.profile().name());
                if (c.importable() && services.connections().byId(id).filter(c.profile()::equals).isPresent()
                        && ObjectNotes.project(id).isEmpty()) {
                    noteLinks.add(id);
                }
                continue;
            }
            if (!c.importable()) {
                notes.add(I18n.t("project.rejected", c.profile().name()));
                continue;
            }
            // Senza risposta non si tiene niente di ciò che esegue qualcosa.
            ConnectionImportDialog.Choice choice = c.risky()
                    ? answers.choices().getOrDefault(c.profile().id(), ConnectionImportDialog.Choice.SKIP)
                    : ConnectionImportDialog.Choice.KEEP;
            if (choice == ConnectionImportDialog.Choice.SKIP) {
                continue;
            }
            chosen.add(choice == ConnectionImportDialog.Choice.KEEP ? c.kept() : c.stripped());
            for (ConnectionImport.Removed r : c.removed()) {
                notes.add(c.profile().name() + ": " + ConnectionImportDialog.describe(new ConnectionImport.Candidate(
                        c.profile(), List.of(), List.of(r), null)).strip());
            }
        }
        List<ConnectionProfile> imported = services.connections().importProfiles(chosen);
        int filters = 0;
        NavigatorStore store = NavigatorStore.open(services.config());
        for (ConnectionProfile p : imported) {
            ConnectionFilter f = project.filters().get(p.id());
            if (f != null && !f.isEmpty()) {
                store.setFilter(p.id(), f);
                filters++;
            }
        }
        // Collega le nuove connessioni o quelle uguali ancora senza progetto.
        noteLinks.addAll(imported.stream().map(ConnectionProfile::id).toList());
        if (!noteLinks.isEmpty()) {
            ObjectNotes.linkProject(project.folder(), noteLinks);
            notes.add(I18n.t("project.notes", NoteBook.PROJECT_FILE));
        }
        Path scripts = project.scripts().filter(Files::isDirectory).orElse(null);
        Path quality = project.quality().filter(Files::isDirectory).orElse(null);
        if (quality != null && quality.equals(new QualitySettings(services.config()).folder())) {
            quality = null;
        }
        return new Imported(project.name(), new Outcome(imported, skipped, filters, null, null, notes), scripts,
                quality);
    }

    /** Propone la cartella degli script e, se l'utente vuole, la usa. Sul thread dell'interfaccia. */
    private static Path scripts(Services services, Imported done, Questions ask) {
        Path dir = done.scripts();
        if (dir == null || dir.equals(services.scriptsFolder().get()) || !ask.useScripts().test(dir)) {
            return null;
        }
        services.useScriptsFolder().accept(dir);
        return dir;
    }

    private static void setQuality(Services services, Path folder) throws IOException {
        if (folder != null) {
            new QualitySettings(services.config()).setFolder(folder);
        }
    }
}
