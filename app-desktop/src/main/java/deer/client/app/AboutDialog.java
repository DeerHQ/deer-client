package deer.client.app;

import java.util.Optional;

/** «Informazioni»: versioni, sistema e cartelle. */
final class AboutDialog {
    private AboutDialog() {}

    /** Apre la finestra e aspetta che si chiuda. */
    static void show(AppContext app) {
        var p = app.platform();
        String version = Optional.ofNullable(MainWindow.class.getPackage().getImplementationVersion()).orElse("dev");
        Fx.infoAlert(I18n.t("menu.about"), "Deer Client " + version + "\n\n"
                + "Java " + Runtime.version() + " · JavaFX " + System.getProperty("javafx.runtime.version", "?") + "\n"
                + p.os() + " " + p.architecture() + "\n"
                + I18n.t("prefs.credentials") + ": " + CredentialStoreNames.of(p.credentials()) + "\n"
                + I18n.t("prefs.directories") + ": " + p.directories().config()
                + (p.directories().portable() ? " (" + I18n.t("prefs.portable") + ")" : "")).showAndWait();
    }
}
