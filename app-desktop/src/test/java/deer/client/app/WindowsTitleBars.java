package deer.client.app;

import com.sun.javafx.stage.WindowHelper;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import javafx.stage.Window;

/** Il colore che Windows dà alla barra del titolo di una finestra. Solo per le prove. */
// Chiamare una funzione nativa è lo scopo della classe.
@SuppressWarnings("restricted")
final class WindowsTitleBars {
    private static final int USE_IMMERSIVE_DARK_MODE = 20;

    private WindowsTitleBars() {}

    /** Vero se la barra della finestra aperta è scura. Da chiamare solo su Windows. */
    static boolean dark(Window window) {
        try (Arena arena = Arena.ofConfined()) {
            var get = Linker.nativeLinker().downcallHandle(
                    SymbolLookup.libraryLookup("dwmapi", arena).findOrThrow("DwmGetWindowAttribute"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            MemorySegment value = arena.allocate(ValueLayout.JAVA_INT);
            int result = (int) get.invokeExact(WindowHelper.getPeer(window).getRawHandle(), USE_IMMERSIVE_DARK_MODE,
                    value, Integer.BYTES);
            if (result != 0) {
                throw new IllegalStateException("DwmGetWindowAttribute: 0x" + Integer.toHexString(result));
            }
            return value.get(ValueLayout.JAVA_INT, 0) != 0;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
