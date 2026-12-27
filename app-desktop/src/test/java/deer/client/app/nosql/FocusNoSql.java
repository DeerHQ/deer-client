package deer.client.app.nosql;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.nosql.DocumentStore;
import java.util.Map;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;

/** La finestra del documento JSON, sul motore finto in memoria, per il modo «tastiera» di UiSmoke. */
public final class FocusNoSql {
    private FocusNoSql() {}

    /** Apre «Inserisci» su una collezione finta; torna quando la finestra si chiude. */
    public static void insertDocument() {
        FakeDocuments fake = new FakeDocuments();
        ConnectionProfile profile = new ConnectionProfile("fuoco-doc", "Documenti finti", FakeDocuments.ID, "", 0,
                "negozio", "", "", Map.of(), Environment.DEV, "NoSQL", false, true, false);
        DocumentWorkspace workspace = new DocumentWorkspace(profile, fake, (DocumentStore) fake.open(profile, null),
                new RecordingConfirm());
        workspace.open("negozio", "ordini");
        Stage stage = new Stage();
        stage.setScene(new Scene(new TabPane((Tab) workspace), 900, 600));
        stage.show();
        stage.getScene().getRoot().applyCss();
        stage.getScene().getRoot().layout();
        try {
            stage.getScene().getRoot().lookupAll(".button").stream()
                    .filter(n -> n instanceof Button b
                            && deer.client.app.I18n.t("nosql.doc.insert").equals(b.getText()))
                    .findFirst().map(Button.class::cast).orElseThrow().fire();
        } finally {
            stage.close();
        }
    }
}
