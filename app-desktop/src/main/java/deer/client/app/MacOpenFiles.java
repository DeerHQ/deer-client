package deer.client.app;

import com.sun.glass.ui.Application;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Il doppio clic su macOS arriva come evento di sistema, non come argomento. JavaFX lo dà solo al gestore
 * della piattaforma: qui gli se ne mette davanti uno che passa tutto al precedente e tiene i file. I file del
 * doppio clic che ha avviato l'applicazione li ripresenta da sé quando il gestore cambia.
 */
final class MacOpenFiles {
    private MacOpenFiles() {}

    /** Da chiamare sul thread JavaFX. */
    static void install(Consumer<List<String>> open) {
        Application glass = Application.GetApplication();
        Application.EventHandler before = glass.getEventHandler();
        if (before == null) {
            return;
        }
        glass.setEventHandler(new Application.EventHandler() {
            @Override
            public void handleOpenFilesAction(Application app, long time, String[] files) {
                before.handleOpenFilesAction(app, time, files);
                // Gli argomenti della riga di comando possono arrivare anche di qui: valgono solo i percorsi.
                List<String> paths = Arrays.stream(files).filter(f -> f.startsWith("/")).toList();
                if (!paths.isEmpty()) {
                    open.accept(paths);
                }
            }

            @Override
            public void handleWillFinishLaunchingAction(Application app, long time) {
                before.handleWillFinishLaunchingAction(app, time);
            }

            @Override
            public void handleDidFinishLaunchingAction(Application app, long time) {
                before.handleDidFinishLaunchingAction(app, time);
            }

            @Override
            public void handleWillBecomeActiveAction(Application app, long time) {
                before.handleWillBecomeActiveAction(app, time);
            }

            @Override
            public void handleDidBecomeActiveAction(Application app, long time) {
                before.handleDidBecomeActiveAction(app, time);
            }

            @Override
            public void handleWillResignActiveAction(Application app, long time) {
                before.handleWillResignActiveAction(app, time);
            }

            @Override
            public void handleDidResignActiveAction(Application app, long time) {
                before.handleDidResignActiveAction(app, time);
            }

            @Override
            public void handleDidReceiveMemoryWarning(Application app, long time) {
                before.handleDidReceiveMemoryWarning(app, time);
            }

            @Override
            public void handleWillHideAction(Application app, long time) {
                before.handleWillHideAction(app, time);
            }

            @Override
            public void handleDidHideAction(Application app, long time) {
                before.handleDidHideAction(app, time);
            }

            @Override
            public void handleWillUnhideAction(Application app, long time) {
                before.handleWillUnhideAction(app, time);
            }

            @Override
            public void handleDidUnhideAction(Application app, long time) {
                before.handleDidUnhideAction(app, time);
            }

            @Override
            public void handleQuitAction(Application app, long time) {
                before.handleQuitAction(app, time);
            }

            @Override
            public void handlePreferencesChanged(Map<String, Object> preferences) {
                before.handlePreferencesChanged(preferences);
            }
        });
    }
}
