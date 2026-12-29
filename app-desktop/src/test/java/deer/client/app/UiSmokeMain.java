package deer.client.app;

/** Avvia {@link UiSmoke}: sul class path la classe main non estende Application. */
public final class UiSmokeMain {
    private UiSmokeMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("bottoni")) {
            // Passa dall'avvio vero (Launcher), non da UiSmoke.
            ButtonsSmoke.main(java.util.List.of(args).subList(1, args.length));
            return;
        }
        // Come Launcher: i log nella cartella dell'app, non in quella corrente.
        var dirs = deer.client.platform.common.DirectoryResolver.resolve();
        System.setProperty("deerclient.logs", dirs.logs().toString());
        deer.client.app.ui.PlatformFonts.prepare(dirs.cache());
        javafx.application.Application.launch(UiSmoke.class, args);
    }
}
