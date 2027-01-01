package deer.client.db.lock;

import java.util.OptionalInt;
import java.util.OptionalLong;

/** Lo stato della tabella in quel momento, per quanto il server lo rende noto. */
public record TableState(OptionalLong bytes, OptionalLong rows, OptionalInt sessions) {
    public static final TableState UNKNOWN =
            new TableState(OptionalLong.empty(), OptionalLong.empty(), OptionalInt.empty());
}
