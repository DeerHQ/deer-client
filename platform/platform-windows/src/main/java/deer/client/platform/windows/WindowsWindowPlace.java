package deer.client.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import deer.client.platform.WindowPlace;
import java.util.Optional;

/** Lo schermo e l'ingrandimento di una finestra secondo Windows, che li decide mentre la si trascina. */
public final class WindowsWindowPlace implements WindowPlace {
    /** {@code MONITOR_DEFAULTTONEAREST} di winuser.h: lo schermo su cui sta la parte più grande della finestra. */
    private static final int NEAREST = 2;
    /** I punti per pollice di uno schermo al 100%. */
    private static final double UNSCALED = 96;

    interface User32 extends StdCallLibrary {
        Pointer MonitorFromWindow(Pointer window, int otherwise);

        int GetDpiForWindow(Pointer window);
    }

    private final User32 user = load();

    @Override
    public Optional<Place> of(long window) {
        if (user == null) {
            return Optional.empty();
        }
        try {
            Pointer hwnd = new Pointer(window);
            int dpi = user.GetDpiForWindow(hwnd);
            Pointer screen = user.MonitorFromWindow(hwnd, NEAREST);
            // Zero per una finestra che non c'è più.
            return dpi <= 0 || screen == null ? Optional.empty()
                    : Optional.of(new Place(Pointer.nativeValue(screen), dpi / UNSCALED));
        } catch (UnsatisfiedLinkError old) {
            // GetDpiForWindow c'è da Windows 10 1607.
            return Optional.empty();
        }
    }

    private static User32 load() {
        try {
            return Native.load("user32", User32.class);
        } catch (LinkageError unavailable) {
            // Se il sistema impedisce di caricare JNA, resta ciò che fa JavaFX.
            return null;
        }
    }
}
