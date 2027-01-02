package deer.client.app.print;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.widgets.PdfPreview;
import deer.client.app.widgets.pdf.PdfFile;
import deer.client.app.widgets.pdf.PdfPage;
import deer.client.app.widgets.pdf.PdfProblem;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.print.PageLayout;
import javafx.print.PageOrientation;
import javafx.print.PrinterJob;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** La finestra di stampa: anteprima del PDF che si salva o si stampa, con le scelte di impaginazione. */
public final class PrintDialog {
    /** Punti per pollice delle pagine mandate alla stampante. */
    private static final double PRINT_DPI = 200;

    private PrintDialog() {}

    /**
     * @param columns le colonne da cui scegliere, o vuoto se non è una griglia
     * @param diagram vero per un diagramma: «adatta» lo porta in una pagina
     * @param pdf fa il PDF con le scelte date; si chiama fuori dal thread JavaFX
     */
    public static void show(Executor background, List<String> columns, boolean diagram,
            Function<PrintOptions, byte[]> pdf) {
        show(background, columns, diagram, pdf, List.of());
    }

    /** Come sopra, con altri pulsanti accanto a «Salva» e «Stampa». */
    public static void show(Executor background, List<String> columns, boolean diagram,
            Function<PrintOptions, byte[]> pdf, List<? extends javafx.scene.Node> extra) {
        CheckBox landscape = new CheckBox(I18n.t("print.landscape"));
        Spinner<Integer> margin = A11y.name(new Spinner<>(5, 40, 15), I18n.t("print.margins"));
        Spinner<Integer> scale = A11y.name(new Spinner<>(25, 200, 100, 5), I18n.t("print.scale"));
        margin.setEditable(false);
        scale.setEditable(false);
        TextField pages = A11y.name(new TextField(), I18n.t("print.pages"));
        pages.setPromptText("1-3, 5");
        CheckBox fit = new CheckBox(I18n.t(diagram ? "print.onePage" : "print.fitWidth"));
        VBox options = new VBox(6, landscape, new Label(I18n.t("print.margins")), margin,
                new Label(I18n.t("print.scale")), scale, new Label(I18n.t("print.pages")), pages);
        if (diagram || !columns.isEmpty()) {
            options.getChildren().add(fit);
        }
        List<CheckBox> chosen = new ArrayList<>();
        TextField rowFrom = A11y.name(new TextField(), I18n.t("print.rowFrom"));
        TextField rowTo = A11y.name(new TextField(), I18n.t("print.rowTo"));
        if (!columns.isEmpty()) {
            VBox list = new VBox(3);
            for (String name : columns) {
                CheckBox box = new CheckBox(name);
                box.setMnemonicParsing(false);
                box.setSelected(true);
                chosen.add(box);
                list.getChildren().add(box);
            }
            ScrollPane scroll = A11y.name(new ScrollPane(list), I18n.t("print.columns"));
            scroll.setPrefViewportHeight(140);
            options.getChildren().addAll(new Label(I18n.t("print.columns")), scroll,
                    new Label(I18n.t("print.rowFrom")), rowFrom, new Label(I18n.t("print.rowTo")), rowTo);
        }
        PdfPreview preview = new PdfPreview();
        Label status = new Label();
        status.setWrapText(true);
        Button save = new Button(I18n.t("print.save"));
        Button print = new Button(I18n.t("print.print"));
        byte[][] current = {null};
        int[] generation = {0};
        Runnable rebuild = () -> {
            int turn = ++generation[0];
            save.setDisable(true);
            print.setDisable(true);
            List<Integer> cols = new ArrayList<>();
            for (int i = 0; i < chosen.size(); i++) {
                if (chosen.get(i).isSelected()) {
                    cols.add(i);
                }
            }
            if (!chosen.isEmpty() && cols.isEmpty()) {
                status.setText(I18n.t("print.noColumns"));
                return;
            }
            PrintOptions o;
            try {
                o = new PrintOptions(landscape.isSelected(), margin.getValue(), scale.getValue(), pages.getText(),
                        fit.isSelected(), cols, number(rowFrom.getText(), 1), number(rowTo.getText(), 0));
            } catch (NumberFormatException e) {
                status.setText(I18n.t("print.badRange"));
                return;
            }
            status.setText(I18n.t("print.preparing"));
            Fx.on(CompletableFuture.supplyAsync(() -> pdf.apply(o), background), bytes -> {
                if (turn != generation[0]) {
                    return;
                }
                current[0] = bytes;
                preview.show(bytes);
                status.setText("");
                save.setDisable(false);
                print.setDisable(false);
            }, e -> {
                if (turn == generation[0]) {
                    Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
                    status.setText(cause instanceof IllegalArgumentException ? I18n.t("print.badRange")
                            : Fx.message(e));
                }
            });
        };
        for (javafx.beans.value.ObservableValue<?> value : List.of(landscape.selectedProperty(),
                margin.valueProperty(), scale.valueProperty(), fit.selectedProperty())) {
            value.addListener((o, a, b) -> rebuild.run());
        }
        chosen.forEach(c -> c.selectedProperty().addListener((o, a, b) -> rebuild.run()));
        for (TextField field : List.of(pages, rowFrom, rowTo)) {
            field.setOnAction(e -> rebuild.run());
            field.focusedProperty().addListener((o, a, focused) -> {
                if (!focused) {
                    rebuild.run();
                }
            });
        }
        Stage stage = new Stage();
        save.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF", "*.pdf"));
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
            if (file == null) {
                return;
            }
            byte[] bytes = current[0];
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    return Files.write(file.toPath(), bytes);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }, background), done -> status.setText(I18n.t("print.saved", file.getName())),
                    ex -> Fx.error(I18n.t("print.title"), ex));
        });
        print.setOnAction(e -> print(background, stage, current[0], landscape.isSelected(), status));
        options.setPadding(new Insets(10));
        options.setPrefWidth(220);
        HBox buttons = new HBox(8, save, print);
        buttons.getChildren().addAll(extra);
        buttons.getChildren().add(status);
        buttons.setPadding(new Insets(10));
        BorderPane root = new BorderPane(preview);
        root.setLeft(options);
        root.setBottom(buttons);
        Scene scene = new Scene(root, 900, 660);
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("print.windowTitle"));
        stage.setOnHidden(e -> {
            generation[0]++;
            preview.close();
        });
        stage.show();
        rebuild.run();
    }

    private static int number(String text, int empty) {
        return text.isBlank() ? empty : Integer.parseInt(text.strip());
    }

    /** Alla stampante vanno le stesse pagine dell'anteprima, disegnate una alla volta. */
    private static void print(Executor background, Stage stage, byte[] bytes, boolean landscape, Label status) {
        PrinterJob job = PrinterJob.createPrinterJob();
        if (job == null) {
            status.setText(I18n.t("print.noPrinter"));
            return;
        }
        if (!job.showPrintDialog(stage)) {
            return;
        }
        PageLayout layout = job.getPrinter().createPageLayout(javafx.print.Paper.A4,
                landscape ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT,
                javafx.print.Printer.MarginType.HARDWARE_MINIMUM);
        status.setText(I18n.t("print.printing"));
        page(background, job, layout, bytes, 0, status);
    }

    private static void page(Executor background, PrinterJob job, PageLayout layout, byte[] bytes, int index,
            Label status) {
        CompletableFuture<PdfPage> drawn = CompletableFuture.supplyAsync(() -> {
            try (PdfFile file = PdfFile.open(bytes, () -> false)) {
                double width = layout.getPrintableWidth() / 72 * PRINT_DPI;
                return file.render(index, width, () -> false);
            } catch (PdfProblem e) {
                throw new CompletionException(e);
            }
        }, background);
        Fx.on(drawn, p -> {
            WritableImage image = new WritableImage(p.width(), p.height());
            image.getPixelWriter().setPixels(0, 0, p.width(), p.height(), PixelFormat.getIntArgbInstance(),
                    p.argb(), 0, p.width());
            ImageView view = new ImageView(image);
            view.setPreserveRatio(true);
            view.setFitWidth(layout.getPrintableWidth());
            view.setFitHeight(layout.getPrintableHeight());
            if (!job.printPage(layout, view)) {
                job.cancelJob();
                status.setText(I18n.t("print.failed"));
            } else if (index + 1 < p.pages()) {
                page(background, job, layout, bytes, index + 1, status);
            } else {
                job.endJob();
                status.setText(I18n.t("print.sent"));
            }
        }, e -> {
            job.cancelJob();
            Fx.error(I18n.t("print.title"), e);
        });
    }
}
