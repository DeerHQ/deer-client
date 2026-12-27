package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Due colonne con lo stesso nome nel pannello «Raggruppa». */
class ColonneOmonimeTest {
    private static List<ColumnInfo> columns(String... labels) {
        return java.util.Arrays.stream(labels).map(l -> new ColumnInfo(l, "integer", Types.INTEGER)).toList();
    }

    @Test
    void laSecondaColonnaOmonimaSiRiconosce() {
        assertEquals(List.of("id", "id (2)", "nome", "id (3)", "ID"),
                ColumnNames.shown(columns("id", "id", "nome", "id", "ID")));
    }

    @Test
    void laSceltaSegueLaStessaColonnaENonLaPrimaOmonima() {
        assertEquals(List.of(3, 1), List.copyOf(ColumnNames.follow(List.of(1, 2), columns("id", "id", "nome"),
                columns("id", "nome", "saldo", "id"))));
        assertEquals(List.of(), List.copyOf(ColumnNames.follow(List.of(1), columns("id", "id"), columns("id"))));
    }
}
