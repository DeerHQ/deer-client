package deer.client.app.objects;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;

/**
 * La scheda di un oggetto, aperta o ancora in attesa di costruirsi: conta per
 * il titolo delle altre ({@link ObjectEditorTab#retitle}).
 */
public interface TabOfObject {
    ConnectionProfile profile();

    MetaNode node();
}
