package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.SpaceDialect;
import deer.client.db.admin.SpaceFile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Lo spazio sul motore vero: file, elenchi e un file aggiunto, ampliato e tolto. */
@Tag(LiveEngine.TAG)
class LiveSpaceTest {
    private static final String NAME = "dc_spazio_prova";
    private static final long MB = 1024 * 1024;

    @Test
    void ilFileAggiuntoHaIValoriChiesti() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().admin().space().isPresent(), engine.id() + ": nessuna gestione dello spazio");
            SpaceDialect space = s.plugin().admin().space().orElseThrow();
            List<SpaceFile> before = files(s, space);
            assertTrue(before.stream().allMatch(f -> f.freeBytes() <= f.sizeBytes()), before.toString());
            space.reports().forEach(v -> LiveEngine.rows(s, v.sql()));
            SpaceFile data = before.stream().filter(f -> f.kind() == SpaceFile.Kind.DATA)
                    .filter(f -> !f.container().startsWith("SYS")).findFirst()
                    .orElse(before.stream().filter(f -> f.kind() == SpaceFile.Kind.DATA).findFirst().orElseThrow());
            LiveEngine.rows(s, space.occupantsSql(data.container()));
            String path = data.path().substring(0,
                    Math.max(data.path().lastIndexOf('/'), data.path().lastIndexOf('\\')) + 1) + NAME + ".dbf";
            try {
                run(s, space.addFileSql(data, path, 10, 1, 50));
                SpaceFile added = added(s, space, path);
                assertEquals(10 * MB, added.sizeBytes());
                assertEquals(50 * MB, added.maxBytes());
                run(s, space.resizeSql(added, 20));
                run(s, space.growthSql(added, 2, 60));
                SpaceFile changed = added(s, space, path);
                assertEquals(20 * MB, changed.sizeBytes());
                assertEquals(2 * MB, changed.growth());
                assertEquals(60 * MB, changed.maxBytes());
            } finally {
                for (SpaceFile f : files(s, space)) {
                    if (f.path().equals(path)) {
                        run(s, space.removeSql(f));
                    }
                }
            }
        }
    }

    private static SpaceFile added(DatabaseSession s, SpaceDialect space, String path) throws Exception {
        return files(s, space).stream().filter(f -> f.path().equals(path)).findFirst().orElseThrow();
    }

    private static List<SpaceFile> files(DatabaseSession s, SpaceDialect space) throws Exception {
        return s.metadata().read((MetadataService.ConnectionRead<List<SpaceFile>>) space::files).join();
    }

    private static void run(DatabaseSession s, List<String> sql) {
        s.admin().run(AdminStatement.of(sql), true, line -> { }).join();
    }
}
