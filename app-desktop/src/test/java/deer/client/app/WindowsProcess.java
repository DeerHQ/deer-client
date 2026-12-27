package deer.client.app;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Memoria e cambi di contesto di questo processo su Windows, dove non c'è
 * {@code /proc}. Chiama le API di sistema con {@code java.lang.foreign},
 * senza librerie né programmi esterni. Solo per le prove, a 64 bit; altrove i
 * metodi dicono che il dato non c'è.
 */
// Chiamare funzioni native è lo scopo della classe: firme e posizioni sono verificate da WindowsProcessTest.
@SuppressWarnings("restricted")
public final class WindowsProcess {
    /** {@code PROCESS_MEMORY_COUNTERS_EX} a 64 bit: dimensione e posizione dei campi usati. */
    private static final int COUNTERS_SIZE = 80;
    private static final int WORKING_SET = 16;
    private static final int PRIVATE_USAGE = 72;
    /** {@code SystemProcessInformation}: tutti i processi, ognuno seguito dai suoi thread. */
    private static final int PROCESS_INFORMATION = 5;
    private static final int INFO_LENGTH_MISMATCH = 0xC0000004;
    /** {@code SYSTEM_PROCESS_INFORMATION} e {@code SYSTEM_THREAD_INFORMATION} a 64 bit. */
    private static final int THREAD_COUNT = 4;
    private static final int PROCESS_ID = 80;
    private static final int FIRST_THREAD = 256;
    private static final int THREAD_SIZE = 80;
    private static final int THREAD_ID = 48;
    private static final int CONTEXT_SWITCHES = 64;

    private WindowsProcess() {}

    /**
     * La memoria del processo, in byte.
     *
     * @param workingSet la parte in RAM, come RSS su Linux: comprende le pagine condivise
     * @param privateBytes la memoria impegnata solo da questo processo
     */
    public record Memory(long workingSet, long privateBytes) {}

    /** {@code true} su Windows a 64 bit. */
    public static boolean available() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                && ValueLayout.ADDRESS.byteSize() == 8;
    }

    /** La memoria del processo adesso, o {@code null} dove non si legge. */
    public static Memory memory() {
        if (!available()) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32", arena);
            MethodHandle current = handle(kernel, "GetCurrentProcess", FunctionDescriptor.of(ValueLayout.ADDRESS));
            MethodHandle info = handle(kernel, "K32GetProcessMemoryInfo", FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            MemorySegment counters = arena.allocate(COUNTERS_SIZE, 8);
            counters.set(ValueLayout.JAVA_INT, 0, COUNTERS_SIZE);
            int ok = (int) info.invokeExact((MemorySegment) current.invokeExact(), counters, COUNTERS_SIZE);
            return ok == 0 ? null : new Memory(counters.get(ValueLayout.JAVA_LONG, WORKING_SET),
                    counters.get(ValueLayout.JAVA_LONG, PRIVATE_USAGE));
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Per ogni thread del processo, quante volte la CPU è passata a lui:
     * comprende i cambi imposti dal sistema, non solo le attese finite, quindi
     * non è lo stesso conto di {@code voluntary_ctxt_switches} su Linux. Vuoto
     * dove non si legge.
     */
    public static Map<String, Long> contextSwitches() {
        if (!available()) {
            return Map.of();
        }
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle query = handle(SymbolLookup.libraryLookup("ntdll", arena), "NtQuerySystemInformation",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MemorySegment needed = arena.allocate(ValueLayout.JAVA_INT);
            int size = 1 << 20;
            for (int attempt = 0; attempt < 8; attempt++) {
                MemorySegment buffer = arena.allocate(size, 8);
                int status = (int) query.invokeExact(PROCESS_INFORMATION, buffer, size, needed);
                if (status == 0) {
                    return threadsOf(buffer, ProcessHandle.current().pid());
                }
                if (status != INFO_LENGTH_MISMATCH) {
                    return Map.of();
                }
                // Tra le due chiamate possono nascere altri thread: un po' di margine.
                size = Math.max(size * 2, needed.get(ValueLayout.JAVA_INT, 0) + (1 << 16));
            }
            return Map.of();
        } catch (Throwable e) {
            return Map.of();
        }
    }

    private static Map<String, Long> threadsOf(MemorySegment buffer, long pid) {
        long at = 0;
        while (true) {
            if (buffer.get(ValueLayout.JAVA_LONG, at + PROCESS_ID) == pid) {
                Map<String, Long> out = new HashMap<>();
                int threads = buffer.get(ValueLayout.JAVA_INT, at + THREAD_COUNT);
                for (int i = 0; i < threads; i++) {
                    long thread = at + FIRST_THREAD + (long) i * THREAD_SIZE;
                    out.put(Long.toString(buffer.get(ValueLayout.JAVA_LONG, thread + THREAD_ID)),
                            Integer.toUnsignedLong(buffer.get(ValueLayout.JAVA_INT, thread + CONTEXT_SWITCHES)));
                }
                return out;
            }
            int next = buffer.get(ValueLayout.JAVA_INT, at);
            if (next == 0) {
                return Map.of();
            }
            at += next;
        }
    }

    private static MethodHandle handle(SymbolLookup library, String name, FunctionDescriptor type) {
        return Linker.nativeLinker().downcallHandle(library.find(name).orElseThrow(), type);
    }
}
