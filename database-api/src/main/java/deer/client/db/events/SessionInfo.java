package deer.client.db.events;

/** Una sessione di eventi del server; {@code system} se è del motore e non si tocca. */
public record SessionInfo(String name, boolean running, boolean system) {
    /** Vero se l'ha creata l'applicazione. */
    public boolean own() {
        return name.startsWith(EventSessions.OWN_PREFIX);
    }
}
