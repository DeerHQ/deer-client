package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.connections.CredentialKeys;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.security.ColumnProtection;
import deer.client.engine.ScriptBinds;
import deer.client.platform.CredentialException;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.ProtectedParameters;
import java.sql.CallableStatement;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.scene.Node;
import javafx.scene.control.Label;

/**
 * La lettura in chiaro delle colonne protette: si accende per una
 * connessione, vale finché l'applicazione è aperta e parte sempre spenta.
 * La password del file di chiavi sta solo nell'archivio credenziali.
 */
public final class ProtectedRead {
    private static final Map<String, ColumnProtection> READING = new ConcurrentHashMap<>();
    private static final ObservableSet<String> SHOWN = FXCollections.observableSet();

    /** Chi ha letto in chiaro in questa esecuzione: le sue righe possono essere ancora a schermo. */
    private static final Set<String> READ = ConcurrentHashMap.newKeySet();
    private static final Object BADGE = new Object();
    private static final Object SOURCE = new Object();

    private ProtectedRead() {}

    public static boolean active(String profileId) {
        return READING.containsKey(profileId);
    }

    public static boolean active(ConnectionProfile profile) {
        return profile != null && active(profile.id());
    }

    /** Vero anche a lettura spenta: ciò che si è letto non va lasciato su disco. */
    public static boolean hasRead(ConnectionProfile profile) {
        return profile != null && READ.contains(profile.id());
    }

    /** Per scrivere su disco risultati già letti: vero se si possono tenere. */
    public static boolean confirmKeeping(ConnectionProfile... profiles) {
        Optional<ConnectionProfile> read = Arrays.stream(profiles).filter(ProtectedRead::hasRead).findFirst();
        return read.isEmpty() || Fx.confirm(I18n.t("admin.protect.leaveTitle"),
                I18n.t("admin.protect.keep", read.get().name()));
    }

    /** Tiene visibile il segno di una scheda finché la sua connessione legge in chiaro. */
    public static void onChange(Object owner, Node badge, Supplier<String> profileId) {
        watch(owner, badge, () -> active(profileId.get()));
    }

    private static void watch(Object owner, Node badge, BooleanSupplier shown) {
        InvalidationListener listener = o -> badge.setVisible(shown.getAsBoolean());
        // Il segno tiene il suo ascoltatore: chiusa la finestra, si libera.
        badge.getProperties().put(owner, listener);
        SHOWN.addListener(new WeakInvalidationListener(listener));
        listener.invalidated(SHOWN);
    }

    /** Il segno «in chiaro» per una finestra che mostra valori di queste connessioni. */
    public static Label badge(Supplier<ConnectionProfile[]> profiles) {
        Label badge = new Label(I18n.t("admin.protect.badge"));
        badge.getStyleClass().add("environment-badge");
        badge.setStyle("-fx-background-color: -dc-red; -fx-text-fill: white;");
        badge.managedProperty().bind(badge.visibleProperty());
        watch(BADGE, badge, () -> first(profiles.get()).isPresent());
        return badge;
    }

    /** Dopo che la finestra ha cambiato connessione. */
    public static void refresh(Node badge) {
        if (badge.getProperties().get(BADGE) instanceof InvalidationListener listener) {
            listener.invalidated(SHOWN);
        }
    }

    /** La prima delle connessioni che legge in chiaro; le {@code null} si saltano. */
    static Optional<ConnectionProfile> first(ConnectionProfile... profiles) {
        return Arrays.stream(profiles).filter(ProtectedRead::active).findFirst();
    }

    /** Dice di quali connessioni sono i valori mostrati sotto questo nodo. */
    public static void source(Node node, Supplier<ConnectionProfile[]> profiles) {
        node.getProperties().put(SOURCE, profiles);
    }

    /** Le connessioni del contenitore più vicino che le ha dichiarate. */
    static ConnectionProfile[] sourceOf(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n.hasProperties() && n.getProperties().get(SOURCE) instanceof Supplier<?> s) {
                return (ConnectionProfile[]) s.get();
            }
        }
        return new ConnectionProfile[0];
    }

    /**
     * Il solo controllo per ogni uscita dei valori: vero se possono uscire
     * dall'applicazione. Se una connessione legge in chiaro si chiede conferma.
     */
    public static boolean confirmLeaving(ConnectionProfile... profiles) {
        Optional<ConnectionProfile> clear = first(profiles);
        return clear.isEmpty() || Fx.confirm(I18n.t("admin.protect.leaveTitle"),
                I18n.t("admin.protect.leave", clear.get().name()));
    }

    /** Come {@link #confirmLeaving(ConnectionProfile...)}, per un pannello dentro una griglia. */
    public static boolean confirmLeaving(Node node) {
        return confirmLeaving(sourceOf(node));
    }

    /** Dove non si può chiedere conferma: il motivo del rifiuto, o vuoto. */
    public static Optional<String> refusal(ConnectionProfile... profiles) {
        return first(profiles).map(p -> I18n.t("admin.protect.unattended", p.name()));
    }

    /** Come {@link #refusal}, con un'eccezione. */
    public static void requireHidden(ConnectionProfile... profiles) {
        refusal(profiles).ifPresent(reason -> {
            throw new IllegalStateException(reason);
        });
    }

    /** L'istruzione con i valori come parametri; vuota se non ha valori. */
    public static Optional<ScriptBinds> binds(String profileId, String text, Map<String, ParamValue> values,
            SqlFlavor flavor) {
        ColumnProtection protection = READING.get(profileId);
        if (protection == null || values.isEmpty()) {
            return Optional.empty();
        }
        ProtectedParameters bound = ProtectedParameters.of(text, flavor, values);
        if (bound.values().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new ScriptBinds() {
            @Override
            public String sql() {
                return bound.sql();
            }

            @Override
            public void set(CallableStatement statement) throws java.sql.SQLException {
                protection.bind(statement, bound.sql(), bound.values());
            }

            @Override
            public void read(CallableStatement statement) {
                // Solo valori in ingresso.
            }
        });
    }

    /** Riapre la connessione con le chiavi; falso se la sessione non si può chiudere adesso. */
    static boolean start(AppContext app, ConnectionProfile profile, ColumnProtection protection, String keyStore,
            char[] password) {
        if (!app.sessions().disconnect(profile.id())) {
            return false;
        }
        app.connectionFactory().sessionProperties(profile.id(), protection.connectionProperties(keyStore, password));
        READING.put(profile.id(), protection);
        READ.add(profile.id());
        SHOWN.add(profile.id());
        try (Secret secret = Secret.of(password)) {
            app.saveCredentials(app.credentials().rememberingSecret(secretKey(profile), secret,
                    profile.savePassword()));
        }
        return true;
    }

    static boolean stop(AppContext app, ConnectionProfile profile) {
        if (!app.sessions().disconnect(profile.id())) {
            return false;
        }
        app.connectionFactory().sessionProperties(profile.id(), null);
        READING.remove(profile.id());
        SHOWN.remove(profile.id());
        return true;
    }

    /** Solo per le prove: accende la lettura in chiaro senza un server. */
    static void forTest(String profileId, ColumnProtection protection) {
        if (protection == null) {
            READING.remove(profileId);
        } else {
            READING.put(profileId, protection);
            READ.add(profileId);
        }
    }

    private static String secretKey(ConnectionProfile profile) {
        return CredentialKeys.service("keystore", profile.id());
    }

    /** La password salvata del file di chiavi; da chiamare fuori dal thread dell'interfaccia. */
    static char[] savedPassword(AppContext app, ConnectionProfile profile) {
        try (Secret s = app.credentials().secret(secretKey(profile)).orElse(null)) {
            return s == null ? new char[0] : s.chars();
        } catch (CredentialException e) {
            return new char[0];
        }
    }
}
