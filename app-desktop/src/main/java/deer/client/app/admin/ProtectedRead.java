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
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.scene.Node;

/**
 * La lettura in chiaro delle colonne protette: si accende per una
 * connessione, vale finché l'applicazione è aperta e parte sempre spenta.
 * La password del file di chiavi sta solo nell'archivio credenziali.
 */
public final class ProtectedRead {
    private static final Map<String, ColumnProtection> READING = new ConcurrentHashMap<>();
    private static final ObservableSet<String> SHOWN = FXCollections.observableSet();

    private ProtectedRead() {}

    public static boolean active(String profileId) {
        return READING.containsKey(profileId);
    }

    /** Tiene visibile il segno di una scheda finché la sua connessione legge in chiaro. */
    public static void onChange(Object owner, Node badge, Supplier<String> profileId) {
        InvalidationListener listener = o -> badge.setVisible(active(profileId.get()));
        // La scheda tiene l'ascoltatore attraverso il suo segno: chiusa, si libera.
        badge.getProperties().put(owner, listener);
        SHOWN.addListener(new WeakInvalidationListener(listener));
    }

    /** Vero se si può copiare o esportare: in chiaro si chiede conferma. */
    public static boolean confirmLeaving(ConnectionProfile profile) {
        return profile == null || !active(profile.id())
                || Fx.confirm(I18n.t("admin.protect.leaveTitle"), I18n.t("admin.protect.leave", profile.name()));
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
                protection.bind(statement, bound.values());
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
