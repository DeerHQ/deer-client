package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ProcessRunner;
import deer.client.platform.common.Executables;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La cartella degli script come repository Git, con la vera CLI git. */
class GitRepoTest {

    @Test
    void loStatoPorcelainDiventaUnSegnoPerFile() {
        Path root = Path.of("/r");
        Map<Path, GitRepo.Mark> m = GitRepo.parseStatus(
                " M sql/a.sql\0A  sql/b.sql\0?? sql/c.sql\0 D sql/d.sql\0R  sql/e.sql\0sql/vecchio.sql\0UU sql/f.sql\0",
                root);
        assertEquals(GitRepo.Mark.MODIFIED, m.get(Path.of("/r/sql/a.sql")));
        assertEquals(GitRepo.Mark.ADDED, m.get(Path.of("/r/sql/b.sql")));
        assertEquals(GitRepo.Mark.UNTRACKED, m.get(Path.of("/r/sql/c.sql")));
        assertEquals(GitRepo.Mark.DELETED, m.get(Path.of("/r/sql/d.sql")));
        assertEquals(GitRepo.Mark.RENAMED, m.get(Path.of("/r/sql/e.sql")));
        assertFalse(m.containsKey(Path.of("/r/sql/vecchio.sql")), "il percorso d'origine non è un file a sé");
        assertEquals(GitRepo.Mark.CONFLICT, m.get(Path.of("/r/sql/f.sql")));
        assertEquals(GitRepo.Mark.MODIFIED, GitRepo.markOf(m, Path.of("/r/sql")).orElseThrow(),
                "una cartella con file cambiati ha un segno");
        assertTrue(GitRepo.markOf(m, Path.of("/r/altro")).isEmpty());
    }

    @Test
    void commitEPushConLaVeraCliGit(@TempDir Path dir) throws Exception {
        assumeTrue(Executables.find("git").isPresent(), "git non è installato");
        Path remote = dir.resolve("remoto.git");
        Path work = dir.resolve("lavoro");
        Files.createDirectories(work.resolve("sql"));
        git(dir, "init", "-q", "--bare", remote.toString());
        git(work, "init", "-q", "-b", "main");
        git(work, "config", "user.name", "Prova");
        git(work, "config", "user.email", "prova@example.invalid");
        git(work, "remote", "add", "origin", remote.toString());
        Files.writeString(work.resolve("sql/uno.sql"), "select 1;\n");
        Path scripts = work.resolve("sql").toRealPath();

        GitRepo repo = GitRepo.find(scripts).orElseThrow();
        assertEquals(work.toRealPath(), repo.root());
        assertEquals(GitRepo.Mark.UNTRACKED, repo.status(scripts).get(scripts.resolve("uno.sql")));

        GitRepo.Output commit = repo.commit(scripts, "Primo script\n\ncon un messaggio su più righe");
        assertTrue(commit.ok(), commit.text());
        assertTrue(repo.status(scripts).isEmpty(), "dopo il commit non resta nulla");
        assertEquals("main", repo.branch().orElseThrow());
        git(work, "push", "-q", "-u", "origin", "main");

        Files.writeString(scripts.resolve("uno.sql"), "select 2;\n");
        assertEquals(GitRepo.Mark.MODIFIED, repo.status(scripts).get(scripts.resolve("uno.sql")));
        assertTrue(repo.commit(scripts, "Secondo").ok());
        GitRepo.Output push = repo.push();
        assertTrue(push.ok(), push.text());
        GitRepo.Output pull = repo.pull();
        assertTrue(pull.ok(), pull.text());
        String log = git(remote, "log", "--format=%s", "main");
        assertEquals(List.of("Secondo", "Primo script"), log.lines().toList());
    }

    @Test
    void unaCartellaFuoriDaGitNonHaRepository(@TempDir Path dir) {
        assumeTrue(Executables.find("git").isPresent(), "git non è installato");
        assertTrue(GitRepo.find(dir).isEmpty());
    }

    private static String git(Path dir, String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add(Executables.find("git").orElseThrow().toString());
        cmd.addAll(List.of(args));
        ProcessRunner.Result r = ProcessRunner.run(cmd, dir, Map.of("GIT_CONFIG_GLOBAL", "/dev/null",
                "GIT_CONFIG_NOSYSTEM", "1"), null, Duration.ofSeconds(30));
        assertTrue(r.ok(), r.stderr());
        return r.stdout();
    }

    @Test
    void unaPasswordNellIndirizzoNonArrivaMaiAGit(@TempDir Path folder) {
        for (String url : new String[] {"https://u:segreto@example.invalid/r.git",
                "https://token@example.invalid/r.git", "ssh://u:segreto@example.invalid/r.git"}) {
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> GitRepo.clone(url, folder, "r"));
        }
        org.junit.jupiter.api.Assertions.assertFalse(GitRepo.hasPassword("git@example.invalid:squadra/r.git"));
        org.junit.jupiter.api.Assertions.assertFalse(Files.exists(folder.resolve("r")));
    }

    @Test
    void cloneRamiStoriaEDifferenzeCorrispondonoAGit(@TempDir Path dir) throws Exception {
        assumeTrue(Executables.find("git").isPresent(), "git non è installato");
        Path origin = dir.resolve("origine");
        assertTrue(GitRepo.init(Files.createDirectory(origin)).ok());
        git(origin, "config", "user.name", "Prova");
        git(origin, "config", "user.email", "prova@example.invalid");
        git(origin, "switch", "-c", "main");
        Files.writeString(origin.resolve("a.sql"), "select 1;\n");
        git(origin, "add", "a.sql");
        git(origin, "commit", "-q", "-m", "Primo");

        assertTrue(GitRepo.clone(origin.toString(), dir, "copia").ok());
        GitRepo repo = GitRepo.find(dir.resolve("copia")).orElseThrow();
        git(repo.root(), "config", "user.name", "Prova");
        git(repo.root(), "config", "user.email", "prova@example.invalid");
        Path file = repo.root().resolve("a.sql");
        assertTrue(repo.switchTo("lavoro", true).ok());
        Files.writeString(file, "select 2;\n");
        assertEquals(git(repo.root(), "diff", "--no-color", "HEAD", "--", "a.sql").strip(),
                repo.diff("HEAD", null, file));
        assertTrue(repo.commit(file, "Secondo").ok());
        assertEquals(List.of("Secondo", "Primo"), repo.log(file).stream().map(GitRepo.Revision::subject).toList());
        assertEquals("select 1;\n", repo.show(repo.log(file).getLast().hash(), file));
        assertTrue(repo.switchTo("main", false).ok());
        assertEquals("select 1;\n", Files.readString(file));
        assertTrue(repo.branches().containsAll(List.of("main", "lavoro")));
    }
}
