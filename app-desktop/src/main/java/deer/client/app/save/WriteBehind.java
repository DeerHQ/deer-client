package deer.client.app.save;

import deer.client.app.automation.FileQueue;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BinaryOperator;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Le scritture che partono da sole, fuori dal thread JavaFX: chi chiede
 * legge il suo stato sul thread JavaFX e lo consegna qui.
 *
 * <ul>
 * <li>Ogni file ha la sua {@link FileQueue}, finché ha qualcosa da
 * scrivere: le scritture arrivano nell'ordine delle richieste, e un file fermo
 * non ferma gli altri.</li>
 * <li>Per ogni file c'è al più una scrittura in corso e una in attesa per chi
 * la chiede. Una sua richiesta nuova prende il posto di quella in attesa: si
 * scrive lo stato più recente e un file fermo non accumula salvataggi. Le
 * richieste di due schede sullo stesso file non si uniscono: il testo di
 * ognuna arriva al suo lavoro, che confronta il file prima di scriverlo.</li>
 * <li>I passi di {@link FileTurns} non sono sostituibili: non prendono il
 * posto di nessuno e nessuno prende il loro. Una richiesta nuova non unisce,
 * non sposta e non toglie le scritture in coda prima di un passo, e neanche
 * {@link #cancelAutomatic}: il passo legge ciò che c'era quando è stato
 * chiesto.</li>
 * <li>Ciò che non è ancora sul file si può rileggere con {@link #pending}.</li>
 * </ul>
 */
public final class WriteBehind {
    /**
     * Come si scrive un valore.
     *
     * @param <T> il valore
     */
    @FunctionalInterface
    public interface Writer<T> {
        /** @return falso se il file aveva già quel contenuto e non è stato toccato */
        boolean write(T value) throws IOException;
    }

    /**
     * L'esito di una scrittura.
     *
     * @param value il valore che è sul file
     * @param changed falso se il file lo aveva già
     */
    public record Written<T>(T value, boolean changed) {}

    private enum Work { SAVE, CHANGE, READ }

    /** Un lavoro in attesa o in corso. */
    private static final class Slot<T> {
        T value;
        Writer<? super T> writer;
        /** Chi l'ha chiesta, e se l'ha chiesta solo senza che l'utente lo volesse. */
        Object owner;
        boolean automatic = true;
        /** I passi di {@link FileTurns} non sono sostituibili. */
        Work work;
        final CompletableFuture<Written<T>> done = new CompletableFuture<>();
    }

    private static final class Target {
        /** Il filo del file, finché ha qualcosa da scrivere. */
        final FileQueue queue = new FileQueue("deer-save");
        Slot<?> running;
        /** Nell'ordine delle richieste, una per chi chiede. */
        final List<Slot<?>> waiting = new ArrayList<>();
    }

    private final Map<Path, Target> targets = new HashMap<>();
    /** I salvataggi di documento con un esito ancora da applicare; solo sul thread dell'interfaccia. */
    final Set<DocumentSaving<?>> documents = new java.util.LinkedHashSet<>();
    /** Errori già consegnati da DocumentSaving, sul thread dell'interfaccia. */
    long documentFailures;

    /**
     * Chiede di scrivere {@code value} su {@code file}.
     *
     * @param owner chi chiede, per {@link #cancelAutomatic}
     * @param automatic vero se l'utente non l'ha chiesto
     * @param merge il valore in attesa e quello nuovo danno quello da scrivere
     * @return l'esito; è lo stesso future per le richieste riunite in una scrittura sola
     */
    public <T> CompletableFuture<Written<T>> submit(Path file, T value, Writer<? super T> writer,
            Object owner, boolean automatic, BinaryOperator<T> merge) {
        return enqueue(file, value, writer, owner, automatic, merge, Work.SAVE);
    }

    /** Un passo non sostituibile: va in coda senza togliere niente, e niente lo toglie. */
    <T> CompletableFuture<Written<T>> append(Path file, T value, Writer<? super T> writer, boolean readOnly) {
        return enqueue(file, value, writer, new Object(), false, (old, next) -> next,
                readOnly ? Work.READ : Work.CHANGE);
    }

    @SuppressWarnings("unchecked")
    private synchronized <T> CompletableFuture<Written<T>> enqueue(Path file, T value, Writer<? super T> writer,
            Object owner, boolean automatic, BinaryOperator<T> merge, Work work) {
        Target target = targets.computeIfAbsent(key(file), k -> new Target());
        Slot<T> slot = null;
        List<Slot<?>> replaced = new ArrayList<>();
        // Ciò che sta prima di un passo resta com'è: il passo deve vederlo.
        int from = target.waiting.size();
        while (from > 0 && target.waiting.get(from - 1).work == Work.SAVE) {
            from--;
        }
        for (Slot<?> waiting : work == Work.SAVE ? target.waiting.subList(from, target.waiting.size())
                : List.<Slot<?>>of()) {
            // Un altro genere di contenuto per lo stesso file (per esempio settings.json aperto e salvato
            // nell'editor) non si unisce: vale quello nuovo.
            if (waiting.value.getClass() != value.getClass()) {
                replaced.add(waiting);
            } else if (waiting.owner == owner) {
                slot = (Slot<T>) waiting;
            }
        }
        target.waiting.removeAll(replaced);
        if (slot != null) {
            slot.value = merge.apply(slot.value, value);
            // L'ultima richiesta si scrive per ultima.
            target.waiting.remove(slot);
            target.waiting.add(slot);
        } else {
            slot = new Slot<>();
            slot.value = value;
            slot.owner = owner;
            slot.work = work;
            target.waiting.add(slot);
            Path name = key(file);
            target.queue.submit(() -> {
                runNext(name, target);
                return null;
            });
        }
        slot.writer = writer;
        slot.automatic &= automatic;
        replaced.forEach(old -> old.done.cancel(false));
        return slot.done;
    }

    /** Come {@link #submit} per uno stato intero: il più recente vale. */
    public <T> CompletableFuture<Written<T>> save(Path file, T value, Writer<? super T> writer) {
        return submit(file, value, writer, this, true, (old, next) -> next);
    }

    private void runNext(Path name, Target target) {
        Slot<?> slot;
        synchronized (this) {
            slot = target.waiting.isEmpty() ? null : target.waiting.removeFirst();
            target.running = slot;
        }
        if (slot != null) {
            run(slot);
        }
        synchronized (this) {
            target.running = null;
            if (target.waiting.isEmpty() && targets.get(name) == target) {
                targets.remove(name);
                // Senza aspettare: siamo nel suo filo, che finisce dopo questo lavoro.
                target.queue.close(Duration.ZERO);
            }
        }
    }

    private static <T> void run(Slot<T> slot) {
        try {
            boolean changed = slot.writer.write(slot.value);
            slot.done.complete(new Written<>(slot.value, changed));
        } catch (Throwable e) {
            slot.done.completeExceptionally(e);
        }
    }

    /** Per ogni file, l'esito dell'ultima scrittura di contenuto chiesta e non ancora tolta dalla coda. */
    synchronized Map<Path, CompletableFuture<?>> lastWrites() {
        Map<Path, CompletableFuture<?>> last = new HashMap<>();
        targets.forEach((file, target) -> Stream
                .concat(target.waiting.reversed().stream(), Stream.ofNullable(target.running))
                .filter(slot -> slot.work == Work.SAVE).findFirst().ifPresent(slot -> last.put(file, slot.done)));
        return last;
    }

    /** Il valore più recente chiesto per il file e non ancora scritto del tutto. */
    public synchronized <T> Optional<T> pending(Path file, Class<T> type) {
        Target target = targets.get(key(file));
        if (target == null) {
            return Optional.empty();
        }
        // I passi di FileTurns non sono contenuto del file.
        Slot<?> slot = target.waiting.reversed().stream().filter(s -> s.work == Work.SAVE).findFirst().orElse(null);
        if (slot == null) {
            slot = target.running;
        }
        return slot == null || slot.work != Work.SAVE || slot.done.isCompletedExceptionally() || !type.isInstance(slot.value)
                ? Optional.empty() : Optional.of(type.cast(slot.value));
    }

    /** I file con un contenuto di quel genere ancora da scrivere, in ordine di percorso. */
    public List<Path> unfinished(Class<?> type) {
        return unfinished(slot -> type.isInstance(slot.value));
    }

    /** I file con scritture ancora in corso o in coda, anche dietro una lettura. */
    public List<Path> unfinishedWrites() {
        return unfinished(slot -> slot.work != Work.READ);
    }

    private synchronized List<Path> unfinished(Predicate<Slot<?>> wanted) {
        List<Path> files = new ArrayList<>();
        targets.forEach((file, target) -> {
            if (Stream.concat(Stream.ofNullable(target.running), target.waiting.stream())
                    .anyMatch(slot -> !slot.done.isDone() && wanted.test(slot))) {
                files.add(file);
            }
        });
        Collections.sort(files);
        return files;
    }

    /**
     * Toglie la scrittura in attesa per il file, se è automatica e l'ha chiesta
     * solo {@code owner}. Una scrittura già cominciata finisce, e resta quella
     * prima di un passo di {@link FileTurns}.
     */
    public void cancelAutomatic(Path file, Object owner) {
        List<Slot<?>> dropped = new ArrayList<>();
        synchronized (this) {
            Target target = targets.get(key(file));
            if (target != null) {
                int from = target.waiting.size();
                while (from > 0 && target.waiting.get(from - 1).work == Work.SAVE) {
                    from--;
                }
                target.waiting.subList(from, target.waiting.size()).stream()
                        .filter(s -> s.automatic && s.owner == owner).forEach(dropped::add);
                target.waiting.removeAll(dropped);
            }
        }
        dropped.forEach(slot -> slot.done.cancel(false));
    }

    /**
     * Aspetta le scritture chieste per il file, al massimo per il tempo dato.
     *
     * @return falso se qualcuna non è finita
     */
    public boolean await(Path file, Duration limit) {
        Path name = key(file);
        return await(() -> {
            Target target = targets.get(name);
            return target == null ? List.of() : List.of(target);
        }, limit, slot -> true);
    }

    /**
     * Aspetta tutte le scritture chieste, al massimo per il tempo dato. Un
     * errore di scrittura non è un'attesa: la scrittura è finita.
     *
     * @return falso se qualcuna non è finita
     */
    public boolean drain(Duration limit) {
        return drain(limit, Set.of());
    }

    /**
     * Come {@link #drain(Duration)}, senza aspettare i file di {@code except},
     * come li dà {@link #unfinished}: neanche le loro richieste successive.
     */
    public boolean drain(Duration limit, Set<Path> except) {
        return drain(limit, except, slot -> true);
    }

    /** Aspetta le scritture, comprese quelle in coda dietro una lettura. */
    public boolean drainWrites(Duration limit, Set<Path> except) {
        return drain(limit, except, slot -> slot.work != Work.READ);
    }

    private boolean drain(Duration limit, Set<Path> except, Predicate<Slot<?>> wanted) {
        return await(() -> targets.entrySet().stream().filter(e -> !except.contains(e.getKey()))
                .map(Map.Entry::getValue).toList(), limit, wanted);
    }

    private boolean await(java.util.function.Supplier<List<Target>> files, Duration limit, Predicate<Slot<?>> wanted) {
        long end = System.nanoTime() + limit.toNanos();
        while (true) {
            List<CompletableFuture<?>> open = new ArrayList<>();
            synchronized (this) {
                for (Target target : files.get()) {
                    Stream.concat(Stream.ofNullable(target.running), target.waiting.stream())
                            .filter(wanted).forEach(slot -> open.add(slot.done));
                }
            }
            if (open.isEmpty()) {
                return true;
            }
            long left = end - System.nanoTime();
            if (left <= 0) {
                return false;
            }
            try {
                if (open.stream().allMatch(CompletableFuture::isDone)) {
                    // Scritte, ma il loro filo non le ha ancora tolte.
                    Thread.sleep(1);
                } else {
                    CompletableFuture.allOf(open.toArray(CompletableFuture[]::new)).get(left, TimeUnit.NANOSECONDS);
                }
            } catch (ExecutionException | java.util.concurrent.CancellationException e) {
                // L'errore arriva a chi ha chiesto la scrittura.
            } catch (TimeoutException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }
}
