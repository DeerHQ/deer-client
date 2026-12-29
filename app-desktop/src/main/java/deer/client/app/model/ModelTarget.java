package deer.client.app.model;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.beans.binding.BooleanBinding;
import javafx.geometry.Pos;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/**
 * La scelta di una connessione e di uno schema, per applicare il modello,
 * confrontarlo o ricavarlo: gli schemi si leggono quando si sceglie la
 * connessione, come nel confronto di schemi.
 */
final class ModelTarget {
    private final AppContext app;
    final ComboBox<ConnectionProfile> profile = new ComboBox<>();
    final ComboBox<SchemaRef> schema = new ComboBox<>();
    private final Label status = new Label();
    private final HBox box;

    ModelTarget(AppContext app) {
        this.app = app;
        A11y.name(profile, I18n.t("model.target.connection"));
        A11y.name(schema, I18n.t("model.target.schema"));
        profile.getItems().setAll(app.connections().all());
        profile.setPromptText(I18n.t("model.target.chooseConnection"));
        profile.setConverter(ModelDialogs.converter(ConnectionProfile::name));
        schema.setPromptText(I18n.t("model.target.chooseSchema"));
        schema.setConverter(ModelDialogs.converter(SchemaRef::label));
        profile.setPrefWidth(230);
        schema.setPrefWidth(180);
        status.getStyleClass().add("muted");
        profile.valueProperty().addListener((o, a, b) -> {
            if (b != null) {
                loadSchemas(b);
            } else {
                schema.getItems().clear();
                schema.setValue(null);
                status.setText("");
            }
        });
        box = new HBox(8, ModelDialogs.label(I18n.t("model.target.connection"), profile), profile,
                ModelDialogs.label(I18n.t("model.target.schema"), schema), schema, status);
        box.setAlignment(Pos.CENTER_LEFT);
    }

    /** I controlli, in riga. */
    HBox node() {
        return box;
    }

    /** Sceglie una connessione che non è nell'elenco salvato (serve alle prove). */
    void choose(ConnectionProfile p) {
        if (!profile.getItems().contains(p)) {
            profile.getItems().add(p);
        }
        profile.setValue(p);
    }

    /**
     * Mette nell'elenco le connessioni come sono salvate adesso, dopo che quella scelta è stata tolta o
     * cambiata: gli schemi si rileggono.
     */
    void reload() {
        ConnectionProfile chosen = profile.getValue();
        profile.getItems().setAll(app.connections().all());
        profile.setValue(chosen == null ? null : app.connections().byId(chosen.id()).orElse(null));
    }

    /** Vero finché non c'è uno schema scelto: senza, lo script finirebbe in quello predefinito. */
    BooleanBinding incomplete() {
        return profile.valueProperty().isNull().or(schema.valueProperty().isNull());
    }

    /** Il plugin della connessione scelta. */
    Optional<DatabasePlugin> plugin() {
        ConnectionProfile p = profile.getValue();
        return p == null ? Optional.empty() : app.plugins().byId(p.driverId());
    }

    /** Lo schema scelto, o quello senza nome se il database non ne ha. */
    SchemaRef schemaRef() {
        return schema.getValue() == null ? new SchemaRef(null, null) : schema.getValue();
    }

    private void loadSchemas(ConnectionProfile p) {
        schema.getItems().clear();
        // Lo schema della connessione di prima non vale per questa.
        schema.setValue(null);
        status.setText(I18n.t("model.target.reading"));
        Fx.on(metadata(app, p).thenCompose(md -> SchemaCompareView.schemas(app.sessions().metadataCache(p.id()), md)),
                refs -> {
            if (!p.equals(profile.getValue())) {
                return;
            }
            status.setText("");
            schema.getItems().setAll(refs);
            if (!refs.isEmpty()) {
                schema.setValue(refs.getFirst());
            }
        }, e -> {
            if (p.equals(profile.getValue())) {
                status.setText(Fx.message(e));
            }
        });
    }

    /** Le tabelle dello schema, con gli indici. Va chiamato dal thread JavaFX. */
    static CompletableFuture<List<TableInfo>> tables(AppContext app, ConnectionProfile profile, SchemaRef ref) {
        boolean generation = app.plugins().byId(profile.driverId()).filter(DatabasePlugin::modelsColumnGeneration)
                .isPresent();
        return metadata(app, profile).thenCompose(md -> tables(md, ref, generation));
    }

    /** Come sopra; {@code generation} legge anche come si generano i valori delle colonne. */
    static CompletableFuture<List<TableInfo>> tables(MetadataService md, SchemaRef ref, boolean generation) {
        return md.schemaModel(ref.catalog(), ref.schema())
                .thenCompose(all -> SchemaCompareView.withIndexes(md, all.stream()
                        .filter(t -> t.table().kind() == MetaKind.TABLE).toList()))
                .thenCompose(tables -> generation ? md.comparableTables(tables)
                        : CompletableFuture.completedFuture(tables));
    }

    static CompletableFuture<MetadataService> metadata(AppContext app, ConnectionProfile profile) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }
}
