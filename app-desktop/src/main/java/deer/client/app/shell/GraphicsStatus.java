package deer.client.app.shell;

import deer.client.app.I18n;
import deer.client.app.automation.Notifications;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.stage.Screen;

/**
 * Come JavaFX disegna su questo computer: con la scheda grafica o con il
 * processore, e con quale scala per ogni schermo. Va nel rapporto di
 * diagnostica; su Windows, dove Direct3D è la norma, il passaggio al disegno
 * software si segnala nel centro notifiche perché rallenta lo scorrimento. Si usa sul thread JavaFX.
 */
public final class GraphicsStatus {
    private GraphicsStatus() {}

    /**
     * {@code true} se disegna la scheda grafica. JavaFX non dice il nome della
     * pipeline con un'API pubblica: la grafica 3D però c'è con Direct3D, OpenGL
     * e Metal e manca nella pipeline software.
     */
    public static boolean accelerated() {
        return Platform.isSupported(ConditionalFeature.SCENE3D);
    }

    /** Le righe per il rapporto di diagnostica. */
    static List<String> describe() {
        String order = System.getProperty("prism.order");
        String screens = Screen.getScreens().stream()
                .map(s -> String.format(Locale.ROOT, "%.0fx%.0f al %.0f%%", s.getBounds().getWidth(),
                        s.getBounds().getHeight(), s.getOutputScaleX() * 100))
                .collect(Collectors.joining(", "));
        return List.of("grafica: " + (accelerated() ? "scheda grafica" : "software")
                + (order == null ? "" : " (prism.order=" + order + ")"), "schermi: " + screens);
    }

    /** All'avvio: avvisa, senza finestre, se su Windows si disegna con il processore. */
    public static void warnIfSoftware() {
        if (shouldWarn(System.getProperty("os.name", ""), accelerated(), System.getProperty("prism.order"))) {
            Notifications.add(Notifications.Level.WARNING, I18n.t("graphics.software.title"),
                    I18n.t("graphics.software.text"));
        }
    }

    /**
     * Se avvisare: solo su Windows, e non quando il disegno software è stato
     * chiesto con {@code -Dprism.order=sw}.
     */
    static boolean shouldWarn(String osName, boolean accelerated, String prismOrder) {
        boolean windows = osName.toLowerCase(Locale.ROOT).startsWith("windows");
        boolean chosen = prismOrder != null && prismOrder.strip().toLowerCase(Locale.ROOT).startsWith("sw");
        return windows && !accelerated && !chosen;
    }
}
