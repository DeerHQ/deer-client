package deer.client.app.shell;

import deer.client.app.I18n;
import deer.client.core.ProcessRunner;
import deer.client.platform.common.Executables;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * La cartella degli script come repository Git, attraverso la CLI {@code
 * git}: stato dei file, commit, pull e push. Deer Client non gestisce
 * credenziali: git usa i suoi credential helper, e con {@code
 * GIT_TERMINAL_PROMPT=0} non resta mai fermo ad aspettare una password che
 * nessuno può scrivere.
 */
public final class GitRepo {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    /** Lo stato di un file rispetto all'ultimo commit. */
    public enum Mark {
        MODIFIED("M"), ADDED("A"), DELETED("D"), RENAMED("R"), UNTRACKED("?"), CONFLICT("!");

        private final String sign;

        Mark(String sign) {
            this.sign = sign;
        }

        /** La lettera che si mostra accanto al file. */
        public String sign() {
            return sign;
        }
    }

    /** L'esito di un comando: il testo scritto da git, su standard output ed errore. */
    public record Output(boolean ok, String text) {}

    private final Path git;
    private final Path root;

    private GitRepo(Path git, Path root) {
        this.git = git;
        this.root = root;
    }

    /** Il repository che contiene la cartella, se git c'è e la cartella è in un repository. */
    public static Optional<GitRepo> find(Path folder) {
        Optional<Path> git = Executables.find("git");
        if (git.isEmpty() || folder == null) {
            return Optional.empty();
        }
        try {
            ProcessRunner.Result r = ProcessRunner.run(List.of(git.get().toString(), "rev-parse", "--show-toplevel"),
                    folder, env(), null, TIMEOUT);
            if (!r.ok() || r.stdout().isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new GitRepo(git.get(), Path.of(r.stdout().strip()).toRealPath()));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public Path root() {
        return root;
    }

    /** Il branch corrente, o vuoto se HEAD è staccata o il repository non ha commit. */
    public Optional<String> branch() throws IOException {
        Output o = git("rev-parse", "--abbrev-ref", "HEAD");
        String b = o.text().strip();
        return o.ok() && !b.isEmpty() && !b.equals("HEAD") ? Optional.of(b) : Optional.empty();
    }

    /** Lo stato dei file della cartella: percorso assoluto, segno. I file senza modifiche non ci sono. */
    public Map<Path, Mark> status(Path folder) throws IOException {
        ProcessRunner.Result r = ProcessRunner.run(List.of(git.toString(), "status", "--porcelain=v1", "-z",
                "--untracked-files=all", "--", folder.toString()), root, env(), null, TIMEOUT);
        if (!r.ok()) {
            throw new IOException(r.stderr().strip());
        }
        return parseStatus(r.stdout(), root);
    }

    /** Legge {@code git status --porcelain=v1 -z}: due lettere di stato, uno spazio, il percorso. */
    static Map<Path, Mark> parseStatus(String porcelain, Path root) {
        Map<Path, Mark> out = new LinkedHashMap<>();
        String[] entries = porcelain.split("\0");
        for (int i = 0; i < entries.length; i++) {
            String e = entries[i];
            if (e.length() < 4) {
                continue;
            }
            char x = e.charAt(0);
            char y = e.charAt(1);
            Path p = root.resolve(e.substring(3)).normalize();
            Mark m;
            if (x == '?' && y == '?') {
                m = Mark.UNTRACKED;
            } else if (x == 'U' || y == 'U' || x == 'A' && y == 'A' || x == 'D' && y == 'D') {
                m = Mark.CONFLICT;
            } else if (x == 'R' || x == 'C') {
                m = Mark.RENAMED;
                i++; // Il percorso di origine segue, separato da NUL.
            } else if (x == 'A') {
                m = Mark.ADDED;
            } else if (x == 'D' || y == 'D') {
                m = Mark.DELETED;
            } else {
                m = Mark.MODIFIED;
            }
            out.put(p, m);
        }
        return out;
    }

    /** Il segno di una cartella: quello dei file che contiene, se ce ne sono di cambiati. */
    public static Optional<Mark> markOf(Map<Path, Mark> status, Path p) {
        Mark exact = status.get(p.normalize());
        if (exact != null) {
            return Optional.of(exact);
        }
        return status.keySet().stream().anyMatch(f -> f.startsWith(p) && !f.equals(p))
                ? Optional.of(Mark.MODIFIED) : Optional.empty();
    }

    /** {@code git status --short} della cartella, da mostrare prima del commit. */
    public Output shortStatus(Path folder) throws IOException {
        return git("status", "--short", "--untracked-files=all", "--", folder.toString());
    }

    /**
     * Porta nell'index tutti i cambiamenti della cartella degli script
     * ({@code git add -A -- <cartella>}) e committa con il messaggio, che
     * passa da standard input ({@code -F -}).
     */
    public Output commit(Path folder, String message) throws IOException {
        if (message == null || message.isBlank()) {
            throw new IOException(I18n.t("git.emptyMessage"));
        }
        Output added = git("add", "-A", "--", folder.toString());
        if (!added.ok()) {
            return added;
        }
        ProcessRunner.Result r = ProcessRunner.run(List.of(git.toString(), "commit", "-F", "-", "--", folder.toString()),
                root, env(), message.getBytes(StandardCharsets.UTF_8), TIMEOUT);
        return output(r);
    }

    /** {@code git pull --ff-only}: non crea merge da sé. */
    public Output pull() throws IOException {
        return git("pull", "--ff-only");
    }

    /** {@code git push}. */
    public Output push() throws IOException {
        return git("push");
    }

    private Output git(String... args) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(git.toString());
        command.addAll(List.of(args));
        return output(ProcessRunner.run(command, root, env(), null, TIMEOUT));
    }

    private static Output output(ProcessRunner.Result r) {
        String text = (r.stdout() + (r.stderr().isBlank() ? "" : "\n" + r.stderr())).strip();
        return new Output(r.ok(), text);
    }

    /** git non chiede mai una password al terminale: usa i suoi credential helper o fallisce. */
    private static Map<String, String> env() {
        return Map.of("GIT_TERMINAL_PROMPT", "0", "LC_ALL", "C");
    }
}
