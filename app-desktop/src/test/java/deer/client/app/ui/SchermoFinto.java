package deer.client.app.ui;

import com.sun.glass.ui.Screen;
import com.sun.javafx.stage.WindowHelper;
import javafx.stage.Window;

/** Un secondo schermo con un'altra scala, che i runner non hanno. Solo per le prove. */
public final class SchermoFinto {
    private SchermoFinto() {}

    /** Fa a una finestra aperta ciò che le fa {@link WindowScales} quando Windows la mette su uno schermo così. */
    public static void move(Window window, double scale) {
        long handle = WindowHelper.getPeer(window).getRawHandle();
        com.sun.glass.ui.Window glass = com.sun.glass.ui.Window.getWindows().stream()
                .filter(w -> w.getRawHandle() == handle).findFirst().orElseThrow();
        Screen s = glass.getScreen();
        float to = (float) scale;
        Screen other = new Screen(s.getNativeScreen(), s.getDepth(), s.getX(), s.getY(), s.getWidth(), s.getHeight(),
                s.getPlatformX(), s.getPlatformY(), s.getPlatformWidth(), s.getPlatformHeight(), s.getVisibleX(),
                s.getVisibleY(), s.getVisibleWidth(), s.getVisibleHeight(), s.getResolutionX(), s.getResolutionY(),
                to, to, to, to);
        try {
            WindowScales.move(WindowScales.Internals.load(), glass, other);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
