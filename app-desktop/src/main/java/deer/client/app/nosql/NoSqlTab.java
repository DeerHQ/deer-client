package deer.client.app.nosql;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.ReadOnlyMode;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.WriteGate;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;

/**
 * Quello che hanno in comune gli spazi di lavoro non SQL: la connessione,
 * usata da un solo thread in background (mai da quello dell'interfaccia),
 * la riga di stato, le conferme e la chiusura della connessione con la scheda.
 */
abstract class NoSqlTab extends Tab {
    protected final ConnectionProfile profile;
    protected final NoSqlPlugin plugin;
    protected final NoSqlConfirm confirm;
    protected final Label status = new Label();
    private final NoSqlConnection connection;
    private final ExecutorService worker;
    protected final SimpleBooleanProperty locked = new SimpleBooleanProperty();
    private final Consumer<Boolean> onLock = ignored -> Platform.runLater(() -> locked.set(readOnly()));
    private int running;
    private boolean closed;
    private Runnable onClose = () -> { };

    NoSqlTab(ConnectionProfile profile, NoSqlPlugin plugin, NoSqlConnection connection, NoSqlConfirm confirm) {
        this.profile = profile;
        this.plugin = plugin;
        this.connection = connection;
        this.confirm = confirm;
        this.worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("nosql-" + profile.id()).factory());
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        setText(profile.name());
        setTooltip(new javafx.scene.control.Tooltip(plugin.displayName() + " · " + plugin.address(profile)));
        ReadOnlyMode.addListener(onLock);
        locked.set(readOnly());
        setOnClosed(e -> close());
    }

    /** Il profilo della scheda. */
    public ConnectionProfile profile() {
        return profile;
    }

    /** Vero se la connessione rifiuta le scritture. */
    public boolean readOnly() {
        return connection.readOnly() || ReadOnlyMode.isOn();
    }

    protected void bindHeader(Label header, String suffix) {
        header.textProperty().bind(javafx.beans.binding.Bindings.when(locked)
                .then(plugin.address(profile) + " · " + I18n.t("nosql.readOnlyBadge") + suffix)
                .otherwise(plugin.address(profile) + suffix));
    }

    /** Vero mentre un lavoro è in corso sul server. */
    public boolean busy() {
        return running > 0;
    }

    /** Il testo della riga di stato, per le prove. */
    public String statusText() {
        return status.getText();
    }

    /** Un lavoro sul server, in background; l'esito torna sul thread dell'interfaccia. */
    protected <T> void work(Callable<T> task, Consumer<T> ok) {
        running++;
        status.setText(I18n.t("nosql.working"));
        CompletableFuture<T> f = CompletableFuture.supplyAsync(() -> {
            try {
                return task.call();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, worker);
        Fx.on(f, v -> {
            running--;
            status.setText("");
            ok.accept(v);
        }, e -> {
            running--;
            failed(e);
        });
    }

    /** Un errore del server: nella riga di stato e in una finestra. */
    protected void failed(Throwable e) {
        status.setText(Fx.message(e));
        if (Fx.unwrap(e) instanceof NoSqlReadOnlyException) {
            if (ReadOnlyMode.isOn()) {
                status.setText(I18n.t("readonly.on"));
            }
            confirm.refused(Fx.message(e));
        } else if (!(Fx.unwrap(e) instanceof IllegalArgumentException)) {
            Fx.error(I18n.t("nosql.errorTitle", profile.name()), e);
        }
    }

    /**
     * Decide e chiede conferma prima di un comando: vero se si può eseguire.
     *
     * @param name il nome breve del comando, per la seconda conferma di uno pericoloso
     */
    protected boolean allowed(WriteGate.Decision decision, String name, String text) {
        return switch (decision) {
            case RUN -> true;
            case CONFIRM -> confirm.write(I18n.t("nosql.confirm.title"), text);
            case CONFIRM_TWICE -> confirm.dangerous(name, text);
            case REFUSE -> {
                status.setText(I18n.t(ReadOnlyMode.isOn() ? "readonly.on" : "nosql.readOnly"));
                confirm.refused(text);
                yield false;
            }
        };
    }

    /** Chi vuole sapere che la scheda si è chiusa. */
    void onClose(Runnable r) {
        onClose = r;
    }

    /** Chiude la connessione dopo l'ultimo lavoro; una volta sola. */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        ReadOnlyMode.removeListener(onLock);
        worker.execute(connection::close);
        worker.shutdown();
        onClose.run();
    }
}
