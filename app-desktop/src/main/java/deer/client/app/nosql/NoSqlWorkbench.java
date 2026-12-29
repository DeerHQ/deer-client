package deer.client.app.nosql;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PasswordPrompt;
import deer.client.app.shell.ShellSettings;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.nosql.DocumentStore;
import deer.client.db.nosql.KeyValueStore;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlPlugin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.scene.control.TabPane;

/**
 * Apre i profili dei motori non SQL nella loro scheda, una per profilo: la
 * password dall'archivio credenziali (o chiesta, se il profilo ha un utente e
 * non la salva), la sola lettura della policy applicata al profilo, la
 * connessione aperta in background.
 */
public final class NoSqlWorkbench {
    private final AppContext app;
    private final TabPane editors;
    private final Map<String, NoSqlTab> open = new HashMap<>();
    private final Set<String> opening = new HashSet<>();
    private NoSqlConfirm confirm = NoSqlConfirm.dialogs();

    public NoSqlWorkbench(AppContext app, TabPane editors) {
        this.app = app;
        this.editors = editors;
    }

    /** Vero se il profilo è di un motore non SQL. */
    public boolean handles(ConnectionProfile profile) {
        return profile != null && app.noSql().handles(profile.driverId());
    }

    /** Le conferme da usare: le prove ne mettono una finta. */
    void setConfirm(NoSqlConfirm confirm) {
        this.confirm = confirm;
    }

    /** La scheda aperta del profilo. */
    Optional<NoSqlTab> tab(String profileId) {
        return Optional.ofNullable(open.get(profileId));
    }

    /** Vero se il profilo si sta aprendo. */
    public boolean opening(String profileId) {
        return opening.contains(profileId);
    }

    /** Apre lo spazio di lavoro del profilo, o lo mette davanti se è già aperto. */
    public void open(ConnectionProfile profile) {
        NoSqlTab existing = open.get(profile.id());
        if (existing != null && editors.getTabs().contains(existing)) {
            editors.getSelectionModel().select(existing);
            return;
        }
        Optional<NoSqlPlugin> plugin = app.noSql().byId(profile.driverId());
        if (plugin.isEmpty() || !opening.add(profile.id())) {
            return;
        }
        // L'archivio delle password del sistema può fermarsi: si legge fuori dal thread JavaFX.
        Fx.on(app.inBackground(() -> app.credentials().password(profile)).thenCompose(known -> known.isPresent()
                || profile.user().isEmpty()
                ? CompletableFuture.completedFuture(Optional.of(new Typed(known.orElse(Secret.of("")), false)))
                : app.questions().ask(() -> PasswordPrompt.ask(profile).map(typed -> new Typed(typed, true)))),
                password -> password.ifPresentOrElse(p -> open(profile, plugin.get(), p.password(), p.asked()),
                        () -> opening.remove(profile.id())),
                e -> {
                    opening.remove(profile.id());
                    Fx.error(I18n.t("connect.failed", profile.name()), e);
                });
    }

    /** La password, e se l'utente l'ha scritta adesso. */
    private record Typed(Secret password, boolean asked) {}

    private void open(ConnectionProfile profile, NoSqlPlugin plugin, Secret password, boolean remember) {
        ConnectionProfile policed = app.policy().apply(profile);
        CompletableFuture<NoSqlConnection> f = CompletableFuture.supplyAsync(() -> {
            try (password) {
                NoSqlConnection c = plugin.open(policed, password);
                if (remember) {
                    // Se l'archivio non la prende, si richiederà alla prossima apertura.
                    app.saveCredentials(app.credentials().remembering(profile, password));
                }
                return c;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background());
        Fx.on(f, c -> {
            opening.remove(profile.id());
            NoSqlTab tab = switch (c) {
                case DocumentStore d -> new DocumentWorkspace(policed, plugin, d, confirm);
                case KeyValueStore k -> new KeyValueWorkspace(policed, plugin, k, confirm);
                default -> null;
            };
            if (tab == null) {
                c.close();
                return;
            }
            tab.onClose(() -> open.remove(profile.id(), tab));
            open.put(profile.id(), tab);
            editors.getTabs().add(tab);
            editors.getSelectionModel().select(tab);
            // Per le connessioni recenti della pagina iniziale, come per quelle SQL.
            ShellSettings.current().update(s -> s.withUsed(profile.id(), System.currentTimeMillis()));
        }, e -> {
            opening.remove(profile.id());
            Fx.error(I18n.t("connect.failed", profile.name()), e);
        });
    }

    /** Chiude la scheda del profilo, se è aperta (prima di modificarlo o cancellarlo). */
    public void close(String profileId) {
        NoSqlTab tab = open.remove(profileId);
        if (tab != null) {
            editors.getTabs().remove(tab);
            tab.close();
        }
    }

    /** Chiude tutte le schede (all'uscita). */
    public void closeAll() {
        for (String id : List.copyOf(open.keySet())) {
            close(id);
        }
    }

    /** Crea un profilo non SQL nella cartella data; vero se salvato. */
    public boolean newConnection(String folder) {
        List<NoSqlPlugin> plugins = app.noSql().all();
        if (plugins.isEmpty()) {
            return false;
        }
        ConnectionProfile p = ConnectionProfile.create(I18n.t("nosql.conn.defaultName"), plugins.getFirst().id());
        if (folder != null && !folder.isEmpty()) {
            p = new ConnectionProfile(p.id(), p.name(), p.driverId(), "", 0, "", "", "", Map.of(), p.environment(),
                    folder, false, true, false);
        }
        return edit(p);
    }

    /** Modifica il profilo e lo salva, con la password nell'archivio; vero se salvato. */
    public boolean edit(ConnectionProfile profile) {
        Optional<NoSqlConnectionDialog.Result> result = NoSqlConnectionDialog.show(app, profile);
        if (result.isEmpty()) {
            return false;
        }
        NoSqlConnectionDialog.Result r = result.get();
        close(r.profile().id());
        try (Secret pw = r.password()) {
            app.saveConnection(r.profile(), pw, r.passwordChanged());
            return true;
        } catch (java.io.IOException e) {
            Fx.error(I18n.t("conn.saveFailed"), e);
            return false;
        }
    }
}
