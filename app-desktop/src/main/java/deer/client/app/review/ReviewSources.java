package deer.client.app.review;

import deer.client.app.shell.ScriptFiles;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.MetadataService;
import deer.client.sqltools.review.CodeAnalyzer.Source;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/** Il codice da controllare: i file di una cartella o i sorgenti di uno schema. */
public final class ReviewSources {
    private static final Set<String> EXTENSIONS = Set.of("sql", "pls", "plsql", "pks", "pkb", "prc", "fnc", "trg",
            "tps", "tpb", "vw");

    private ReviewSources() {}

    /** I file di codice della cartella e delle sottocartelle; uno illeggibile resta in elenco con l'errore. */
    public static List<Source> folder(Path folder) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(folder)) {
            files = walk.filter(Files::isRegularFile).filter(p -> {
                String name = p.getFileName().toString();
                return EXTENSIONS.contains(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
            }).sorted().toList();
        }
        List<Source> out = new ArrayList<>();
        for (Path file : files) {
            String name = folder.relativize(file).toString().replace('\\', '/');
            try {
                out.add(new Source(name, ScriptFiles.read(file)));
            } catch (IOException e) {
                out.add(new Source(name, "", String.valueOf(e.getMessage())));
            }
        }
        return out;
    }

    /** Procedure, funzioni, package e trigger di uno schema. */
    public static CompletableFuture<List<MetaNode>> objects(MetadataService md, String schema) {
        return md.search("*", Set.of(MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.PACKAGE, MetaKind.TRIGGER), 0)
                .thenApply(nodes -> nodes.stream().filter(n -> schema == null || schema.equalsIgnoreCase(n.schema()))
                        .toList());
    }

    public static String name(MetaNode n) {
        return n.kind() + " " + n.schema() + "." + n.name();
    }

    /** I sorgenti degli oggetti, letti uno alla volta per poter smettere. */
    public static CompletableFuture<List<Source>> sources(MetadataService md, List<MetaNode> nodes,
            BooleanSupplier cancelled) {
        List<Source> out = new ArrayList<>();
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (MetaNode n : nodes) {
            chain = chain.thenCompose(done -> cancelled.getAsBoolean()
                    ? CompletableFuture.failedFuture(new java.util.concurrent.CancellationException())
                    : md.source(n).handle((text, error) -> {
                        out.add(error != null || text == null || text.isBlank()
                                ? new Source(name(n), "", error == null ? "-" : String.valueOf(error.getMessage()))
                                : new Source(name(n), text));
                        return null;
                    }));
        }
        return chain.thenApply(done -> out);
    }
}
