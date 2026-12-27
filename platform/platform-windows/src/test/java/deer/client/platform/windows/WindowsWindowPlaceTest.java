package deer.client.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.win32.StdCallLibrary;
import deer.client.platform.WindowPlace;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Gira solo su Windows, con una finestra che non si mostra mai. */
@EnabledOnOs(OS.WINDOWS)
class WindowsWindowPlaceTest {
    private static final int OVERLAPPED_WINDOW = 0x00CF0000;

    interface User32 extends StdCallLibrary {
        Pointer CreateWindowExW(int extended, WString type, WString title, int style, int x, int y, int width,
                int height, Pointer parent, Pointer menu, Pointer instance, Pointer parameter);

        boolean DestroyWindow(Pointer window);

        int GetDpiForWindow(Pointer window);
    }

    @Test
    void di_una_finestra_dice_lo_schermo_e_la_scala() {
        User32 user = Native.load("user32", User32.class);
        Pointer window = user.CreateWindowExW(0, new WString("STATIC"), new WString("prova"), OVERLAPPED_WINDOW,
                0, 0, 200, 100, null, null, null, null);
        assertNotNull(window);
        try {
            WindowPlace.Place place = new WindowsWindowPlace().of(Pointer.nativeValue(window)).orElseThrow();
            assertNotEquals(0, place.screen());
            assertEquals(user.GetDpiForWindow(window) / 96.0, place.scale());
        } finally {
            user.DestroyWindow(window);
        }
    }

    @Test
    void una_finestra_che_non_c_e_piu_non_sta_da_nessuna_parte() {
        assertEquals(Optional.empty(), new WindowsWindowPlace().of(0));
    }
}
