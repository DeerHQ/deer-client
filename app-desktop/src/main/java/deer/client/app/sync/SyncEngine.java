package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sync.SyncState.Conflict;
import deer.client.app.sync.SyncState.Kind;
import deer.client.app.sync.SyncState.Record;
import deer.client.app.sync.SyncState.Side;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * La sincronizzazione attraverso una cartella che qualcun altro tiene
 * allineata tra i computer: un repository Git, una cartella di Syncthing, una
 * cartella di rete. Nessun servizio di terzi: Deer Client legge e scrive solo
 * file.
 *
 * <p>Ogni computer scrive soltanto il suo file,
 * {@code deer-client-<id>.json}, con tutti i suoi elementi, l'ora dell'ultimo
 * cambiamento di ciascuno e gli elementi tolti. Così Git non ha conflitti di
 * fusione e Syncthing non crea copie in conflitto. Legge i file degli altri e
 * fonde elemento per elemento:
 *
 * <ul>
 *   <li>cambiato solo altrove: si prende;
 *   <li>cambiato solo qui: resta, e gli altri lo prenderanno;
 *   <li>cambiato da entrambe le parti: vince il più recente (last writer
 *       wins) e l'altra versione resta nell'elenco dei conflitti, da cui
 *       l'utente può riprenderla;
 *   <li>ogni voce dice quali versioni sostituisce sapendolo: due modifiche
 *       fatte senza vedersi sono un conflitto anche se ognuna è già stata
 *       pubblicata nella copia della cartella del suo computer;
 *   <li>una versione che arriva con un conflitto aperto non toglie
 *       dall'elenco quella ancora da scegliere: lo stesso elemento può avere
 *       più righe;
 *   <li>tolto altrove: qui non si toglie mai da solo, va nell'elenco;
 *   <li>una connessione che arriva con comandi, URL o query d'avvio nuovi va
 *       nell'elenco e si prende solo con conferma.
 * </ul>
 */
public final class SyncEngine {
    /** Il prefisso dei file della cartella. */
    public static final String FILE_PREFIX = "deer-client-";
    private static final Pattern FILE = Pattern.compile(
            "deer-client-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.json");

    /** Come scegliere in un conflitto. */
    public enum Resolution {
        /** La versione di questo computer di quando è nato il conflitto: vince anche sugli altri. */
        KEEP_LOCAL,
        /** La versione dell'altro computer. */
        TAKE_REMOTE
    }

    /**
     * L'esito di una sincronizzazione.
     *
     * @param applied gli elementi presi dagli altri computer
     * @param newConflicts i conflitti nuovi
     * @param conflicts tutti i conflitti da risolvere
     * @param machines i computer letti nella cartella (nome scelto o identificativo)
     * @param published gli elementi scritti nel file di questo computer
     * @param problems file che non si leggono, elementi che non si scrivono
     * @param categories le categorie cambiate su questo computer
     */
    public record Report(List<ProfileItem> applied, List<Conflict> newConflicts, List<Conflict> conflicts,
            List<String> machines, int published, List<String> problems, Set<ProfileCategory> categories) {}

    private record Remote(ProfileFile.Entry entry, String machine, String machineName) {}

    private final ProfileStores.Dirs dirs;
    private final Path folder;
    private final String machineName;
    private final char[] passphrase;
    private final int iterations;

    /**
     * @param dirs le cartelle di questa installazione
     * @param folder la cartella sincronizzata
     * @param machineName il nome di questo computer, come lo vedranno gli altri
     * @param passphrase la passphrase dei file della cartella, o {@code null} per file in chiaro; non viene copiata
     * @param iterations le iterazioni di PBKDF2 per i file cifrati
     */
    public SyncEngine(ProfileStores.Dirs dirs, Path folder, String machineName, char[] passphrase, int iterations) {
        this.dirs = dirs;
        this.folder = folder;
        this.machineName = machineName == null ? "" : machineName.strip();
        this.passphrase = passphrase;
        this.iterations = iterations;
    }

    /** Il file di questo computer nella cartella. */
    public static Path ownFile(Path folder, String machine) {
        return folder.resolve(FILE_PREFIX + machine + ".json");
    }

    /** Sincronizza, con l'ora di adesso. */
    public Report sync() throws IOException {
        return sync(System.currentTimeMillis());
    }

    /**
     * Sincronizza: legge gli elementi di qui e i file degli altri, prende ciò
     * che è cambiato altrove, annota i conflitti, scrive il file di questo
     * computer e lo stato.
     *
     * @param now l'ora da dare ai cambiamenti trovati qui, in millisecondi
     */
    public Report sync(long now) throws IOException {
        if (!Files.isDirectory(folder)) {
            throw new IOException(I18n.t("profile.sync.folderMissing", String.valueOf(folder.getFileName())));
        }
        SyncState state = SyncState.loadForSync(dirs.data());
        Path own = ownFile(folder, state.machine());
        ProfileFile.checkVersionBeforeReplacing(own);
        Map<String, Record> records = new LinkedHashMap<>(state.records());
        Map<String, List<Conflict>> conflicts = new LinkedHashMap<>();
        state.conflicts().forEach(c -> conflicts.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(c));
        Map<String, ProfileItem> local = ProfileStores.readAll(dirs, EnumSet.allOf(ProfileCategory.class));
        Map<String, ProfileFile.Entry> mine = localEntries(local, records, now);

        List<String> problems = new ArrayList<>();
        List<String> machines = new ArrayList<>();
        Map<String, Remote> remote = readOthers(state.machine(), problems, machines);

        Map<ProfileCategory, Map<String, JsonNode>> upserts = new EnumMap<>(ProfileCategory.class);
        Map<String, Remote> taken = new LinkedHashMap<>();
        List<Conflict> fresh = new ArrayList<>();
        Map<String, String> seen = new HashMap<>();
        Set<String> ids = new LinkedHashSet<>(mine.keySet());
        ids.addAll(remote.keySet());
        for (String id : ids) {
            Remote r = remote.get(id);
            if (r == null) {
                continue;
            }
            ProfileFile.Entry m = mine.get(id);
            Record rec = records.get(id);
            String rh = r.entry().hash();
            String mh = m == null ? "-" : m.hash();
            // La versione vista è valore e ora: una scelta rifatta con lo stesso valore deve arrivare lo stesso.
            String version = r.entry().version();
            seen.put(id, version);
            List<Conflict> open = conflicts.getOrDefault(id, List.of());
            if (!r.entry().deleted() && !open.isEmpty()) {
                // Un ripristino ritira le eliminazioni che sostituisce, anche se qui il valore era già uguale.
                open.removeIf(c -> c.remoteDeleted() && r.entry().replaces("-@" + c.remoteUpdated()));
            }
            if (rh.equals(mh)) {
                if (m != null) {
                    mine.put(id, m.replacing(replacedBy(r.entry())));
                }
                continue;
            }
            boolean remoteChanged = rec == null || !version.equals(rec.remoteHash());
            if (!remoteChanged || m != null && m.replaces(version)) {
                continue;
            }
            String base = rec == null || rec.localDeleted() ? "-" : rec.localHash();
            boolean localPresent = m != null && !m.deleted();
            // Pubblicata nella copia di qui, la modifica può non essere ancora arrivata all'altro computer.
            boolean localChanged = !mh.equals(base) || localPresent && r.entry().replaced() != null
                    && !r.entry().replaces(m.version());
            JsonNode localValue = localPresent ? m.value() : null;
            Conflict old = open.isEmpty() ? null : open.getLast();
            long localUpdated = m == null ? 0 : m.updated();
            boolean review = !r.entry().deleted() && needsReview(r.entry(), m);
            boolean remoteWins = !localChanged || r.entry().updated() > localUpdated
                    || (r.entry().updated() == localUpdated && r.machine().compareTo(state.machine()) > 0);
            Kind kind = null;
            Side applied = Side.LOCAL;
            if (r.entry().deleted()) {
                if (localPresent) {
                    kind = Kind.DELETED_ELSEWHERE;
                }
            } else if (review) {
                kind = Kind.REVIEW;
            } else if (remoteWins) {
                take(r, upserts, taken);
                applied = Side.REMOTE;
                if (localChanged || old != null) {
                    kind = old != null ? old.kind() : Kind.BOTH_CHANGED;
                }
            } else {
                kind = Kind.BOTH_CHANGED;
                // Resta nell'elenco dei conflitti di qui: sull'altro computer non è da chiedere di nuovo.
                mine.put(id, m.replacing(List.of(version)));
            }
            if (kind != null) {
                // Cambiata qui dopo il conflitto aperto, la versione da non perdere è quella di adesso.
                boolean asBefore = old != null && !localChanged;
                JsonNode originalLocal = asBefore ? old.local() : localValue;
                boolean localGone = asBefore ? old.localDeleted() : !localPresent;
                Conflict c = new Conflict(id, r.entry().category(), r.entry().key(), label(m, r), kind, applied,
                        originalLocal, r.entry().deleted() ? null : r.entry().value(), localGone, r.entry().deleted(),
                        name(r), localUpdated,
                        r.entry().updated(), Instant.ofEpochMilli(now));
                boolean localStays = applied == Side.LOCAL && !localChanged;
                List<Conflict> rows = new ArrayList<>(open.stream().filter(o -> o.losesWith(c))
                        .map(o -> o.superseded(localStays)).toList());
                if (old == null || localChanged && !rows.isEmpty()) {
                    fresh.add(c);
                }
                rows.add(c);
                conflicts.put(id, rows);
            }
        }

        List<ProfileItem> applied = new ArrayList<>();
        Set<ProfileCategory> categories = EnumSet.noneOf(ProfileCategory.class);
        for (Map.Entry<ProfileCategory, Map<String, JsonNode>> e : upserts.entrySet()) {
            problems.addAll(ProfileStores.of(e.getKey()).apply(dirs, e.getValue(), Set.of()));
            categories.add(e.getKey());
        }
        if (!categories.isEmpty()) {
            Map<String, ProfileItem> after = ProfileStores.readAll(dirs, categories);
            for (Map.Entry<String, Remote> t : taken.entrySet()) {
                ProfileItem written = after.get(t.getKey());
                ProfileItem before = local.get(t.getKey());
                if (written == null || (before != null && before.hash().equals(written.hash()))) {
                    // Non scritto (il problema è già nell'elenco): resta la versione di qui.
                    continue;
                }
                // L'ora è quella della versione presa: rileggerla dal file non la rende «cambiata qui».
                ProfileFile.Entry entry = ProfileFile.Entry.of(written, t.getValue().entry().updated());
                ProfileFile.Entry old = mine.get(t.getKey());
                if (old != null) {
                    entry = entry.replacing(replacedBy(old));
                }
                mine.put(t.getKey(), entry.replacing(replacedOf(t.getValue().entry())));
                applied.add(written);
            }
        }

        Map<String, Record> nextRecords = new LinkedHashMap<>();
        for (ProfileFile.Entry e : mine.values()) {
            Record rec = records.get(e.id());
            String remoteHash = seen.containsKey(e.id()) ? seen.get(e.id()) : rec == null ? null : rec.remoteHash();
            nextRecords.put(e.id(), new Record(e.hash(), e.updated(), e.deleted(), e.label(), remoteHash,
                    e.replaced()));
        }
        ProfileFile.write(own, new ProfileFile.Document(state.machine(),
                machineName, Instant.ofEpochMilli(now), List.copyOf(mine.values())), passphrase, iterations);
        SyncState next = state.with(nextRecords, conflicts.values().stream().flatMap(List::stream).toList(),
                Instant.ofEpochMilli(now));
        next.save(dirs.data());
        return new Report(applied, fresh, next.conflicts(), machines, mine.size(), problems, categories);
    }

    private static List<String> replacedOf(ProfileFile.Entry e) {
        return e.replaced() == null ? List.of() : e.replaced();
    }

    /** Le versioni che sostituisce chi sostituisce questa voce: le sue e lei. */
    private static List<String> replacedBy(ProfileFile.Entry e) {
        List<String> all = new ArrayList<>(replacedOf(e));
        all.add(e.version());
        return all;
    }

    /**
     * Le voci di questo computer: per ogni elemento, l'ora dell'ultima
     * sincronizzazione se non è cambiato, {@code now} se è nuovo o cambiato;
     * per ogni elemento sparito dall'ultima volta, una voce «tolto».
     */
    private static Map<String, ProfileFile.Entry> localEntries(Map<String, ProfileItem> local,
            Map<String, Record> records, long now) {
        Map<String, ProfileFile.Entry> mine = new LinkedHashMap<>();
        for (ProfileItem i : local.values()) {
            Record rec = records.get(i.id());
            long updated;
            if (rec != null && !rec.localDeleted() && rec.localHash().equals(i.hash())) {
                updated = rec.localUpdated();
            } else {
                // Cambiato: l'ora del file, se è credibile; se no adesso.
                long floor = rec == null ? 0 : rec.localUpdated();
                updated = i.modified() > floor && i.modified() <= now ? i.modified() : now;
            }
            ProfileFile.Entry entry = ProfileFile.Entry.of(i, updated);
            boolean same = rec != null && entry.version().equals(rec.localHash() + "@" + rec.localUpdated());
            mine.put(i.id(), entry.replacing(rec == null ? List.of() : same ? rec.replaced()
                    : rec.replacedByChange()));
        }
        for (Map.Entry<String, Record> e : records.entrySet()) {
            if (mine.containsKey(e.getKey())) {
                continue;
            }
            int slash = e.getKey().indexOf('/');
            if (slash < 0) {
                continue;
            }
            Record rec = e.getValue();
            mine.put(e.getKey(), new ProfileFile.Entry(e.getKey().substring(0, slash), e.getKey().substring(slash + 1),
                    rec.label(), rec.localDeleted() ? rec.localUpdated() : now, true, null,
                    rec.localDeleted() ? rec.replaced() : rec.replacedByChange()));
        }
        return mine;
    }

    /** Le voci più recenti dei file degli altri computer, per elemento. */
    private Map<String, Remote> readOthers(String self, List<String> problems, List<String> machines)
            throws IOException {
        Map<String, Remote> out = new LinkedHashMap<>();
        List<Path> files;
        try (Stream<Path> s = Files.list(folder)) {
            files = s.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            Matcher m = FILE.matcher(f.getFileName().toString());
            if (!m.matches() || m.group(1).equals(self)) {
                continue;
            }
            ProfileFile.Document doc;
            try {
                doc = ProfileFile.read(f, ProfileFile.encrypted(f) ? passphrase : null);
            } catch (IOException e) {
                problems.add(f.getFileName() + ": " + Fx.message(e));
                continue;
            }
            String machine = m.group(1);
            String name = doc.machineName().isBlank() ? machine.substring(0, 8) : doc.machineName();
            machines.add(name);
            for (ProfileFile.Entry e : doc.entries()) {
                if (ProfileCategory.byId(e.category()).isEmpty()) {
                    continue;
                }
                Remote prev = out.get(e.id());
                if (prev == null || e.updated() > prev.entry().updated()
                        || (e.updated() == prev.entry().updated() && machine.compareTo(prev.machine()) > 0)) {
                    out.put(e.id(), new Remote(e, machine, name));
                }
            }
        }
        return out;
    }

    private static void take(Remote r, Map<ProfileCategory, Map<String, JsonNode>> upserts,
            Map<String, Remote> taken) {
        ProfileCategory c = ProfileCategory.byId(r.entry().category()).orElseThrow();
        upserts.computeIfAbsent(c, k -> new LinkedHashMap<>()).put(r.entry().key(), r.entry().value());
        taken.put(r.entry().id(), r);
    }

    /** Vero se la connessione che arriva porta campi da confermare che quella di qui non ha. */
    private static boolean needsReview(ProfileFile.Entry incoming, ProfileFile.Entry here) {
        if (!ProfileCategory.CONNECTIONS.id().equals(incoming.category())) {
            return false;
        }
        ProfileItem in = incoming.item().orElse(null);
        ProfileItem now = here == null ? null : here.item().orElse(null);
        return in != null && !ProfileTransfer.review(in, now).isEmpty();
    }

    private static String label(ProfileFile.Entry m, Remote r) {
        return m != null && m.label() != null && !m.label().isBlank() ? m.label() : r.entry().label();
    }

    private static String name(Remote r) {
        return r.machineName();
    }

    /**
     * Risolve un conflitto: scrive la versione scelta su questo computer e la
     * pubblica nella cartella con una nuova sincronizzazione. Solo qui un
     * elemento si può togliere, perché l'utente l'ha scelto. Con più versioni
     * in attesa dello stesso elemento la scelta le chiude tutte.
     *
     * @param chosen il conflitto mostrato all'utente
     * @return l'esito della sincronizzazione che segue
     */
    public Report resolve(Conflict chosen, Resolution resolution) throws IOException {
        String id = chosen.id();
        SyncState state = SyncState.loadForSync(dirs.data());
        Conflict c = state.conflicts().stream().filter(chosen::sameAs).findFirst()
                .orElseThrow(() -> new IOException(I18n.t("profile.sync.conflictGone")));
        ProfileFile.checkVersionBeforeReplacing(ownFile(folder, state.machine()));
        ProfileCategory category = ProfileCategory.byId(c.category()).orElseThrow();
        boolean gone = resolution == Resolution.KEEP_LOCAL ? c.localDeleted() : c.remoteDeleted();
        JsonNode value = gone ? null : resolution == Resolution.KEEP_LOCAL ? c.local() : c.remote();
        if (value == null && !gone) {
            throw new IOException(I18n.t("profile.sync.conflictNoVersion"));
        }
        ProfileStores.Store store = ProfileStores.of(category);
        if (value == null) {
            store.apply(dirs, Map.of(), Set.of(c.key()));
        } else {
            JsonNode write = value;
            if (category == ProfileCategory.CONNECTIONS) {
                write = ProfileTransfer.connectionToWrite(value, true);
            }
            List<String> problems = store.apply(dirs, Map.of(c.key(), write), Set.of());
            if (!problems.isEmpty()) {
                throw new IOException(String.join("; ", problems));
            }
        }
        Map<String, Record> records = new LinkedHashMap<>(state.records());
        Record rec = records.get(id);
        // La versione degli altri che c'è adesso nella cartella vale come vista: la scelta dell'utente non si
        // rimette in discussione per una copia arrivata nel frattempo.
        Remote current = readOthers(state.machine(), new ArrayList<>(), new ArrayList<>()).get(id);
        String remoteVersion = current != null ? current.entry().hash() + "@" + current.entry().updated()
                : rec == null ? null : rec.remoteHash();
        // Un'impronta che non corrisponde a niente: la sincronizzazione che segue vede l'elemento cambiato qui,
        // con l'ora di adesso, e la scelta vince anche sugli altri computer.
        // Le versioni di prima, scelta e scartata, le sostituisce sapendolo: altrove non è un conflitto.
        List<String> replaced = new ArrayList<>(rec == null ? List.of() : rec.replacedByChange());
        if (current != null) {
            replaced.addAll(replacedBy(current.entry()));
        }
        records.put(id, new Record("", 0, false, c.label(), remoteVersion, replaced));
        List<Conflict> rest = state.conflicts().stream().filter(x -> !x.id().equals(id)).toList();
        state.with(records, rest, state.lastSync()).save(dirs.data());
        Report r = sync();
        Set<ProfileCategory> categories = EnumSet.of(category);
        categories.addAll(r.categories());
        return new Report(r.applied(), r.newConflicts(), r.conflicts(), r.machines(), r.published(), r.problems(),
                categories);
    }
}
