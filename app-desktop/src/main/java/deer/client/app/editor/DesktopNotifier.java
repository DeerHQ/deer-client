package deer.client.app.editor;

import java.awt.GraphicsEnvironment;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Una notifica del sistema, con l'area di notifica di AWT, quando c'è. Su un
 * sistema senza area di notifica (o senza grafica) non fa nulla e lo dice:
 * chi chiama mostra comunque l'avviso dentro l'applicazione.
 */
final class DesktopNotifier {
    private static final Logger LOG = LoggerFactory.getLogger(DesktopNotifier.class);
    /** AWT vuole il suo thread: le notifiche girano su un thread solo, fuori da quello di JavaFX. */
    private static final ExecutorService AWT = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
            .name("notifiche").factory());
    private static final java.util.concurrent.ScheduledExecutorService LATER =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("notifiche-fine").factory());

    private DesktopNotifier() {}

    /** @return vero se il sistema ha un'area di notifica che AWT sa usare */
    static boolean available() {
        try {
            return !GraphicsEnvironment.isHeadless() && SystemTray.isSupported();
        } catch (RuntimeException | Error e) {
            return false;
        }
    }

    /**
     * Mostra la notifica, se il sistema lo permette. L'icona nell'area di
     * notifica si toglie dopo qualche secondo.
     *
     * @param title il titolo
     * @param text il testo
     * @return vero se la notifica è partita
     */
    static boolean notify(String title, String text) {
        if (!available()) {
            return false;
        }
        AWT.execute(() -> {
            try {
                SystemTray tray = SystemTray.getSystemTray();
                java.awt.Dimension size = tray.getTrayIconSize();
                BufferedImage image = new BufferedImage(Math.max(16, size.width), Math.max(16, size.height),
                        BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D g = image.createGraphics();
                g.setColor(new java.awt.Color(0x24, 0x69, 0xef));
                g.fillOval(1, 1, image.getWidth() - 2, image.getHeight() - 2);
                g.dispose();
                TrayIcon icon = new TrayIcon(image, "Deer Client");
                icon.setImageAutoSize(true);
                tray.add(icon);
                icon.displayMessage(title, text, TrayIcon.MessageType.INFO);
                LATER.schedule(() -> AWT.execute(() -> tray.remove(icon)), 15, TimeUnit.SECONDS);
            } catch (java.awt.AWTException | RuntimeException | Error e) {
                LOG.info("Notifica del sistema non mostrata: {}", e.getMessage());
            }
        });
        return true;
    }
}
