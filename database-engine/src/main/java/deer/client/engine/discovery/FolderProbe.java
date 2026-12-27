package deer.client.engine.discovery;

import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Cerca in una cartella scelta dall'utente: i file di database (le estensioni
 * dei plugin, {@code fileExtensions()}), i file {@code .env} e i file
 * Compose. La visita ha limiti: profondità, numero di voci e di risultati;
 * salta le cartelle nascoste e {@code node_modules} e non segue i
 * collegamenti simbolici. Dai file di testo si prendono solo gli URL nelle
 * variabili che finiscono in {@code _URL}, {@code _URI}, {@code _DSN} o che
 * cominciano con {@code JDBC_}, e le porte pubblicate dei servizi la cui
 * immagine è di un plugin.
 */
final class FolderProbe {
    static final int MAX_DEPTH = 4;
    static final int MAX_RESULTS = 200;
    static final int MAX_VISITED = 50_000;
    static final long MAX_TEXT = 1024 * 1024;

    private static final Pattern URL_KEY = Pattern.compile(
            "(?i)^(?:[A-Z0-9_]*_(?:URL|URI|DSN)|JDBC_[A-Z0-9_]*|JDBC)$");

    private FolderProbe() {}

    static List<Proposal> scan(Path root, List<DatabasePlugin> plugins, boolean databaseFiles, boolean projectFiles)
            throws IOException {
        List<Proposal> out = new ArrayList<>();
        int[] visited = {0};
        Path start = root.toAbsolutePath().normalize();
        Files.walkFileTree(start, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(start)) {
                    String n = dir.getFileName().toString();
                    if (n.startsWith(".") || n.equals("node_modules") || attrs.isSymbolicLink()) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (++visited[0] > MAX_VISITED || out.size() >= MAX_RESULTS) {
                    return FileVisitResult.TERMINATE;
                }
                if (!attrs.isRegularFile() || attrs.isSymbolicLink()) {
                    return FileVisitResult.CONTINUE;
                }
                String name = file.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                if (projectFiles && isEnvFile(lower) && attrs.size() <= MAX_TEXT) {
                    out.addAll(envFile(file, read(file), plugins));
                } else if (projectFiles && isComposeFile(lower) && attrs.size() <= MAX_TEXT) {
                    out.addAll(composeFile(file, read(file), plugins));
                } else if (databaseFiles) {
                    databaseFile(file, lower, plugins).ifPresent(out::add);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
        return out.size() > MAX_RESULTS ? List.copyOf(out.subList(0, MAX_RESULTS)) : out;
    }

    static boolean isEnvFile(String lowerName) {
        return lowerName.equals(".env") || lowerName.startsWith(".env.") || lowerName.endsWith(".env");
    }

    static boolean isComposeFile(String lowerName) {
        return lowerName.matches("^(docker-)?compose(\\.[a-z0-9_-]+)?\\.ya?ml$");
    }

    /** Un file con l'estensione di un plugin: vale l'estensione più lunga ({@code a.b} prima di {@code b}). */
    static Optional<Proposal> databaseFile(Path file, String lowerName, List<DatabasePlugin> plugins) {
        int best = 0;
        List<DatabasePlugin> candidates = new ArrayList<>();
        for (DatabasePlugin p : plugins) {
            for (String ext : p.fileExtensions()) {
                String e = ext.toLowerCase(Locale.ROOT);
                if (!e.isEmpty() && lowerName.endsWith("." + e) && lowerName.length() > e.length() + 1) {
                    if (e.length() > best) {
                        best = e.length();
                        candidates.clear();
                    }
                    if (e.length() == best && !candidates.contains(p)) {
                        candidates.add(p);
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        String name = file.getFileName().toString();
        return Optional.of(new Proposal(name.substring(0, name.length() - best - 1), candidates, "", 0,
                file.toString(), "", "", Proposal.Origin.FILE, file.toString(), null));
    }

    /** Gli URL di un file {@code .env}: {@code CHIAVE=valore}, anche con {@code export} e virgolette. */
    static List<Proposal> envFile(Path file, String text, List<DatabasePlugin> plugins) {
        List<Proposal> out = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring(7).strip();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).strip();
            String value = line.substring(eq + 1).strip();
            if (!value.startsWith("\"") && !value.startsWith("'")) {
                value = ComposeFile.stripComment(value).strip();
            }
            fromUrl(key, value, file, Proposal.Origin.ENV, plugins).ifPresent(out::add);
        }
        return out;
    }

    /** I servizi di un file Compose con un'immagine di un plugin e una porta pubblicata, più gli URL. */
    static List<Proposal> composeFile(Path file, String text, List<DatabasePlugin> plugins) {
        List<Proposal> out = new ArrayList<>();
        ComposeFile compose = ComposeFile.parse(text);
        for (ComposeFile.Service s : compose.services()) {
            List<DatabasePlugin> candidates = DockerImages.plugins(plugins, s.image());
            if (candidates.isEmpty()) {
                continue;
            }
            DockerImages.pick(s.ports(), candidates).ifPresent(p -> out.add(new Proposal(s.name(), candidates,
                    p.host(), p.hostPort(), "", "", "", Proposal.Origin.COMPOSE, file.toString(), null)));
        }
        for (Map.Entry<String, String> e : compose.pairs()) {
            fromUrl(e.getKey(), e.getValue(), file, Proposal.Origin.COMPOSE, plugins).ifPresent(out::add);
        }
        return out;
    }

    private static Optional<Proposal> fromUrl(String key, String value, Path file, Proposal.Origin origin,
            List<DatabasePlugin> plugins) {
        if (!URL_KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        return DatabaseUrls.parse(value, plugins).map(u -> {
            Path dir = file.toAbsolutePath().getParent();
            String project = dir == null || dir.getFileName() == null ? "" : dir.getFileName().toString();
            String name = (project.isEmpty() ? "" : project + " ") + "(" + key + ")";
            return new Proposal(name, u.candidates(), u.host(), u.port(), u.database(), u.user(), u.jdbcUrl(),
                    origin, file + " · " + key, u.password());
        });
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }
}
