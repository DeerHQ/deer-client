package deer.client.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import deer.client.platform.TitleBar;

/** La barra del titolo di Windows segue il tema dell'app solo se l'app lo chiede. */
public final class WindowsTitleBar implements TitleBar {
    /** {@code DWMWA_USE_IMMERSIVE_DARK_MODE} di dwmapi.h: un BOOL. */
    static final int USE_IMMERSIVE_DARK_MODE = 20;

    interface DwmApi extends StdCallLibrary {
        int DwmSetWindowAttribute(Pointer window, int attribute, IntByReference value, int size);

        int DwmGetWindowAttribute(Pointer window, int attribute, IntByReference value, int size);
    }

    private final DwmApi dwm = load();

    @Override
    public void setDark(long window, boolean dark) {
        if (dwm != null) {
            // Un Windows che non ha l'attributo risponde con un errore: la barra resta com'è.
            dwm.DwmSetWindowAttribute(new Pointer(window), USE_IMMERSIVE_DARK_MODE, new IntByReference(dark ? 1 : 0),
                    Integer.BYTES);
        }
    }

    static DwmApi load() {
        try {
            return Native.load("dwmapi", DwmApi.class);
        } catch (LinkageError unavailable) {
            // Se il sistema impedisce di caricare JNA, la barra resta chiara.
            return null;
        }
    }
}
