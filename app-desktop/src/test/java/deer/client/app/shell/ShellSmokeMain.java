package deer.client.app.shell;

/** Avvia {@link ShellSmoke}: sul class path la classe main non estende Application. */
public final class ShellSmokeMain {
    private ShellSmokeMain() {}

    public static void main(String[] args) {
        javafx.application.Application.launch(ShellSmoke.class, args);
    }
}
