package deer.client.platform.windows;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Gira solo su Windows, con una finestra che non si mostra mai. */
@EnabledOnOs(OS.WINDOWS)
class WindowsTitleBarTest {
    private static final int OVERLAPPED_WINDOW = 0x00CF0000;

    interface User32 extends StdCallLibrary {
        Pointer CreateWindowExW(int extended, WString type, WString title, int style, int x, int y, int width,
                int height, Pointer parent, Pointer menu, Pointer instance, Pointer parameter);

        boolean DestroyWindow(Pointer window);
    }

    @Test
    void laBarraDiventaScuraETornaChiara() {
        User32 user = Native.load("user32", User32.class);
        Pointer window = user.CreateWindowExW(0, new WString("STATIC"), new WString("prova"), OVERLAPPED_WINDOW,
                0, 0, 200, 100, null, null, null, null);
        assertNotNull(window);
        try {
            var bar = new WindowsTitleBar();
            bar.setDark(Pointer.nativeValue(window), true);
            assertEquals(1, dark(window));
            bar.setDark(Pointer.nativeValue(window), false);
            assertEquals(0, dark(window));
        } finally {
            user.DestroyWindow(window);
        }
    }

    @Test
    void unaFinestraCheNonCEPiuNonDaErrore() {
        assertDoesNotThrow(() -> new WindowsTitleBar().setDark(0, true));
    }

    private static int dark(Pointer window) {
        IntByReference value = new IntByReference(-1);
        assertEquals(0, WindowsTitleBar.load().DwmGetWindowAttribute(window, WindowsTitleBar.USE_IMMERSIVE_DARK_MODE,
                value, Integer.BYTES));
        return value.getValue();
    }
}
