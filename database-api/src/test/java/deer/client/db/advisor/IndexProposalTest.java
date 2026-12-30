package deer.client.db.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IndexProposalTest {
    private static Optional<AdvisorReport> asks(String schema, String table, String... columns) {
        PlanStep step = PlanStep.of(PlanStep.Kind.FULL_SCAN, "Scan", 1, 1, List.of());
        MetaNode node = new MetaNode(MetaKind.TABLE, table, null, schema, null, null, "", false);
        QueryAdvice a = new QueryAdvice(QueryAdvice.Kind.FULL_SCAN, step, node, 1, 1, 1, List.of(columns), "i", "",
                "CREATE INDEX " + table + List.of(columns), true);
        return Optional.of(new AdvisorReport("q", step, List.of(new AdvisorReport.Finding(a, Optional.empty())), ""));
    }

    @Test
    void unIndicePiuLungoServeAncheAChiNeChiedeLInizio() {
        List<IndexProposal> all = IndexProposal.group(List.of(asks("s", "t", "a"), Optional.empty(),
                asks("s", "t", "a", "b"), asks("s", "t", "b"), asks("s", "t", "a")), x -> false);
        assertEquals(List.of(List.of("a", "b"), List.of("b")), all.stream().map(IndexProposal::columns).toList());
        assertEquals(List.of(0, 2, 4), all.getFirst().queries());
        assertEquals("CREATE INDEX t[a, b]", all.getFirst().script());
    }

    @Test
    void laStessaTabellaInDueSchemiSonoDueTabelleEGliSchemiDiSistemaSiSaltano() {
        List<IndexProposal> all = IndexProposal.group(List.of(asks("s", "t", "a"), asks("z", "t", "a"),
                asks("sys", "t", "a")), "sys"::equals);
        assertEquals(List.of("s", "z"), all.stream().map(p -> p.table().schema()).toList());
    }
}
