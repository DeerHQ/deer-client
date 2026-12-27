package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.I18n;
import deer.client.transfer.ExportFormat;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import org.junit.jupiter.api.Test;

/** «Esporta» ha due voci con sottomenu, non ogni formato due volte. */
class ExportMenuTest {
    @Test
    void dueSottomenuConGliStessiFormati() {
        List<ExportFormat> loaded = new ArrayList<>();
        List<ExportFormat> all = new ArrayList<>();
        MenuItem extra = new MenuItem("Apache Parquet…");
        List<MenuItem> menu = ResultsView.exportMenu(loaded::add, all::add,
                new ResultsView.ExtraExports(List.of(extra), List.of()));
        assertEquals(List.of(I18n.t("results.exportLoaded"), I18n.t("results.exportAll")),
                menu.stream().map(MenuItem::getText).toList());
        assertEquals(ExportFormat.values().length + 1, ((Menu) menu.get(0)).getItems().size());
        assertEquals(ExportFormat.values().length, ((Menu) menu.get(1)).getItems().size());
        assertEquals(extra, ((Menu) menu.get(0)).getItems().getLast());
        ((Menu) menu.get(1)).getItems().getFirst().fire();
        assertEquals(List.of(ExportFormat.values()[0]), all);
        assertEquals(List.of(), loaded);
    }

    @Test
    void senzaLaQueryNonCEIlSecondoSottomenu() {
        List<MenuItem> menu = ResultsView.exportMenu(f -> { }, null,
                new ResultsView.ExtraExports(List.of(), List.of()));
        assertEquals(1, menu.size());
    }
}
