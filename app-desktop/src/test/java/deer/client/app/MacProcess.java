package deer.client.app;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Locale;

/**
 * Memoria e risvegli di questo processo su macOS, dove non c'è {@code /proc}. Chiama {@code proc_pid_rusage}
 * di {@code libSystem} con {@code java.lang.foreign}, senza programmi esterni: è la fonte di
 * {@code footprint} e di Monitoraggio Attività. Solo per le prove, a 64 bit;
 * altrove i metodi dicono che il dato non c'è.
 */
// Chiamare funzioni native è lo scopo della classe: firme e posizioni sono verificate da MacProcessTest.
@SuppressWarnings("restricted")
public final class MacProcess {
    /** {@code RUSAGE_INFO_V0}: i campi usati ci sono già dalla prima versione. */
    private static final int FLAVOR_V0 = 0;
    /** {@code struct rusage_info_v0}: 16 byte di uuid e dieci {@code uint64_t}. */
    private static final int INFO_SIZE = 96;
    private static final int IDLE_WAKEUPS = 32;
    private static final int INTERRUPT_WAKEUPS = 40;
    private static final int RESIDENT = 64;
    private static final int FOOTPRINT = 72;

    private MacProcess() {}

    /**
     * La lettura del processo.
     *
     * @param resident la parte in RAM in byte, come RSS su Linux e {@code ps -o rss}
     * @param footprint la memoria fisica attribuita al processo in byte, quella di
     *     {@code footprint} e della colonna «Memoria» di Monitoraggio Attività
     * @param idleWakeups i risvegli della CPU dal riposo dovuti al processo, dall'avvio
     * @param interruptWakeups i risvegli del processo da un'interruzione (timer compresi), dall'avvio
     */
    public record Usage(long resident, long footprint, long idleWakeups, long interruptWakeups) {}

    /** {@code true} su macOS a 64 bit. */
    public static boolean available() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac")
                && ValueLayout.ADDRESS.byteSize() == 8;
    }

    /** La lettura adesso, o {@code null} dove non si legge. */
    public static Usage usage() {
        if (!available()) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            MethodHandle rusage = linker.downcallHandle(linker.defaultLookup().find("proc_pid_rusage").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS));
            MemorySegment info = arena.allocate(INFO_SIZE, 8);
            int status = (int) rusage.invokeExact((int) ProcessHandle.current().pid(), FLAVOR_V0, info);
            return status != 0 ? null : new Usage(info.get(ValueLayout.JAVA_LONG, RESIDENT),
                    info.get(ValueLayout.JAVA_LONG, FOOTPRINT), info.get(ValueLayout.JAVA_LONG, IDLE_WAKEUPS),
                    info.get(ValueLayout.JAVA_LONG, INTERRUPT_WAKEUPS));
        } catch (Throwable e) {
            return null;
        }
    }
}
