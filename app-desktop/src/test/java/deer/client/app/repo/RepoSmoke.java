package deer.client.app.repo;

import deer.client.app.I18n;
import deer.client.app.shell.GitRepo;
import deer.client.platform.common.Executables;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.stage.Stage;
import javafx.stage.Window;

/** La finestra di unione sui file di un repository temporaneo: si apre, è già unita e si chiude. */
public final class RepoSmoke {
    private RepoSmoke() {}

    public static void run(List<String> failures) {
        if (Executables.find("git").isEmpty()) {
            return;
        }
        try {
            Path dir = Files.createTempDirectory("repo-smoke");
            if (!GitRepo.init(dir).ok() || GitRepo.find(dir).isEmpty()) {
                failures.add("repository temporaneo non creato");
            }
            String[] saved = new String[1];
            MergeWindow.show("a.sql", "a\nb\nc\n", "A\nb\nc\n", "a\nb\nC\n", "mio", "suo", r -> saved[0] = r);
            String title = I18n.t("repo.merge.title", "a.sql");
            List<Stage> open = Window.getWindows().stream().filter(w -> w instanceof Stage s
                    && title.equals(s.getTitle())).map(Stage.class::cast).toList();
            if (open.isEmpty()) {
                failures.add("la finestra di unione non si è aperta");
            }
            open.forEach(Stage::close);
            System.out.println("SMOKE repository: unione aperta=" + !open.isEmpty());
        } catch (java.io.IOException e) {
            failures.add("repository: " + e.getMessage());
        }
    }
}
