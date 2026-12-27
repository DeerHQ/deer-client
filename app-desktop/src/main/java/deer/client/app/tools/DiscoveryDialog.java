package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.engine.discovery.LocalDiscovery;
import deer.client.engine.discovery.Proposal;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

/**
 * Trova i database sul computer e li propone come connessioni: porte note
 * aperte in locale, container Docker, e in una cartella scelta file di
 * database, {@code .env} e Compose ({@link LocalDiscovery}). Si scelgono le
 * righe, si crea un profilo per ognuna; se più driver vanno bene si chiede
 * quale. Una password trovata in un file non si salva mai senza chiedere, e
 * il pulsante predefinito della domanda è «no».
 */
public final class DiscoveryDialog {
    private DiscoveryDialog() {}

    /** Una riga della tabella: la proposta, se è scelta, se esiste già un profilo uguale. */
    static final class Row {
        final Proposal proposal;
        final boolean known;
        final BooleanProperty selected;

        Row(Proposal proposal, boolean known) {
            this.proposal = proposal;
            this.known = known;
            this.selected = new SimpleBooleanProperty(!known);
        }
    }

    /** Apre la finestra. */
    public static void show(AppContext app) {
        open(app, () -> { }, null);
    }

    /**
     * Apre la finestra e la restituisce, già mostrata.
     *
     * @param onChanged chiamato quando si creano profili
     * @param folder una cartella in cui cercare subito, o {@code null}
     */
    public static Stage open(AppContext app, Runnable onChanged, Path folder) {
        LocalDiscovery discovery = new LocalDiscovery(app.plugins().all());
        TableView<Row> table = A11y.name(new TableView<>(), I18n.t("discovery.table"));
        table.setEditable(true);
        table.setPlaceholder(new Label(I18n.t("discovery.empty")));
        TableColumn<Row, Boolean> check = new TableColumn<>(I18n.t("discovery.col.use"));
        check.setCellValueFactory(d -> d.getValue().selected);
        check.setCellFactory(CheckBoxTableCell.forTableColumn(check));
        check.setEditable(true);
        check.setPrefWidth(60);
        table.getColumns().add(check);
        table.getColumns().add(column(I18n.t("discovery.col.name"), r -> r.proposal.name(), 200));
        table.getColumns().add(column(I18n.t("discovery.col.driver"), r -> drivers(r.proposal), 150));
        table.getColumns().add(column(I18n.t("discovery.col.address"), r -> address(r.proposal), 220));
        table.getColumns().add(column(I18n.t("discovery.col.user"), r -> r.proposal.user(), 100));
        table.getColumns().add(column(I18n.t("discovery.col.source"), r -> source(r.proposal), 260));
        table.getColumns().add(column(I18n.t("discovery.col.notes"), DiscoveryDialog::notes, 200));
        table.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (e.getCode() == javafx.scene.input.KeyCode.SPACE && r != null) {
                r.selected.set(!r.selected.get());
                e.consume();
            }
        });

        Label status = new Label(I18n.t("discovery.intro"));
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        Button scanComputer = new Button(I18n.t("discovery.scanComputer"));
        Button scanFolder = new Button(I18n.t("discovery.scanFolder"));
        Button create = new Button(I18n.t("discovery.create"));
        create.setDisable(true);
        List<Proposal> shown = new ArrayList<>();

        java.util.function.Consumer<List<Proposal>> fill = found -> {
            closeSecrets(shown);
            shown.clear();
            shown.addAll(found);
            List<ConnectionProfile> profiles = app.connections().all();
            table.getItems().setAll(found.stream().map(p -> new Row(p, alreadyKnown(p, profiles))).toList());
            create.setDisable(found.isEmpty());
        };
        Runnable busy = () -> {
            scanComputer.setDisable(true);
            scanFolder.setDisable(true);
        };
        Runnable idle = () -> {
            scanComputer.setDisable(false);
            scanFolder.setDisable(false);
        };

        scanComputer.setOnAction(e -> {
            busy.run();
            status.setText(I18n.t("discovery.scanning"));
            CompletableFuture<Scan> future = CompletableFuture.supplyAsync(() -> scanComputer(discovery),
                    app.background());
            app.tasks().track(I18n.t("discovery.scanning"), future);
            Fx.on(future, scan -> {
                idle.run();
                fill.accept(scan.proposals());
                String text = I18n.t("discovery.found", scan.proposals().size());
                if (!scan.dockerProblem().isEmpty()) {
                    text += " " + I18n.t("discovery.dockerFailed", scan.dockerProblem());
                } else if (!scan.dockerPresent()) {
                    text += " " + I18n.t("discovery.noDocker");
                }
                status.setText(text);
            }, err -> {
                idle.run();
                status.setText(Fx.message(err));
            });
        });
        java.util.function.Consumer<Path> folderScan = dir -> {
            busy.run();
            status.setText(I18n.t("discovery.scanningFolder", dir.toString()));
            CompletableFuture<List<Proposal>> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return discovery.scanFolder(dir);
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, app.background());
            app.tasks().track(I18n.t("discovery.scanningFolder", dir.toString()), future);
            Fx.on(future, found -> {
                idle.run();
                fill.accept(found);
                status.setText(I18n.t("discovery.found", found.size()));
            }, err -> {
                idle.run();
                status.setText(Fx.message(err));
            });
        };
        scanFolder.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle(I18n.t("discovery.chooseFolder"));
            File dir = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, table.getScene().getWindow());
            if (dir != null) {
                folderScan.accept(dir.toPath());
            }
        });
        create.setOnAction(e -> {
            List<Row> chosen = table.getItems().stream().filter(r -> r.selected.get()).toList();
            if (chosen.isEmpty()) {
                status.setText(I18n.t("discovery.noneChosen"));
                return;
            }
            int created = createProfiles(app, chosen);
            for (Row r : chosen) {
                r.selected.set(false);
            }
            status.setText(I18n.t("discovery.created", created));
            if (created > 0) {
                onChanged.run();
            }
        });

        HBox buttons = new HBox(8, scanComputer, scanFolder);
        VBox root = new VBox(10, buttons, table, new HBox(8, create), status);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(I18n.t("discovery.title"), root, 1040, 520);
        stage.setOnHidden(e -> closeSecrets(shown));
        if (folder != null) {
            folderScan.accept(folder);
        }
        return stage;
    }

    /**
     * L'esito della ricerca sul computer.
     *
     * @param proposals porte e container
     * @param dockerPresent vero se il programma docker c'è
     * @param dockerProblem perché docker non ha risposto, vuoto se ha risposto
     */
    record Scan(List<Proposal> proposals, boolean dockerPresent, String dockerProblem) {}

    static Scan scanComputer(LocalDiscovery discovery) {
        List<Proposal> ports = discovery.scanPorts();
        boolean present = discovery.dockerAvailable();
        List<Proposal> docker = List.of();
        String problem = "";
        if (present) {
            try {
                docker = discovery.scanDocker();
            } catch (IOException e) {
                problem = Fx.message(e);
            }
        }
        return new Scan(LocalDiscovery.merge(ports, docker), present, problem);
    }

    /** Crea i profili delle righe scelte; chiede il driver se serve e, a parte, se salvare le password. */
    private static int createProfiles(AppContext app, List<Row> chosen) {
        int created = 0;
        List<FoundPasswords.Pending> withPassword = new ArrayList<>();
        for (Row r : chosen) {
            Optional<DatabasePlugin> plugin = DriverChooserDialog.choose(app, r.proposal.name(),
                    r.proposal.candidates());
            if (plugin.isEmpty()) {
                continue;
            }
            ConnectionProfile profile = r.proposal.toProfile(plugin.get());
            try {
                app.connections().keep(profile);
                created++;
                if (r.proposal.hasPassword()) {
                    withPassword.add(new FoundPasswords.Pending(profile, r.proposal.password()));
                }
            } catch (IOException ex) {
                Fx.error(I18n.t("discovery.title"), ex);
            }
        }
        if (created > 0) {
            app.saveConnections();
        }
        if (!withPassword.isEmpty()) {
            List<String> lines = withPassword.stream().map(p -> p.profile().name() + "  ←  "
                    + address(p.profile())).toList();
            if (FoundPasswords.ask(I18n.t("discovery.storePasswords", withPassword.size()), lines)) {
                FoundPasswords.store(app, withPassword);
            }
        }
        return created;
    }

    /**
     * Vero se esiste già un profilo per lo stesso database: stesso driver tra
     * i candidati, stesso server (gli indirizzi locali valgono uno), stessa
     * porta e, se la proposta lo dice, stesso database.
     */
    static boolean alreadyKnown(Proposal p, List<ConnectionProfile> profiles) {
        for (ConnectionProfile profile : profiles) {
            Optional<DatabasePlugin> plugin = p.candidates().stream()
                    .filter(c -> c.id().equals(profile.driverId())).findFirst();
            if (plugin.isEmpty()) {
                continue;
            }
            if (p.host().isEmpty()) {
                if (!p.database().isEmpty() && samePath(p.database(), profile.database())) {
                    return true;
                }
                continue;
            }
            int port = profile.port() > 0 ? profile.port() : plugin.get().defaultPort();
            int proposed = p.port() > 0 ? p.port() : plugin.get().defaultPort();
            if (sameHost(p.host(), profile.host()) && port == proposed
                    && (p.database().isEmpty() || p.database().equals(profile.database()))) {
                return true;
            }
        }
        return false;
    }

    static boolean sameHost(String a, String b) {
        return normalizeHost(a).equals(normalizeHost(b));
    }

    private static String normalizeHost(String h) {
        String s = h.strip().toLowerCase(Locale.ROOT);
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        return s.equals("127.0.0.1") || s.equals("::1") || s.equals("0:0:0:0:0:0:0:1") ? "localhost" : s;
    }

    private static boolean samePath(String a, String b) {
        try {
            return Path.of(a).toAbsolutePath().normalize().equals(Path.of(b).toAbsolutePath().normalize());
        } catch (RuntimeException e) {
            return a.equals(b);
        }
    }

    static String drivers(Proposal p) {
        return p.candidates().stream().map(PluginNames::of).collect(Collectors.joining(" / "));
    }

    static String address(Proposal p) {
        if (p.host().isEmpty()) {
            return p.database();
        }
        String host = p.host().contains(":") ? "[" + p.host() + "]" : p.host();
        return host + (p.port() > 0 ? ":" + p.port() : "") + (p.database().isEmpty() ? "" : "/" + p.database());
    }

    private static String address(ConnectionProfile p) {
        if (p.host().isEmpty()) {
            return p.database();
        }
        return p.host() + (p.port() > 0 ? ":" + p.port() : "") + "/" + p.database() + " " + p.user();
    }

    static String source(Proposal p) {
        String kind = switch (p.origin()) {
            case PORT -> I18n.t("discovery.origin.port");
            case DOCKER -> I18n.t("discovery.origin.docker");
            case FILE -> I18n.t("discovery.origin.file");
            case ENV -> I18n.t("discovery.origin.env");
            case COMPOSE -> I18n.t("discovery.origin.compose");
        };
        return p.detail().isEmpty() ? kind : kind + ": " + p.detail();
    }

    private static String notes(Row r) {
        List<String> out = new ArrayList<>();
        if (r.known) {
            out.add(I18n.t("discovery.known"));
        }
        if (r.proposal.candidates().size() > 1) {
            out.add(I18n.t("discovery.ambiguous"));
        }
        if (r.proposal.hasPassword()) {
            out.add(I18n.t("discovery.hasPassword"));
        }
        return String.join(" · ", out);
    }

    private static void closeSecrets(List<Proposal> proposals) {
        for (Proposal p : proposals) {
            if (p.password() != null) {
                p.password().close();
            }
        }
    }

    private static TableColumn<Row, String> column(String title, java.util.function.Function<Row, String> value,
            double width) {
        TableColumn<Row, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        c.setEditable(false);
        return c;
    }
}
