package deer.client.engine;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;

/**
 * Rilegge il catalogo per la copia locale, uno schema alla volta. Dove il
 * motore dà un segno delle modifiche e non è cambiato, si tiene lo schema di
 * prima. Blocca: si chiama da un thread di lavoro.
 */
public final class CatalogRefresh {
    private CatalogRefresh() {}

    /**
     * @param previous la copia di prima, o {@code null}
     * @throws CompletionException se l'elenco degli schemi non si legge
     */
    public static CatalogIndex.Snapshot run(MetadataCache cache, MetadataService metadata,
            CatalogIndex.Snapshot previous) {
        List<CatalogIndex.Schema> out = new ArrayList<>();
        boolean complete = walk(cache, metadata, previous, cache.roots(metadata).join(), out);
        return new CatalogIndex.Snapshot(System.currentTimeMillis(), complete, out);
    }

    private static boolean walk(MetadataCache cache, MetadataService md, CatalogIndex.Snapshot previous,
            List<MetaNode> nodes, List<CatalogIndex.Schema> out) {
        boolean complete = true;
        MetaNode tables = null;
        List<MetaNode> routineFolders = new ArrayList<>();
        for (MetaNode n : nodes) {
            if (n.kind() == MetaKind.CATALOG || n.kind() == MetaKind.SCHEMA) {
                try {
                    complete &= walk(cache, md, previous, cache.children(md, n).join(), out);
                } catch (CompletionException e) {
                    complete = false;
                }
            } else if (n.kind() == MetaKind.FOLDER && n.folderOf() == MetaKind.TABLE) {
                tables = n;
            } else if (n.kind() == MetaKind.FOLDER && (n.folderOf() == MetaKind.PROCEDURE
                    || n.folderOf() == MetaKind.FUNCTION)) {
                routineFolders.add(n);
            }
        }
        if (tables == null) {
            return complete;
        }
        String catalog = tables.catalog();
        String schema = tables.schema();
        String stamp;
        try {
            stamp = md.catalogStamp(catalog, schema).join();
        } catch (CompletionException e) {
            stamp = "";
        }
        if (!stamp.isEmpty() && previous != null) {
            for (CatalogIndex.Schema s : previous.schemas()) {
                if (s.stamp().equals(stamp) && java.util.Objects.equals(s.catalog(), catalog)
                        && java.util.Objects.equals(s.schema(), schema)) {
                    out.add(s);
                    return complete;
                }
            }
        }
        try {
            List<TableInfo> model = cache.schemaModelWithViews(md, catalog, schema, null).join();
            List<MetaNode> routines = new ArrayList<>();
            for (MetaNode folder : routineFolders) {
                routines.addAll(cache.children(md, folder).join());
            }
            out.add(new CatalogIndex.Schema(catalog, schema, stamp, model, routines));
        } catch (CompletionException e) {
            complete = false;
        }
        return complete;
    }
}
