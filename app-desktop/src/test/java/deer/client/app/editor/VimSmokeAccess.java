package deer.client.app.editor;

/** Per le prove fuori dal pacchetto: un comando «:» di Vim nella scheda, come dalla sua riga. */
public final class VimSmokeAccess {
    private VimSmokeAccess() {}

    public static void command(SqlEditorTab tab, String command) {
        tab.writing().vim().command(':', command);
    }
}
