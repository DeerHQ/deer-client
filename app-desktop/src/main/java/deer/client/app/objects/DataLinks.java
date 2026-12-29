package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.ResultsView;
import deer.client.app.grid.CellFilter;
import deer.client.app.grid.Reference;
import deer.client.app.grid.ReferenceNavigator;
import deer.client.app.grid.ReferenceQueries;
import deer.client.app.grid.ReferencesPanel;
import deer.client.app.grid.SqlLiterals;
import deer.client.app.grid.TableInfoReferenceNavigator;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import javafx.scene.control.MenuItem;

/**
 * Le chiavi esterne della scheda Dati, vere e virtuali: «Vai alla riga
 * puntata» e «Righe che puntano qui» nel menu della cella, il pannello
 * «Riferimenti», i dizionari che mostrano una descrizione accanto
 * all'identificatore, e gli editor dei tipi speciali (genere dal plugin,
 * valori dei tipi enumerati). Tutte le letture passano dalla connessione dei
 * metadati, in sola lettura, con i valori legati ai segnaposto.
 */
final class DataLinks {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final DatabasePlugin plugin;
    private final ResultsView data;
    private final BiConsumer<ConnectionProfile, String> openSql;
    /** Le chiavi virtuali; {@code null} finché il file non è letto. */
    private VirtualKeyStore store;
    private final CompletableFuture<VirtualKeyStore> storeLoading;
    private final Runnable storeListener;
    private boolean disposed;
    private boolean openingKeys;
    private TableInfo info;
    private List<ReferenceDef> catalogIncoming;
    private boolean enumsRequested;
    private final Map<String, CompletableFuture<TableInfo>> targets = new HashMap<>();
    /** Le chiavi già cercate per colonna, così una pagina nuova legge solo quelle nuove. */
    private final DictionaryKeys looked = new DictionaryKeys();
    private List<String> lastColumns = List.of();

    DataLinks(AppContext app, ConnectionProfile profile, MetaNode node, DatabasePlugin plugin, ResultsView data,
            BiConsumer<ConnectionProfile, String> openSql) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.plugin = plugin;
        this.data = data;
        this.openSql = openSql;
        this.storeListener = () -> Fx.later(() -> {
            if (info != null) {
                looked.clear();
                data.features().clearDescriptions();
                configure(info);
                refreshDictionaries();
            }
        });
        data.features().setValueKinds(plugin::valueKind);
        data.features().setOnRowsLoaded(() -> refreshDictionaries(data.features().newRowsFrom()));
        this.storeLoading = VirtualKeyFiles.loading(app.writes(), app.platform().directories().data());
        Fx.onWhileAlive(storeLoading, this, DataLinks::useStore,
                (links, e) -> org.slf4j.LoggerFactory.getLogger(DataLinks.class).warn("Chiavi virtuali: {}",
                        Fx.message(e)));
    }

    /** Il file è letto: navigazione, riferimenti e dizionari si completano. */
    private void useStore(VirtualKeyStore read) {
        if (disposed) {
            return;
        }
        store = read;
        store.addListener(storeListener);
        storeListener.run();
    }

    private List<VirtualKey> keys() {
        return store == null ? List.of() : store.keys(profile.id());
    }

    /** Smette di ascoltare le chiavi virtuali: la scheda si è chiusa. */
    void dispose() {
        disposed = true;
        if (store != null) {
            store.removeListener(storeListener);
        }
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /** La tabella con le sue chiavi virtuali. */
    TableInfo merged() {
        return info == null ? null : VirtualKeyStore.withVirtualKeys(info, keys(), plugin.namesDifferByCase());
    }

    /** Collega navigazione, riferimenti, dizionari e tipi speciali alla tabella letta dal catalogo. */
    void configure(TableInfo tableInfo) {
        this.info = tableInfo;
        TableInfo merged = merged();
        if (!enumsRequested) {
            enumsRequested = true;
            Fx.on(metadata().thenCompose(md -> md.enumValues(node)), values -> data.features().setEnumValues(values),
                    e -> org.slf4j.LoggerFactory.getLogger(DataLinks.class).debug("Tipi enumerati: {}",
                            e.getMessage()));
        }
        if (catalogIncoming == null) {
            catalogIncoming = List.of();
            Fx.on(metadata().thenCompose(md -> md.references(node)), refs -> {
                catalogIncoming = List.copyOf(refs);
                configure(info);
            }, e -> org.slf4j.LoggerFactory.getLogger(DataLinks.class).debug("Riferimenti in entrata: {}",
                    e.getMessage()));
        }
        List<Reference> incoming = incoming();
        TableInfoReferenceNavigator base = new TableInfoReferenceNavigator(merged, List.of(),
                plugin::quoteIdentifier, SqlLiterals.Dialect.of(plugin), (ref, where) -> openSql.accept(profile,
                        plugin.selectFrom(target(ref), where, "") + ";\n"));
        data.setReferenceNavigator(new ReferenceNavigator() {
            @Override
            public List<Reference> outgoing() {
                return base.outgoing();
            }

            @Override
            public List<Reference> incoming() {
                return incoming;
            }

            @Override
            public void open(Reference reference, List<Object> values) {
                base.open(reference, values);
            }
        });
        data.features().setReferenceSource(new Source(incoming, base));
        data.features().setHeaderActions(this::headerActions);
        refreshDictionaries();
    }

    /** I riferimenti in entrata: quelli del catalogo e le chiavi virtuali che puntano qui. */
    List<Reference> incoming() {
        List<ReferenceDef> all = VirtualKeyStore.withVirtualReferences(catalogIncoming == null ? List.of()
                : catalogIncoming, node.schema(), node.name(), keys(), plugin.namesDifferByCase());
        List<Reference> out = new ArrayList<>();
        for (ReferenceDef r : all) {
            ForeignKeyDef fk = r.key();
            if (!fk.columns().isEmpty() && fk.columns().size() == fk.refColumns().size()) {
                out.add(new Reference(fk.name(), Reference.Direction.INCOMING, fk.refColumns(), r.schema(),
                        r.table(), fk.columns()));
            }
        }
        return out;
    }

    private MetaNode target(Reference ref) {
        return node.otherTable(ref.targetSchema(), ref.targetTable());
    }

    private CompletableFuture<TableInfo> targetInfo(MetaNode target) {
        return targets.computeIfAbsent(target.catalog() + "." + target.schema() + "." + target.name(),
                k -> metadata().thenCompose(md -> md.tableInfo(target)));
    }

    /** I parametri dei valori della riga, con il tipo delle colonne {@code OTHER}. */
    private List<Object> params(List<String> columns, List<Object> values) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            ColumnInfo c = column(columns.get(i));
            out.add(c == null ? values.get(i) : ReferenceQueries.param(values.get(i), c.jdbcType(), c.typeName()));
        }
        return out;
    }

    private ColumnInfo column(String name) {
        for (ColumnInfo c : data.columns()) {
            if (c.label().equalsIgnoreCase(name)) {
                return c;
            }
        }
        return null;
    }

    /** La sorgente del pannello «Riferimenti». */
    private final class Source implements ReferencesPanel.Source {
        private final List<Reference> incoming;
        private final TableInfoReferenceNavigator navigator;

        Source(List<Reference> incoming, TableInfoReferenceNavigator navigator) {
            this.incoming = List.copyOf(incoming);
            this.navigator = navigator;
        }

        @Override
        public List<Reference> incoming() {
            return incoming;
        }

        @Override
        public CompletableFuture<Long> count(Reference ref, List<Object> values) {
            Optional<BoundStatement> st = ReferenceQueries.count(plugin, target(ref), ref.targetColumns(),
                    params(ref.columns(), values));
            if (st.isEmpty()) {
                return CompletableFuture.completedFuture(0L);
            }
            return metadata().thenCompose(md -> md.select(st.get(), 1)).thenApply(r -> {
                Object v = r.rows().isEmpty() || r.rows().getFirst().isEmpty() ? null : r.rows().getFirst().getFirst();
                return v instanceof Number n ? n.longValue() : v == null ? 0L : Long.parseLong(v.toString().strip());
            });
        }

        @Override
        public CompletableFuture<ExecutionResult.Rows> rows(Reference ref, List<Object> values, int limit) {
            Optional<BoundStatement> st = ReferenceQueries.rows(plugin, target(ref), ref.targetColumns(),
                    params(ref.columns(), values), limit);
            if (st.isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("grid.refs.nullKey")));
            }
            return metadata().thenCompose(md -> md.select(st.get(), limit));
        }

        @Override
        public void openRow(Reference ref, List<ColumnInfo> columns, List<Object> row) {
            MetaNode target = target(ref);
            Fx.on(targetInfo(target), ti -> {
                List<String> key = ti.primaryKey().isEmpty() ? columns.stream().map(ColumnInfo::label).toList()
                        : ti.primaryKey();
                List<String> parts = new ArrayList<>();
                for (String k : key) {
                    for (int i = 0; i < columns.size(); i++) {
                        if (columns.get(i).label().equalsIgnoreCase(k)) {
                            parts.add(new CellFilter(columns.get(i).label(), i, columns.get(i).jdbcType(),
                                    CellFilter.Operator.EQUAL, Collections.singletonList(row.get(i)))
                                    .toSql(plugin::quoteIdentifier, SqlLiterals.Dialect.of(plugin)));
                        }
                    }
                }
                openSql.accept(profile, plugin.selectFrom(target, String.join(" AND ", parts), "") + ";\n");
            }, e -> Fx.error(I18n.t("grid.refs.title"), e));
        }

        @Override
        public void openAll(Reference ref, List<Object> values) {
            try {
                navigator.open(ref, values);
            } catch (RuntimeException e) {
                Fx.error(I18n.t("grid.refs.title"), e);
            }
        }
    }

    // ------------------------------------------------------------------ dizionari

    /** La chiave esterna a una colonna sola che parte dalla colonna, vera o virtuale. */
    Optional<ForeignKeyDef> foreignKey(String column) {
        TableInfo merged = merged();
        if (merged == null) {
            return Optional.empty();
        }
        return merged.foreignKeys().stream().filter(f -> f.columns().size() == 1
                && f.columns().getFirst().equalsIgnoreCase(column)).findFirst();
    }

    private String dictionaryKey(ForeignKeyDef fk) {
        return VirtualKeyStore.dictionaryKey(node.schema(), node.name(), fk.columns());
    }

    private List<MenuItem> headerActions(int index) {
        List<MenuItem> out = new ArrayList<>();
        if (index < 0 || index >= data.columns().size() || info == null) {
            return out;
        }
        String column = data.columns().get(index).label();
        foreignKey(column).ifPresent(fk -> {
            MenuItem dict = new MenuItem(I18n.t("grid.dict.menu"));
            dict.setOnAction(e -> editDictionary(fk));
            out.add(dict);
        });
        MenuItem virtual = new MenuItem(I18n.t("grid.vkey.fromColumn"));
        virtual.setOnAction(e -> openVirtualKeys(column));
        out.add(virtual);
        return out;
    }

    /** Apre la finestra del dizionario di una chiave esterna. */
    void editDictionary(ForeignKeyDef fk) {
        MetaNode target = fk.target(node);
        Fx.on(targetInfo(target).thenCompose(ti -> storeLoading.thenApply(read -> Map.entry(ti, read))), both -> {
            TableInfo ti = both.getKey();
            VirtualKeyStore read = both.getValue();
            VirtualKeyStore.Dictionary current = read.dictionary(profile.id(), dictionaryKey(fk))
                    .orElse(new VirtualKeyStore.Dictionary(true, "", false));
            String guess = ReferenceQueries.guessDescription(ti.columns(), fk.refColumns()).orElse("");
            DictionaryDialog.show(fk, ti, guess, current).ifPresent(d -> {
                read.setDictionaryInMemory(profile.id(), dictionaryKey(fk), d);
                VirtualKeyFiles.saveToReport(app.writes(), read).ifPresent(write -> Fx.on(write, saved -> { },
                        e -> Fx.error(I18n.t("grid.dict.title"), e)));
            });
        }, e -> Fx.error(I18n.t("grid.dict.title"), e));
    }

    /** Apre la finestra delle chiavi virtuali della tabella, con una colonna già scelta se c'è. */
    void openVirtualKeys(String column) {
        if (info == null || openingKeys) {
            return;
        }
        openingKeys = true;
        Fx.on(metadata().thenCompose(md -> md.schemaModel(node.catalog(), node.schema()))
                .thenCompose(tables -> storeLoading.thenApply(read -> Map.entry(tables, read))), both -> {
                    openingKeys = false;
                    VirtualKeyDialog.show(app.writes(), both.getValue(), profile.id(), info, both.getKey(),
                            column, plugin.namesDifferByCase());
                }, e -> {
                    openingKeys = false;
                    Fx.error(I18n.t("grid.vkey.title"), e);
                });
    }

    /** Legge le descrizioni dei dizionari attivi per le chiavi delle righe caricate che mancano. */
    void refreshDictionaries() {
        refreshDictionaries(0);
    }

    /**
     * Come sopra, guardando solo le righe caricate da {@code from} in poi:
     * quelle di una pagina appena arrivata. Le chiavi delle righe di prima
     * sono già state chieste; rileggerle tutte a ogni pagina costava in
     * proporzione alle righe già caricate. Se le righe di prima non
     * sono state guardate tutte con questi dizionari (la struttura non c'era
     * ancora, le colonne sono cambiate, un dizionario si è acceso dopo), si
     * riparte dalla prima.
     */
    void refreshDictionaries(int from) {
        if (info == null || store == null || data.columns().isEmpty()) {
            return;
        }
        List<String> labels = data.columns().stream().map(ColumnInfo::label).toList();
        if (!labels.equals(lastColumns)) {
            lastColumns = labels;
            looked.clear();
        }
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            Optional<ForeignKeyDef> fk = foreignKey(labels.get(i));
            if (fk.isPresent() && store.dictionary(profile.id(), dictionaryKey(fk.get()))
                    .filter(VirtualKeyStore.Dictionary::enabled).isPresent()) {
                active.add(i);
            }
        }
        // Le righe di prima valgono solo se sono state guardate proprio con questi dizionari e fino a qui.
        int start = looked.startFor(from, active, data.features().loadedCount());
        for (int index : active) {
            ForeignKeyDef fk = foreignKey(labels.get(index)).orElseThrow();
            VirtualKeyStore.Dictionary setting = store.dictionary(profile.id(), dictionaryKey(fk)).orElseThrow();
            List<List<Object>> keys = new ArrayList<>();
            for (Object k : looked.fresh(index, data.features().distinctValues(index, start))) {
                keys.add(List.of(ReferenceQueries.param(k, data.columns().get(index).jdbcType(),
                        data.columns().get(index).typeName())));
            }
            if (keys.isEmpty()) {
                continue;
            }
            lookup(index, fk, setting, keys);
        }
    }

    private void lookup(int index, ForeignKeyDef fk, VirtualKeyStore.Dictionary setting, List<List<Object>> keys) {
        MetaNode target = fk.target(node);
        CompletableFuture<Map<String, Object>> all = targetInfo(target).thenCompose(ti -> {
            String desc = setting.column().isEmpty()
                    ? ReferenceQueries.guessDescription(ti.columns(), fk.refColumns()).orElse(null) : setting.column();
            if (desc == null) {
                return CompletableFuture.completedFuture(Map.<String, Object>of());
            }
            List<BoundStatement> statements = ReferenceQueries.lookups(plugin, target, fk.refColumns(), desc, keys,
                    ReferenceQueries.LOOKUP_BATCH);
            return metadata().thenCompose(md -> {
                CompletableFuture<Map<String, Object>> chain = CompletableFuture.completedFuture(new HashMap<>());
                for (BoundStatement st : statements) {
                    chain = chain.thenCompose(acc -> md.select(st, ReferenceQueries.LOOKUP_BATCH + 1).thenApply(r -> {
                        ReferenceQueries.descriptions(r, 1).forEach((k, v) -> acc.put(k.getFirst(), v));
                        return acc;
                    }));
                }
                return chain;
            });
        });
        Fx.on(all, map -> {
            if (!map.isEmpty()) {
                data.features().setDescriptions(index, map, setting.replace());
            }
        }, e -> org.slf4j.LoggerFactory.getLogger(DataLinks.class).warn("Dizionario di {}: {}",
                fk.columns(), Fx.message(e)));
    }
}
