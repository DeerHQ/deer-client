package deer.client.app.insight;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;

/** Quello che le finestre di analisi chiedono alla finestra principale. */
public interface InsightHost {
    /** Apre un editor con il testo dato, senza eseguirlo. */
    void openEditor(ConnectionProfile profile, String sql);

    /** Apre l'editor di un oggetto. */
    void openObject(ConnectionProfile profile, MetaNode node);
}
