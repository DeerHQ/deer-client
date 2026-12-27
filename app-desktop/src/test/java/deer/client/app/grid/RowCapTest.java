package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class RowCapTest {
    private static ExecutionResult.Rows page(int rows, boolean hasMore) {
        List<List<Object>> out = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            out.add(List.of(i));
        }
        return new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(), List.of(), out, hasMore);
    }

    @Test
    void laRigaInPiùDiceCheIlRisultatoNonÈCompletoENonSiMostra() {
        RowCap cap = new RowCap(5);
        assertEquals(6, cap.query());
        assertTrue(cap.cut(page(3, true)).hasMore());
        assertFalse(cap.reached());
        ExecutionResult.Rows last = cap.cut(page(3, false));
        assertEquals(2, last.rows().size());
        assertFalse(last.hasMore());
        assertTrue(cap.reached());
    }

    @Test
    void unRisultatoGrandeQuantoIlTettoÈCompleto() {
        RowCap cap = new RowCap(5);
        assertEquals(5, cap.cut(page(5, false)).rows().size());
        assertFalse(cap.reached());
        RowCap more = new RowCap(5);
        assertFalse(more.cut(page(5, true)).hasMore(), "la riga in più è nella pagina dopo, che non serve");
        assertTrue(more.reached());
    }

    @Test
    void alTettoLaSorgenteSiChiude() {
        RowCap cap = new RowCap(5);
        boolean[] closed = new boolean[1];
        ResultPager.Source pages = cap.pages(new ResultPager.Source() {
            @Override
            public CompletableFuture<ExecutionResult.Rows> next(int rows) {
                return CompletableFuture.completedFuture(page(rows, true));
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        });
        pages.next(4).join();
        assertFalse(closed[0]);
        assertEquals(1, pages.next(4).join().rows().size());
        assertTrue(closed[0]);
    }
}
