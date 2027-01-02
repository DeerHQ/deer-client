package deer.client.app.editor;

import deer.client.db.SessionSetting;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import org.slf4j.LoggerFactory;

/** I valori di sessione predefiniti di ogni connessione. Legge e scrive fuori dal thread JavaFX. */
record SessionDefaults(Path file) {
    private static final Object LOCK = new Object();

    static SessionDefaults in(Path configDirectory) {
        return new SessionDefaults(configDirectory.resolve("session-defaults.properties"));
    }

    CompletableFuture<Map<SessionSetting, String>> read(String connectionId, List<SessionSetting> declared) {
        return CompletableFuture.supplyAsync(() -> of(load(), connectionId, declared), Thread::startVirtualThread);
    }

    /** I valori salvati che il motore dichiara ancora e accetta: un file toccato a mano non diventa SQL. */
    static Map<SessionSetting, String> of(Properties saved, String connectionId, List<SessionSetting> declared) {
        Map<SessionSetting, String> out = new LinkedHashMap<>();
        for (SessionSetting setting : declared) {
            String value = saved.getProperty(connectionId + "/" + setting.name());
            if (value != null) {
                try {
                    setting.statement(value);
                    out.put(setting, value);
                } catch (IllegalArgumentException e) {
                    LoggerFactory.getLogger(SessionDefaults.class).warn("Predefinito ignorato: {}", setting.name());
                }
            }
        }
        return out;
    }

    /** Sostituisce i predefiniti della connessione con quelli dati. */
    void save(String connectionId, Map<SessionSetting, String> values) {
        Thread.startVirtualThread(() -> {
            synchronized (LOCK) {
                Properties saved = load();
                saved.stringPropertyNames().stream().filter(k -> k.startsWith(connectionId + "/"))
                        .forEach(saved::remove);
                values.forEach((s, v) -> saved.setProperty(connectionId + "/" + s.name(), v));
                try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    saved.store(out, null);
                } catch (IOException e) {
                    LoggerFactory.getLogger(SessionDefaults.class).warn("Predefiniti di sessione non salvati");
                }
            }
        });
    }

    private Properties load() {
        Properties saved = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                saved.load(in);
            } catch (IOException e) {
                LoggerFactory.getLogger(SessionDefaults.class).warn("Predefiniti di sessione non letti");
            }
        }
        return saved;
    }
}
