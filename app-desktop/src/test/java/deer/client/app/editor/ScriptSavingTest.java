package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I salvataggi di uno script con il suo file fermo, o cambiato da fuori: che cosa arriva
 * al disco e che cosa vede la scheda.
 */
class ScriptSavingTest {
    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();
    /** Il thread JavaFX finto: gli esiti arrivano quando la prova chiama {@link #ui}. */
    private final Queue<Runnable> fx = new ConcurrentLinkedQueue<>();
    private final Queue<CountDownLatch> stalls = new ArrayDeque<>();
    private final Tab tab = new Tab();
    private Path a;
    private Path b;
    private ScriptSaving saving;

    @Test
    void unaSchedaSenzaFilePrendeQuelloCreatoPerLei() throws Exception {
        Path created = Files.createFile(dir.resolve("script.sql"));
        ScriptSaving fresh = new ScriptSaving(writes, fx::add, Runnable::run, tab, null, "");

        assertTrue(fresh.adopt(created));
        assertEquals(created, fresh.file());
        // L'impronta è quella del file vuoto: il primo salvataggio non lo crede cambiato da fuori.
        assertEquals(FileStamp.of(""), fresh.stamp());
        assertFalse(fresh.adopt(dir.resolve("altro.sql")), "ha già un file");
        assertEquals(created, fresh.file());
    }

    @Test
    void unaSchedaCheSiStaSalvandoAltroveNonPrendeIlFileCreatoPerLei() {
        ScriptSaving fresh = new ScriptSaving(writes, fx::add, Runnable::run, tab, null, "");
        fresh.saveAs(dir.resolve("scelto.sql"));

        assertFalse(fresh.adopt(dir.resolve("script.sql")));
        assertEquals(dir.resolve("scelto.sql"), fresh.destination());
    }

    /** La scheda finta. */
    private static final class Tab implements ScriptSaving.View {
        String text = "v1";
        Path file;
        boolean clean;
        final List<Path> failures = new ArrayList<>();
        /** Ogni cambio da fuori arrivato: vero se era da dire. */
        final List<Boolean> news = new ArrayList<>();
        final List<Boolean> missing = new ArrayList<>();
        final List<Path> asked = new ArrayList<>();
        BooleanSupplier answer = () -> false;
        /** Ogni lettura fallita di un salvataggio automatico: vero se era da dire. */
        final List<Boolean> unread = new ArrayList<>();

        @Override
        public String text() {
            return text;
        }

        @Override
        public void saved(Path file, boolean upToDate) {
            this.file = file;
            clean = upToDate;
        }

        @Override
        public void failed(Path target, Throwable error) {
            failures.add(target);
        }

        @Override
        public void changedOutside(Path target, boolean gone, boolean first, boolean asks) {
            clean = false;
            missing.add(gone);
            news.add(first);
        }

        @Override
        public void unreadable(Path target, Throwable error, boolean first) {
            unread.add(first);
        }

        /** Ogni scrittura automatica fallita: vero se era da dire. */
        final List<Boolean> unwritten = new ArrayList<>();

        @Override
        public void unwritten(Path target, Throwable error, boolean first) {
            unwritten.add(first);
        }

        @Override
        public boolean overwrite(Path target, boolean gone) {
            asked.add(target);
            return answer.getAsBoolean();
        }
    }

    @BeforeEach
    void prepara() throws IOException {
        a = Files.writeString(dir.resolve("a.sql"), "prima");
        b = dir.resolve("b.sql");
        saving = new ScriptSaving(writes, fx::add, Runnable::run, tab, a, "prima");
    }

    @AfterEach
    void sblocca() {
        stalls.forEach(CountDownLatch::countDown);
        // Una scrittura ancora in corso ricreerebbe un file mentre JUnit toglie la cartella.
        written();
    }

    /** Ferma il file: una scrittura che aspetta, davanti a quelle chieste dopo. */
    private CountDownLatch stall(Path file) throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch held = new CountDownLatch(1);
        writes.save(file, "fermo", value -> {
            held.countDown();
            try {
                return !release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        });
        assertTrue(held.await(30, TimeUnit.SECONDS));
        stalls.add(release);
        return release;
    }

    private void written() {
        assertTrue(writes.drain(Duration.ofSeconds(30)), "scritture non finite");
    }

    private void ui() {
        Runnable next;
        while ((next = fx.poll()) != null) {
            next.run();
        }
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    @Test
    void dopoUnaRinominaLaSchedaSegueIlFile() throws Exception {
        Path renamed = Files.move(a, dir.resolve("archivio.sql"));
        assertTrue(saving.relocate(a, renamed));
        assertEquals(renamed, saving.destination());
        Files.createFile(a);
        tab.text = "dopo la rinomina";
        saving.save(saving.destination());
        written();
        ui();
        assertEquals("dopo la rinomina", read(renamed));
        assertEquals("", read(a), "il file nuovo col vecchio nome non si tocca");
        assertTrue(tab.news.isEmpty(), "nessun cambio da fuori");
    }

    @Test
    void dopoLaRinominaUnCambioDaFuoriSiVedeAncora() throws Exception {
        Path renamed = Files.move(a, dir.resolve("archivio.sql"));
        Files.writeString(renamed, "scritto da fuori");
        saving.relocate(a, renamed);
        tab.text = "mio";
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals("scritto da fuori", read(renamed));
        assertEquals(1, tab.news.size());
    }

    @Test
    void unCambioGiaDettoNonSiRipeteDopoLaRinomina() throws Exception {
        Files.writeString(a, "scritto da fuori");
        tab.text = "mio";
        saving.saveIfChanged(false);
        written();
        ui();
        Path renamed = Files.move(a, dir.resolve("archivio.sql"));
        assertTrue(saving.relocate(a, renamed));
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals(List.of(true, false), tab.news);
        assertEquals("scritto da fuori", read(renamed));
    }

    @Test
    void laRinominaDellaCartellaPortaConSeLoScript() {
        assertFalse(saving.relocate(b, dir.resolve("c.sql")));
        assertEquals(a, saving.destination());
        Path moved = dir.resolveSibling(dir.getFileName() + "-nuova");
        assertTrue(saving.relocate(dir, moved));
        assertEquals(moved.toAbsolutePath().normalize().resolve("a.sql"),
                saving.destination().toAbsolutePath().normalize());
    }

    @Test
    void dopoLEliminazioneLaSchedaRestaSenzaFile() throws Exception {
        Files.delete(a);
        assertTrue(saving.relocate(a, null));
        assertNull(saving.destination());
        Files.createFile(a);
        assertFalse(saving.saveIfChanged(false).join());
        assertEquals("", read(a));
    }

    @Test
    void unPassoFermatoDaUnCambioDaFuoriDiceIlMotivo() throws Exception {
        Files.writeString(a, "scritto da fuori");
        CountDownLatch release = stall(a);
        saving.saveIfChanged(false);
        CompletableFuture<String> step = FileTurns.submitAfterSaves(writes, Map.of(), a, () -> read(a));
        release.countDown();
        var e = assertThrows(ExecutionException.class, () -> step.get(30, TimeUnit.SECONDS));
        String message = e.getCause().getMessage();
        assertTrue(message.contains(I18n.t("save.external.reason")), message);
        assertEquals(message.indexOf(a.toString()), message.lastIndexOf(a.toString()), message);
    }

    @Test
    void chiSalvaNonAspettaEChiScriveDuranteLaScritturaRestaDaSalvare() throws Exception {
        CountDownLatch release = stall(a);
        CompletableFuture<Boolean> saved = saving.saveIfChanged(false);
        assertEquals("prima", read(a), "il file è fermo");
        tab.text = "v2 scritta mentre il file era fermo";
        release.countDown();
        written();
        ui();
        assertTrue(saved.join());
        assertEquals("v1", read(a), "si scrive il testo letto alla richiesta");
        assertFalse(tab.clean, "il file non ha il testo mostrato");
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals(tab.text, read(a));
        assertTrue(tab.clean);
    }

    @Test
    void unAutomaticoInCodaNonSovrascriveUnSalvataggioAManoFattoDopo() throws Exception {
        CountDownLatch release = stall(a);
        saving.saveIfChanged(false);
        tab.text = "a mano";
        CompletableFuture<Boolean> manual = saving.save(a);
        tab.text = "ancora altro";
        release.countDown();
        written();
        ui();
        assertTrue(manual.join());
        assertEquals("a mano", read(a));
        assertFalse(tab.clean);
    }

    @Test
    void unFileFermoHaUnSoloSalvataggioInAttesaConLoStatoPiuRecente() throws Exception {
        CountDownLatch release = stall(a);
        for (int i = 2; i <= 50; i++) {
            tab.text = "v" + i;
            saving.saveIfChanged(false);
            saving.saveIfChanged(false);
        }
        release.countDown();
        written();
        assertEquals(1, fx.size(), "un esito solo da applicare");
        ui();
        assertEquals("v50", read(a));
        assertTrue(tab.clean);
    }

    @Test
    void conSalvaConNomeLAutomaticoInCodaNonFinisceSulFileDiPrima() throws Exception {
        CountDownLatch releaseA = stall(a);
        saving.saveIfChanged(false);
        CountDownLatch releaseB = stall(b);
        tab.text = "per il file nuovo";
        CompletableFuture<Boolean> saveAs = saving.save(b);
        assertEquals(b, saving.destination());
        assertEquals(a, saving.file(), "il file cambia quando la scrittura riesce");
        assertFalse(saving.saveIfChanged(false).join(), "intanto il salvataggio automatico aspetta");
        assertFalse(saving.saveIfChanged(false).join());
        releaseA.countDown();
        releaseB.countDown();
        written();
        ui();
        assertTrue(saveAs.join());
        assertEquals("prima", read(a));
        assertEquals("per il file nuovo", read(b));
        assertEquals(b, saving.file());
        assertEquals(b, tab.file);
        assertTrue(tab.clean);
    }

    @Test
    void salvaTuttoInCodaNonSiTogliePerUnSalvaConNome() throws Exception {
        CountDownLatch release = stall(a);
        tab.text = "chiesto con Salva tutto";
        CompletableFuture<Boolean> all = saving.saveIfChanged(true);
        tab.text = "per il file nuovo";
        saving.save(b);
        release.countDown();
        written();
        ui();
        assertTrue(all.join());
        assertEquals("chiesto con Salva tutto", read(a));
        assertEquals("per il file nuovo", read(b));
        assertEquals(b, saving.file());
    }

    @Test
    void salvaTuttoDuranteSalvaConNomeVaSulFileNuovo() throws Exception {
        CountDownLatch release = stall(b);
        saving.save(b);
        tab.text = "v2";
        saving.saveIfChanged(true);
        assertEquals(b, saving.destination());
        release.countDown();
        written();
        ui();
        assertEquals("prima", read(a));
        assertEquals("v2", read(b));
        assertTrue(tab.clean);
    }

    @Test
    void duranteSalvaConNomeSalvareVaSulFileNuovo() throws Exception {
        CountDownLatch release = stall(b);
        saving.save(b);
        tab.text = "v2";
        saving.save(saving.destination());
        release.countDown();
        written();
        ui();
        assertEquals("v2", read(b));
        assertEquals("prima", read(a));
        assertEquals(b, saving.file());
        assertTrue(tab.clean);
    }

    @Test
    void unSalvaConNomePiuVecchioCheFinisceDopoNonCambiaIlFile() throws Exception {
        CountDownLatch release = stall(b);
        saving.save(b);
        Path c = dir.resolve("c.sql");
        tab.text = "per c";
        saving.save(c);
        assertTrue(writes.await(c, Duration.ofSeconds(30)));
        ui();
        assertEquals(c, saving.file());
        assertEquals(c, saving.destination());
        release.countDown();
        written();
        ui();
        assertEquals(c, saving.file());
        assertEquals(c, tab.file);
    }

    @Test
    void chiudereLaSchedaNonAnnullaLaScritturaChiesta() throws Exception {
        CountDownLatch release = stall(a);
        saving.save(a);
        // La scheda si chiude: nessun esito le serve più, e nessuno passa dal thread JavaFX.
        release.countDown();
        written();
        assertEquals("v1", read(a));
    }

    @Test
    void unErroreDiScritturaLasciaLaSchedaDaSalvareEDiceComeDirlo() throws Exception {
        Path folder = Files.createDirectory(dir.resolve("cartella.sql"));
        CompletableFuture<Boolean> manual = saving.save(folder);
        written();
        ui();
        assertFalse(manual.join());
        assertEquals(a, saving.file(), "«Salva con nome» fallito: il file resta quello di prima");
        assertEquals(a, saving.destination());
        assertEquals(List.of(folder), tab.failures);

        // Il file è fermo e, quando si sblocca, al suo posto non si può più scrivere.
        CountDownLatch release = stall(a);
        Files.delete(a);
        Files.createDirectory(a);
        saving.saveIfChanged(false);
        assertEquals(List.of(folder), tab.failures, "con il file fermo non c'è ancora un errore");
        release.countDown();
        written();
        ui();
        assertEquals(List.of(folder), tab.failures, "da solo si dice nella scheda, senza finestre");
        assertEquals(List.of(true), tab.unwritten);
        // Fermo finché sono arrivate tutte e due le richieste: si uniscono solo se la prima non è già partita.
        CountDownLatch both = stall(a);
        saving.saveIfChanged(false);
        saving.saveIfChanged(false);
        both.countDown();
        written();
        ui();
        assertEquals(List.of(true, false), tab.unwritten, "due giri in coda: un errore solo");
        assertFalse(tab.clean);
    }

    /** Un errore che resta si dice una volta, quanti che siano i giri del timer. */
    @Test
    void unaScritturaAutomaticaCheContinuaAFallireSiDiceUnaVoltaFinoAlPrimoSalvataggioRiuscito() throws Exception {
        Files.delete(a);
        Files.createDirectory(a);
        for (int i = 0; i < 4; i++) {
            tab.text = "v" + i;
            saving.saveIfChanged(false);
            flush();
        }
        assertEquals(List.of(true, false, false, false), tab.unwritten);
        assertTrue(tab.failures.isEmpty(), "nessuna finestra");
        // Chiesto a mano resta un errore esplicito.
        assertFalse(saveByHand());
        assertEquals(List.of(a), tab.failures);
        // Tornato scrivibile, il giro dopo salva; un errore nuovo si dice di nuovo.
        Files.delete(a);
        Files.writeString(a, "prima");
        saving.saveIfChanged(false);
        flush();
        assertEquals("v3", read(a));
        assertTrue(tab.clean);
        Files.delete(a);
        Files.createDirectory(a);
        tab.text = "v4";
        saving.saveIfChanged(false);
        flush();
        assertEquals(List.of(true, false, false, false, true), tab.unwritten);
    }

    private boolean saveByHand() {
        CompletableFuture<Boolean> saved = saving.save(a);
        flush();
        return saved.join();
    }

    @Test
    void salvaTuttoNonToccaUnFileUgualeEChiedePerQuelloCambiatoDaFuori() throws Exception {
        tab.text = "prima";
        FileTime before = FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(a, before);
        CompletableFuture<Boolean> same = saving.saveIfChanged(false);
        written();
        ui();
        assertFalse(same.join());
        assertEquals(before, Files.getLastModifiedTime(a));
        // Un file cambiato da fuori non si riscrive senza chiedere.
        Files.writeString(a, "cambiato da fuori");
        CompletableFuture<Boolean> changed = saving.saveIfChanged(true);
        written();
        ui();
        assertFalse(changed.join());
        assertEquals("cambiato da fuori", read(a));
        assertEquals(List.of(a), tab.asked);
        assertFalse(tab.clean);
    }

    @Test
    void ilTimerDellaSchedaNonSovrascriveUnFileCambiatoDaFuori() throws Exception {
        Files.writeString(a, "cambiato da fuori");
        tab.text = "modificato nella scheda";
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals("cambiato da fuori", read(a));
        assertFalse(tab.clean);
        assertTrue(tab.asked.isEmpty(), "il salvataggio automatico non chiede");
        assertTrue(tab.failures.isEmpty());
    }

    @Test
    void ilTimerDellaFinestraNonSovrascriveUnFileCambiatoDaFuori() throws Exception {
        tab.text = "modificato nella scheda";
        Files.writeString(a, "cambiato da fuori");
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals("cambiato da fuori", read(a));
        assertTrue(tab.asked.isEmpty());
    }

    @Test
    void unCambioDaFuoriSiDiceUnaVoltaEDiNuovoSoloSeIlFileCambiaAncora() throws Exception {
        tab.text = "mio";
        Files.writeString(a, "fuori");
        for (int i = 0; i < 3; i++) {
            saving.saveIfChanged(false);
            written();
            ui();
        }
        assertEquals(List.of(true, false, false), tab.news);
        Files.writeString(a, "fuori, un'altra volta");
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals(List.of(true, false, false, true), tab.news);
        // Il file torna com'era: non c'è più un cambio e si salva.
        Files.writeString(a, "prima");
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals("mio", read(a));
        assertTrue(tab.clean);
    }

    @Test
    void unFileCambiatoMentreLaScritturaAspettaNonSiSovrascrive() throws Exception {
        CountDownLatch release = stall(a);
        tab.text = "mio";
        saving.saveIfChanged(false);
        Files.writeString(a, "arrivato mentre aspettava");
        release.countDown();
        written();
        ui();
        assertEquals("arrivato mentre aspettava", read(a));
        assertFalse(tab.clean);
    }

    @Test
    void conIlSiDellUtenteSiSovrascrive() throws Exception {
        tab.text = "mio";
        Files.writeString(a, "fuori");
        tab.answer = () -> true;
        CompletableFuture<Boolean> saved = saving.save(a);
        flush();
        assertTrue(saved.join());
        assertEquals("mio", read(a));
        assertTrue(tab.clean);
        assertEquals(List.of(a), tab.asked);
    }

    @Test
    void ilSiValePerLaVersioneVistaESeIlFileCambiaAncoraSiChiedeDiNuovo() throws Exception {
        tab.text = "mio";
        Files.writeString(a, "fuori");
        tab.answer = () -> {
            if (tab.asked.size() > 1) {
                return false;
            }
            try {
                Files.writeString(a, "cambiato mentre rispondeva");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return true;
        };
        CompletableFuture<Boolean> saved = saving.save(a);
        flush();
        assertFalse(saved.join());
        assertEquals("cambiato mentre rispondeva", read(a));
        assertEquals(2, tab.asked.size());
    }

    @Test
    void dueSalvataggiSulloStessoCambioFannoUnaDomandaSola() throws Exception {
        CountDownLatch release = stall(a);
        tab.text = "mio";
        CompletableFuture<Boolean> first = saving.save(a);
        CompletableFuture<Boolean> second = saving.save(a);
        Files.writeString(a, "fuori");
        release.countDown();
        flush();
        assertFalse(first.join());
        assertFalse(second.join());
        assertEquals(1, tab.asked.size());
    }

    @Test
    void unFileCancellatoOSpostatoNonSiRicreaDaSolo() throws Exception {
        tab.text = "mio";
        Files.move(a, b);
        saving.saveIfChanged(false);
        written();
        ui();
        assertFalse(Files.exists(a));
        assertEquals(List.of(true), tab.missing);
        tab.answer = () -> true;
        saving.save(a);
        flush();
        assertEquals("mio", read(a));
        assertEquals("prima", read(b));
    }

    @Test
    void unFileRiscrittoConLoStessoTestoNonEUnCambio() throws Exception {
        Files.writeString(a, "prima");
        Files.setLastModifiedTime(a, FileTime.fromMillis(2_000_000));
        tab.text = "mio";
        saving.saveIfChanged(false);
        written();
        ui();
        assertEquals("mio", read(a));
        assertTrue(tab.news.isEmpty());
        // Chi scrive da fuori proprio il testo della scheda non fa perdere niente.
        tab.text = "uguale nei due posti";
        Files.writeString(a, tab.text);
        saving.saveIfChanged(false);
        written();
        ui();
        assertTrue(tab.clean);
        assertTrue(tab.news.isEmpty());
    }

    @Test
    void leFineRigaDelFileLettoNonSonoUnCambio() throws Exception {
        Files.writeString(a, "uno\r\ndue\r\n");
        ScriptSaving crlf = new ScriptSaving(writes, fx::add, Runnable::run, tab, a, "uno\r\ndue\r\n");
        tab.text = "uno\ndue\ntre\n";
        crlf.saveIfChanged(false);
        written();
        ui();
        assertEquals("uno\ndue\ntre\n", read(a));
        assertTrue(tab.news.isEmpty());
    }

    @Test
    void unFileNonUtf8ArrivatoDaFuoriNonSiSovrascrive() throws Exception {
        byte[] latin1 = {'p', 'e', 'r', 'c', 'h', (byte) 0xE9};
        Files.write(a, latin1);
        tab.text = "mio";
        saving.saveIfChanged(false);
        written();
        ui();
        assertArrayEquals(latin1, Files.readAllBytes(a));
        assertEquals(List.of(true), tab.news);
        assertTrue(tab.failures.isEmpty());
    }

    @Test
    void salvaConNomeSuUnFileCheEsisteNonChiedeUnaSecondaVolta() throws Exception {
        Files.writeString(b, "c'era già");
        Files.writeString(a, "fuori");
        tab.text = "mio";
        CompletableFuture<Boolean> other = saving.saveAs(b);
        flush();
        assertTrue(other.join());
        assertEquals("mio", read(b));
        // Anche sullo stesso file: il selettore ha chiesto se sostituirlo.
        Files.writeString(b, "fuori anche qui");
        CompletableFuture<Boolean> same = saving.saveAs(b);
        flush();
        assertTrue(same.join());
        assertEquals("mio", read(b));
        assertTrue(tab.asked.isEmpty());
    }

    @Test
    void unaSessioneRitrovaIlFileComeLoConosceva() throws Exception {
        String stamp = saving.stamp();
        // A file fermo, il testo si salva ancora.
        ScriptSaving same = restored(stamp, true, "non salvato");
        same.saveIfChanged(false);
        written();
        ui();
        assertEquals("non salvato", read(a));
        // Il file è cambiato ad applicazione chiusa.
        ScriptSaving changed = restored(same.stamp(), true, "ancora altro");
        Files.writeString(a, "cambiato ad applicazione chiusa");
        changed.saveIfChanged(false);
        written();
        ui();
        assertEquals("cambiato ad applicazione chiusa", read(a));
        // Anche per una scheda senza modifiche, modificata dopo il ripristino.
        ScriptSaving clean = restored(stamp, false, "prima");
        tab.text = "prima e altro";
        clean.saveIfChanged(false);
        written();
        ui();
        assertEquals("cambiato ad applicazione chiusa", read(a));
    }

    @Test
    void conUnaSessioneDiPrimaUnaSchedaSenzaModificheSiConfrontaColTesto() throws Exception {
        Files.writeString(a, "uno\r\ndue\r\n");
        ScriptSaving old = restored(null, false, "uno\ndue\n");
        tab.text = "uno\ndue\ntre\n";
        old.saveIfChanged(false);
        written();
        ui();
        assertEquals("uno\ndue\ntre\n", read(a));
        assertTrue(tab.news.isEmpty());
    }

    @Test
    void conUnaSessioneDiPrimaUnTestoNonSalvatoNonSovrascriveSenzaChiedere() throws Exception {
        ScriptSaving old = restored(null, true, "non salvato");
        old.saveIfChanged(false);
        written();
        ui();
        assertEquals("prima", read(a));
        assertEquals(List.of(true), tab.news);
        tab.answer = () -> true;
        old.save(a);
        flush();
        assertEquals("non salvato", read(a));
    }

    @Test
    void lImprontaPerLaSessioneCambiaSoloQuandoLaScritturaRiesce() throws Exception {
        String before = saving.stamp();
        CountDownLatch release = stall(a);
        tab.text = "mio";
        saving.save(a);
        assertEquals(before, saving.stamp(), "chiesta, non ancora scritta");
        release.countDown();
        flush();
        assertEquals(FileStamp.of("mio"), saving.stamp());
    }

    @Test
    void unSiSeguitoDaUnaScritturaFallitaNonCambiaLImpronta() throws Exception {
        String before = saving.stamp();
        tab.text = "mio";
        Files.writeString(a, "fuori");
        tab.answer = () -> {
            // Tra il sì e la scrittura al posto del file arriva una cartella: la scrittura fallisce.
            try {
                Files.delete(a);
                Files.createDirectory(a);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return true;
        };
        CompletableFuture<Boolean> saved = saving.save(a);
        flush();
        assertFalse(saved.join());
        assertEquals(List.of(a), tab.failures);
        assertEquals(before, saving.stamp());
    }

    @Test
    void unFileCheNonSiLeggeNonSiScriveDaSoloESiDiceUnaVolta() throws Exception {
        tab.text = "mio";
        saving.probe = file -> {
            throw new AccessDeniedException(file.toString());
        };
        for (int i = 0; i < 3; i++) {
            CountDownLatch both = stall(a);
            saving.saveIfChanged(false);
            saving.saveIfChanged(false);
            both.countDown();
            written();
            ui();
        }
        assertEquals("prima", read(a));
        assertEquals(List.of(true, false, false), tab.unread);
        assertTrue(tab.failures.isEmpty(), "nessuna finestra per un salvataggio automatico");
        // Chiesto a mano è un errore di salvataggio, e non scrive.
        CompletableFuture<Boolean> manual = saving.save(a);
        flush();
        assertFalse(manual.join());
        assertEquals("prima", read(a));
        assertEquals(List.of(a), tab.failures);
        // «Salva con nome» non confronta: è la via per scriverlo lo stesso.
        CompletableFuture<Boolean> saveAs = saving.saveAs(a);
        flush();
        assertTrue(saveAs.join());
        assertEquals("mio", read(a));
    }

    @Test
    void unaSchedaAppenaApertaESalvataSubitoSuUnFileCambiatoDaFuoriChiede() throws Exception {
        // Il lavoro in sottofondo non è ancora partito: l'impronta la calcola chi scrive.
        Queue<Runnable> later = new ArrayDeque<>();
        ScriptSaving fresh = new ScriptSaving(writes, fx::add, later::add, tab, a, "prima");
        assertEquals("", fresh.stamp(), "il costruttore non calcola, e la sessione non aspetta");
        Files.writeString(a, "fuori");
        tab.text = "mio";
        CompletableFuture<Boolean> saved = fresh.save(a);
        flush();
        assertFalse(saved.join());
        assertEquals("fuori", read(a));
        assertEquals(List.of(a), tab.asked);
        assertEquals(FileStamp.of("prima"), fresh.stamp());
    }

    @Test
    void ilRipristinoValeAncheSeIlPrimoCalcoloArrivaDopo() throws Exception {
        Queue<Runnable> later = new ArrayDeque<>();
        ScriptSaving back = new ScriptSaving(writes, fx::add, later::add, tab, a, "testo della sessione");
        back.restore(FileStamp.of("prima"), true, "testo della sessione");
        assertEquals(FileStamp.of("prima"), back.stamp(), "quella della sessione è già pronta");
        later.forEach(Runnable::run);
        assertEquals(FileStamp.of("prima"), back.stamp());
        tab.text = "testo della sessione";
        back.saveIfChanged(false);
        flush();
        assertEquals("testo della sessione", read(a));
    }

    @Test
    void unaSessioneSalvataPrimaDelCalcoloNonFaSovrascrivere() throws Exception {
        Queue<Runnable> later = new ArrayDeque<>();
        ScriptSaving fresh = new ScriptSaving(writes, fx::add, later::add, tab, a, "prima");
        String stamp = fresh.stamp();
        Files.writeString(a, "fuori");
        for (boolean unsaved : new boolean[] {true, false}) {
            ScriptSaving back = restored(stamp, unsaved, "prima e altro");
            back.saveIfChanged(false);
            flush();
            assertEquals("fuori", read(a));
        }
    }

    /** La scheda di una sessione, con il testo dato. */
    private ScriptSaving restored(String stamp, boolean unsaved, String text) {
        ScriptSaving back = new ScriptSaving(writes, fx::add, Runnable::run, tab, a, text);
        back.restore(stamp, unsaved, text);
        tab.text = text;
        return back;
    }

    @Test
    void laScritturaDiUnAltraSchedaNonSiPerde() throws Exception {
        Tab two = new Tab();
        ScriptSaving second = new ScriptSaving(writes, fx::add, Runnable::run, two, a, "prima");
        two.text = "della seconda";
        second.save(a);
        flush();
        assertTrue(two.clean);
        tab.text = "della prima";
        saving.saveIfChanged(false);
        flush();
        assertEquals("della seconda", read(a));
        assertFalse(tab.clean);
    }

    @Test
    void dueSchedeCheSalvanoInsiemeNonSiSostituisconoInCoda() throws Exception {
        Tab two = new Tab();
        ScriptSaving second = new ScriptSaving(writes, fx::add, Runnable::run, two, a, "prima");
        CountDownLatch release = stall(a);
        tab.text = "della prima";
        CompletableFuture<Boolean> one = saving.saveIfChanged(true);
        two.text = "della seconda";
        CompletableFuture<Boolean> other = second.saveIfChanged(true);
        release.countDown();
        flush();
        assertTrue(one.join());
        assertFalse(other.join(), "la seconda chiede, e ha risposto di no");
        assertEquals("della prima", read(a));
        assertEquals(List.of(a), two.asked);
        assertFalse(two.clean);
    }

    /** Scritture e risposte, finché non resta niente. */
    private void flush() {
        do {
            written();
            ui();
        } while (!fx.isEmpty() || !writes.drain(Duration.ZERO));
    }

    @Test
    void primaDiLeggereLoStatoGliEsitiArrivatiSiApplicano() throws Exception {
        saving.saveIfChanged(false);
        written();
        saving.settle();
        assertTrue(tab.clean);
        ui();
        assertTrue(tab.clean);
    }
}
