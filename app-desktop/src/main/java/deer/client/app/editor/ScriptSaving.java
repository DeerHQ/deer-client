package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.shell.ScriptEncoding;
import deer.client.app.save.WriteBehind;
import deer.client.transfer.PartialFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * I salvataggi dello script di una scheda. Il testo si legge sul thread
 * JavaFX, quando il salvataggio è chiesto; il file si scrive fuori, con
 * {@link WriteBehind}. Tutti i metodi si chiamano sul thread JavaFX.
 *
 * <p>Il file della scheda cambia solo quando la scrittura di «Salva con nome»
 * riesce, come prima: intanto quello chiesto è la {@link #destination()}, dove
 * vanno i salvataggi a mano, e il salvataggio automatico aspetta.
 *
 * <p>Di ogni file la scheda ricorda com'era quando lo ha letto o scritto
 * ({@link FileStamp}). Il lavoro in coda confronta subito prima di
 * scrivere: un file cambiato da fuori non si sovrascrive senza il sì
 * dell'utente. Tra il confronto e la scrittura resta il tempo di leggere e
 * riscrivere il file: un cambio arrivato proprio lì non si vede. Le impronte si
 * calcolano fuori dal thread JavaFX.
 */
final class ScriptSaving {
    /** La scheda. */
    interface View {
        /** Il testo di adesso, per intero. */
        String text();

        /**
         * Una scrittura è riuscita.
         *
         * @param file il file della scheda da adesso
         * @param upToDate vero se il file ha il testo mostrato
         */
        void saved(Path file, boolean upToDate);

        /** Una scrittura non riuscita. */
        void failed(Path target, Throwable error);

        /**
         * Il file è cambiato da fuori e non è stato scritto.
         *
         * @param missing vero se non c'è più
         * @param news falso se questo cambio è già stato detto
         * @param asks vero se segue la domanda di {@link #overwrite}
         */
        void changedOutside(Path target, boolean missing, boolean news, boolean asks);

        /** Chiede all'utente se scrivere lo stesso sul file cambiato da fuori, o se ricrearlo. */
        boolean overwrite(Path target, boolean missing);

        /**
         * Il file non si riesce a leggere per confrontarlo: il salvataggio automatico non lo ha scritto.
         *
         * @param news falso se è già stato detto
         */
        void unreadable(Path target, Throwable error, boolean news);

        /**
         * Il salvataggio automatico non è riuscito a scrivere, e al prossimo giro riprova.
         *
         * @param news falso se lo stesso errore sullo stesso file è già stato detto
         */
        void unwritten(Path target, Throwable error, boolean news);
    }

    /**
     * Il testo da scrivere.
     *
     * @param onlyIfDifferent un file che lo ha già non si tocca
     * @param chosen il file è stato scelto nel selettore, che ha già chiesto se sostituirlo
     * @param approved l'impronta del file cambiato da fuori che l'utente ha detto di sovrascrivere, o
     *     {@code null}
     */
    record Script(String text, boolean onlyIfDifferent, boolean chosen, String approved) {}

    /** Come si guarda il file prima di scriverlo. */
    @FunctionalInterface
    interface Probe {
        FileStamp.Found read(Path file) throws IOException;
    }

    /** Il confronto non si è potuto fare: non si è scritto. */
    private static final class Unreadable extends IOException {
        private static final long serialVersionUID = 1L;

        Unreadable(IOException cause) {
            super(cause.getMessage(), cause);
        }
    }

    /** Il file non è come la scheda lo conosce: non si è scritto. */
    private static final class ChangedOutside extends IOException {
        private static final long serialVersionUID = 1L;
        /** L'impronta trovata. */
        final String found;

        ChangedOutside(String found) {
            // Il percorso lo dice già chi mostra l'errore: qui solo il motivo.
            super(I18n.t("save.external.reason"));
            this.found = found;
        }
    }

    /** Una scrittura chiesta e non ancora applicata alla scheda. */
    private static final class Request {
        Path target;
        long number;
        boolean explicit;
        final CompletableFuture<Boolean> done = new CompletableFuture<>();
    }

    private final WriteBehind writes;
    private final Executor ui;
    private final View view;
    private final Map<CompletableFuture<WriteBehind.Written<Script>>, Request> open = new LinkedHashMap<>();
    private Path file;
    private long requests;
    /** L'ultima richiesta riuscita: una più vecchia che finisce dopo non cambia più il file. */
    private long applied;
    /** Com'era ogni file della scheda; la aggiorna anche il lavoro in coda, dal suo filo. */
    private final Map<Path, FileStamp.Known> known = new ConcurrentHashMap<>();
    private final Executor background;
    /** Il cambio da fuori già detto, e la domanda ancora senza risposta. */
    private String reported;
    private CompletableFuture<Boolean> asking;
    /** Sostituibile dalle prove, per un file che non si legge. */
    Probe probe = FileStamp::read;

    /**
     * @param background dove calcolare le impronte
     * @param content il testo letto da {@code file}; si ignora senza file
     */
    ScriptSaving(WriteBehind writes, Executor ui, Executor background, View view, Path file, String content) {
        this.writes = writes;
        this.ui = ui;
        this.background = background;
        this.view = view;
        this.file = file;
        if (file != null) {
            compute(FileStamp.Known.of(content == null ? "" : content));
        }
    }

    /** Ricorda com'era {@link #file} e ne chiede il calcolo in sottofondo. */
    private void compute(FileStamp.Known stamp) {
        known.put(key(file), stamp);
        background.execute(stamp::get);
    }

    /**
     * La scheda viene da una sessione: il file può non essere quello che aveva.
     *
     * @param stamp {@link #stamp()} di allora; vuoto nelle sessioni scritte senza impronta
     * @param unsaved vero se il testo non era nel file
     * @param text il testo della sessione
     */
    void restore(String stamp, boolean unsaved, String text) {
        if (file != null) {
            // Prende il posto di quella del costruttore, anche se quella è ancora in calcolo.
            compute(stamp != null && !stamp.isBlank() ? FileStamp.Known.ready(stamp)
                    : unsaved ? FileStamp.Known.ready(FileStamp.UNKNOWN)
                    : FileStamp.Known.ofLines(text == null ? "" : text));
        }
    }

    /**
     * Com'era il file di {@link #destination()}, per la sessione; vuoto se non si è mai visto o se
     * l'impronta non è ancora pronta. Con il vuoto il ripristino non sovrascrive un file diverso dal
     * testo (vedi {@link #restore}). Non aspetta e non calcola.
     */
    String stamp() {
        Path destination = destination();
        FileStamp.Known stamp = destination == null ? null : known.get(key(destination));
        return stamp == null ? "" : stamp.ifReady();
    }

    Path file() {
        return file;
    }

    /**
     * La scheda senza file prende quello appena creato, vuoto.
     *
     * @return falso se ha già un file, o se se ne sta salvando uno
     */
    boolean adopt(Path created) {
        if (destination() != null) {
            return false;
        }
        file = created;
        compute(FileStamp.Known.of(""));
        return true;
    }

    /**
     * Il file, o una cartella che lo contiene, è stato rinominato o eliminato dall'app. La scheda
     * segue il nome nuovo, con ciò che ricorda del file: un cambio da fuori si vede ancora. Eliminato, la
     * scheda resta senza file, così chi riusa il nome non la ritrova.
     *
     * @param from il percorso di prima
     * @param to quello nuovo, o {@code null} se è stato eliminato
     * @return vero se il file della scheda stava lì
     */
    boolean relocate(Path from, Path to) {
        // Una scrittura già finita e non ancora applicata riporterebbe la scheda al percorso di prima.
        settle();
        Path source = key(from);
        if (file == null || !key(file).startsWith(source)) {
            return false;
        }
        cancelAutomatic();
        FileStamp.Known stamp = known.get(key(file));
        // L'impronta di prima resta: una scrittura già cominciata sul vecchio percorso si ferma, non lo ricrea.
        file = to == null ? null : to.resolve(source.relativize(key(file)));
        if (file != null && stamp != null) {
            known.put(key(file), stamp);
        }
        if (file == null) {
            reported = null;
        }
        return true;
    }

    /** Dove l'utente sta salvando: il file chiesto per ultimo a mano, o quello della scheda. */
    Path destination() {
        return open.values().stream().filter(r -> r.explicit && r.number > applied)
                .max(Comparator.comparingLong(r -> r.number)).map(r -> r.target).orElse(file);
    }

    /** Il salvataggio a mano su {@code target}; il future è vero se il file è stato scritto. */
    CompletableFuture<Boolean> save(Path target) {
        return request(target, true, false, false, null);
    }

    /** «Salva con nome»: come {@link #save}, ma sostituire il file l'ha già chiesto il selettore. */
    CompletableFuture<Boolean> saveAs(Path target) {
        return request(target, true, false, true, null);
    }

    /**
     * Salva se il file non ha già il testo della scheda: «Salva tutto»
     * ({@code explicit}) e il salvataggio automatico. Il file si legge fuori dal
     * thread JavaFX, nello stesso lavoro che lo scrive. «Salva tutto» è chiesto a
     * mano: va dove l'utente sta salvando, e un «Salva con nome» successivo non lo
     * toglie dalla coda.
     */
    CompletableFuture<Boolean> saveIfChanged(boolean explicit) {
        return request(explicit ? destination() : file, explicit, true, false, null);
    }

    private CompletableFuture<Boolean> request(Path target, boolean explicit, boolean onlyIfDifferent,
            boolean chosen, String approved) {
        Path destination = destination();
        if (target == null || (!explicit && !target.equals(destination))) {
            // Un «Salva con nome» in corso: il file di prima non si scrive più da sé.
            return CompletableFuture.completedFuture(false);
        }
        if (explicit && file != null && !target.equals(file)) {
            writes.cancelAutomatic(file, this);
        }
        if (file != null) {
            ScriptEncoding.follow(file, target);
        }
        CompletableFuture<WriteBehind.Written<Script>> written = writes.submit(target,
                new Script(view.text(), onlyIfDifferent, chosen, approved), script -> write(target, script), this,
                !explicit, (old, next) -> new Script(next.text(), old.onlyIfDifferent() && next.onlyIfDifferent(),
                        old.chosen() || next.chosen(), next.approved() != null ? next.approved() : old.approved()));
        Request request = open.get(written);
        boolean first = request == null;
        if (first) {
            request = new Request();
            open.put(written, request);
        }
        request.target = target;
        request.number = ++requests;
        request.explicit |= explicit;
        if (first) {
            written.whenComplete((w, e) -> ui.execute(() -> apply(written)));
        }
        return request.done;
    }

    /** Toglie il salvataggio automatico in attesa per il file della scheda. */
    void cancelAutomatic() {
        if (file != null) {
            writes.cancelAutomatic(file, this);
        }
    }

    /** Applica alla scheda gli esiti già arrivati, senza aspettare il turno sul thread JavaFX. */
    void settle() {
        for (CompletableFuture<WriteBehind.Written<Script>> written : List.copyOf(open.keySet())) {
            if (written.isDone()) {
                apply(written);
            }
        }
    }

    private void apply(CompletableFuture<WriteBehind.Written<Script>> written) {
        Request request = open.remove(written);
        if (request == null) {
            return;
        }
        WriteBehind.Written<Script> result;
        try {
            result = written.join();
        } catch (CancellationException e) {
            request.done.complete(false);
            return;
        } catch (CompletionException e) {
            if (e.getCause() instanceof ChangedOutside changed) {
                conflict(request, changed.found);
                return;
            }
            // Chiesto a mano è un salvataggio fallito come gli altri; da solo si dice senza finestre.
            if (e.getCause() instanceof Unreadable unreadable && !request.explicit) {
                boolean news = !Unreadable.class.getName().equals(reported);
                reported = Unreadable.class.getName();
                view.unreadable(request.target, unreadable.getCause(), news);
                request.done.complete(false);
                return;
            }
            Throwable error = e.getCause() instanceof Unreadable ? e.getCause().getCause() : e.getCause();
            if (!request.explicit) {
                // Una finestra a ogni giro del timer coprirebbe l'editor.
                String what = request.target + "\n" + error;
                boolean news = !what.equals(reported);
                reported = what;
                view.unwritten(request.target, error, news);
                request.done.complete(false);
                return;
            }
            view.failed(request.target, error);
            request.done.complete(false);
            return;
        }
        if (request.number > applied) {
            applied = request.number;
            file = request.target;
            reported = null;
            view.saved(file, view.text().equals(result.value().text()));
        }
        request.done.complete(result.changed());
    }

    private void conflict(Request request, String found) {
        // Un file che la scheda ha già lasciato con «Salva con nome»: non c'è più niente da decidere.
        if (request.number < applied || !request.target.equals(destination())) {
            request.done.complete(false);
            return;
        }
        boolean missing = FileStamp.MISSING.equals(found);
        boolean news = !found.equals(reported);
        reported = found;
        view.changedOutside(request.target, missing, news, request.explicit);
        if (!request.explicit) {
            request.done.complete(false);
            return;
        }
        // Non qui dentro: settle() può girare mentre si salva la sessione o si chiude.
        ui.execute(() -> ask(request, found, missing));
    }

    private void ask(Request request, String found, boolean missing) {
        if (asking != null && !asking.isDone()) {
            // La stessa domanda è già aperta: vale quella risposta.
            asking.thenAccept(request.done::complete);
            return;
        }
        if (!request.target.equals(destination())) {
            request.done.complete(false);
            return;
        }
        asking = request.done;
        if (!view.overwrite(request.target, missing)) {
            request.done.complete(false);
            return;
        }
        // Il sì vale per la versione vista: se il file cambia ancora, si chiede di nuovo. L'impronta
        // della scheda cambia solo quando la scrittura riesce.
        CompletableFuture<Boolean> retry = request(request.target, true, false, false, found);
        asking = null;
        retry.thenAccept(request.done::complete);
    }

    /** Sul filo del file, subito prima di scrivere: il confronto e la scrittura. */
    private boolean write(Path target, Script script) throws IOException {
        Path name = key(target);
        FileStamp.Known before = script.chosen() ? null : known.get(name);
        String expected = before == null ? null : before.get();
        String stamp = FileStamp.of(script.text());
        if (expected != null || script.onlyIfDifferent()) {
            FileStamp.Found found;
            try {
                found = probe.read(target);
            } catch (IOException e) {
                throw new Unreadable(e);
            }
            if (found != null && stamp.equals(found.stamp())) {
                // Il file ha già questo testo: chiunque l'abbia scritto, non si perde niente.
                if (script.onlyIfDifferent()) {
                    known.put(name, FileStamp.Known.ready(stamp));
                    return false;
                }
            } else if (found != null && expected != null && !found.matches(expected)
                    && !found.stamp().equals(script.approved())) {
                throw new ChangedOutside(found.stamp());
            }
        }
        ScriptEncoding encoding = ScriptEncoding.forWrite(target);
        // Accanto, e al suo posto solo intero: una scrittura fermata a metà lascia lo script di prima.
        PartialFile partial = PartialFile.of(target);
        try {
            Files.write(partial.path(), encoding.encode(script.text()));
            partial.keep();
        } catch (IOException | RuntimeException e) {
            partial.discard();
            throw e;
        }
        known.put(name, FileStamp.Known.ready(stamp));
        return true;
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }
}
