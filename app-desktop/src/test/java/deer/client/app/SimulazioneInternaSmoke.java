package deer.client.app;

import com.sun.net.httpserver.HttpServer;
import deer.client.ai.local.LocalAi;
import deer.client.ai.local.LocalModel;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.simulation.SimulationPrefs;
import deer.client.app.simulation.Simulations;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.SimulationMode;
import deer.client.simulation.SimulationProblem;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «simulazione-interna» di {@link UiSmoke}: accendere la
 * simulazione senza configurazione usa il modello interno. Il modello e il
 * motore sono finti (un file di pochi byte e uno script che risponde secondo
 * lo schema JSON della richiesta): si prova il percorso, non la qualità.
 * Consenso negato, consenso dato con scaricamento e avvio, righe simulate,
 * risposta non valida, servizio dell'utente già configurato. Non per Windows,
 * dove uno script non fa da programma.
 */
final class SimulazioneInternaSmoke {
    /** Il motore finto: vuole la chiave dell'ambiente, scrive un file per ogni avvio e ogni richiesta. */
    private static final String ENGINE = """
            #!/usr/bin/env python3
            import json, os, pathlib, sys
            from http.server import BaseHTTPRequestHandler, HTTPServer
            HERE = pathlib.Path(__file__).resolve().parent
            KEY = os.environ["LLAMA_API_KEY"]

            def note(name, text):
                with open(HERE / name, "a", encoding="utf-8") as f:
                    f.write(text + "\\n")

            def value(schema, i):
                if "anyOf" in schema:
                    return value(schema["anyOf"][0], i)
                kind = schema.get("type")
                if kind == "object":
                    return {k: value(v, i) for k, v in schema["properties"].items()}
                if kind == "array":
                    return [value(schema["items"], n + 1) for n in range(schema.get("minItems", 1))]
                if kind in ("integer", "number"):
                    return i
                if kind == "boolean":
                    return i % 2 == 0
                return ("finto %d" % i)[:schema.get("maxLength", 60)]

            class Handler(BaseHTTPRequestHandler):
                def reply(self, status, body):
                    out = json.dumps(body).encode()
                    self.send_response(status)
                    self.send_header("content-type", "application/json")
                    self.send_header("content-length", str(len(out)))
                    self.end_headers()
                    self.wfile.write(out)

                def do_GET(self):
                    self.reply(200, {"status": "ok"})

                def do_POST(self):
                    body = json.loads(self.rfile.read(int(self.headers["content-length"])))
                    if self.headers.get("authorization") != "Bearer " + KEY:
                        self.reply(401, {"error": {"message": "chiave"}})
                        return
                    note("richieste.txt", body["messages"][1]["content"].replace("\\n", " "))
                    schema = body["response_format"]["json_schema"]["schema"]
                    answer = {"rows": "niente"} if (HERE / "non-valida").exists() else value(schema, 1)
                    self.reply(200, {"choices": [{"message": {"content": json.dumps(answer)}}]})

                def log_message(self, *args):
                    pass

            note("avvii.txt", "avvio")
            port = int(sys.argv[sys.argv.index("--port") + 1])
            HTTPServer(("127.0.0.1", port), Handler).serve_forever()
            """;
    private static final int RIGHE = 20;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final AtomicInteger downloads = new AtomicInteger();
    private Path bin;
    private HttpServer http;
    private SqlEditorTab tab;

    SimulazioneInternaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        window.openEditor(profile, "SELECT COUNT(*) FROM ordini", false);
        Fx.on(CompletableFuture.runAsync(this::prepare), ready -> later(1.5, () -> {
            tab = window.currentEditor().orElse(null);
            if (tab == null) {
                failures.add("editor non aperto");
                end();
                return;
            }
            refused();
        }), e -> {
            failures.add("preparazione: " + e);
            end();
        });
    }

    /** Il modello finto da scaricare e il motore finto già «installato». */
    private void prepare() {
        try {
            Path dir = Files.createTempDirectory("deer-simulazione-interna");
            bin = Files.createDirectories(dir.resolve("bin"));
            Path engine = Files.writeString(bin.resolve("llama-server"), ENGINE);
            Files.setPosixFilePermissions(engine, PosixFilePermissions.fromString("rwx------"));
            byte[] gguf = "GGUF finto".repeat(1000).getBytes(StandardCharsets.UTF_8);
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            http.createContext("/", exchange -> {
                downloads.incrementAndGet();
                exchange.sendResponseHeaders(200, gguf.length);
                exchange.getResponseBody().write(gguf);
                exchange.close();
            });
            http.start();
            URI uri = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/modello");
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(gguf));
            LocalAi.configure(new LocalAi(dir.resolve("ai"), null, new LocalModel("finto-1", gguf.length, sha,
                    List.of(new LocalModel.Part(uri, gguf.length, sha)), "Apache-2.0", uri), Optional.empty(),
                    Optional.of(engine)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Modello non scaricato, consenso negato: niente in rete, la simulazione resta accesa. */
    private void refused() {
        tab.simulation().toggle().fire();
        answer(ButtonType.CANCEL, () -> waitFor("lo stato dopo il no", () -> status().equals(I18n.t(
                "simulation.internal.missing")), () -> {
                    check(downloads.get() == 0, "con un no non si scarica niente");
                    check(SimulationMode.isOn(profile.id()), "con un no la simulazione resta accesa");
                    check(action().isVisible() && action().getText().equals(I18n.t("ai.local.download")),
                            "nel banner c'è «Scarica modello»");
                    UiSmoke.snapshot(stage, base + "-simulazione-interna-negato.png");
                    execute("SELECT COUNT(*) FROM ordini", () -> {
                        check(tab.outputText().contains(I18n.t("simulation.internal.missing")),
                                "senza modello l'istruzione dice che cosa manca: " + tab.outputText());
                        check(downloads.get() == 0, "un'istruzione non scarica niente");
                        accepted();
                    });
                }));
    }

    /** Consenso dato: si scarica, si accende un motore solo, e le righe sono simulate. */
    private void accepted() {
        action().fire();
        answer(ButtonType.OK, () -> waitFor("il modello pronto", () -> status().equals(I18n.t(
                "simulation.internal.ready")), () -> {
                    check(downloads.get() == 1, "un sì scarica il modello una volta: " + downloads.get());
                    check(!action().isVisible(), "pronto, niente da premere");
                    execute("SELECT o.id, c.nome FROM ordini o JOIN clienti c ON c.id = o.cliente_id", () -> {
                        System.out.println("SMOKE interna, output: " + tab.outputText().replace("\n", " | "));
                        check(tab.mainResults().rowCount() == RIGHE, "ogni ordine simulato ha il suo cliente: "
                                + tab.mainResults().rowCount());
                        check(tab.mainResults().isSimulated(), "il risultato è segnato come simulato");
                        List<String> asked = lines("richieste.txt");
                        check(asked.size() == 2, "una richiesta per tabella: " + asked.size());
                        check(asked.stream().noneMatch(r -> r.contains("Ada") || r.contains("Londra")),
                                "al modello non arriva nessun dato vero");
                        check(lines("avvii.txt").size() == 1, "un motore solo: " + lines("avvii.txt").size());
                        UiSmoke.snapshot(stage, base + "-simulazione-interna-pronto.png");
                        invalid();
                    });
                }));
    }

    /** Due risposte non valide: nessuna riga, e l'errore lo dice. */
    private void invalid() {
        create("non-valida");
        reset(() -> execute("SELECT nome FROM clienti", () -> {
            String refusal = ExplanationTexts.text(Explanation.of(SimulationProblem.TWO_INVALID, "\u0001"));
            check(tab.outputText().contains(refusal.split("\u0001")[0]),
                    "la risposta non valida si rifiuta: " + tab.outputText());
            check(lines("richieste.txt").size() == 4, "si riprova una volta sola: " + lines("richieste.txt")
                    .size());
            service();
        }));
    }

    /** Un servizio scelto prima del modello interno (il file di allora non dice quale dei due) resta quello. */
    private void service() {
        Fx.on(SimulationPrefs.save(app, new SimulationPrefs("http://127.0.0.1:1/v1", "mio-modello", 5, 1)),
                saved -> reset(() -> execute("SELECT nome FROM clienti", () -> {
                    check(tab.outputText().contains(I18n.t("simulation.serviceDown", "http://127.0.0.1:1/v1",
                            "mio-modello")), "vale il servizio dell'utente: " + tab.outputText());
                    check(lines("richieste.txt").size() == 4, "al modello interno non arriva niente");
                    Simulations.set(profile, false);
                    end();
                })), e -> {
                    failures.add("impostazioni non salvate: " + e);
                    end();
                });
    }

    private void reset(Runnable then) {
        Fx.on(Simulations.reset(profile), done -> then.run(), e -> {
            failures.add("azzeramento: " + e);
            end();
        });
    }

    private String status() {
        return tab.getContent().lookup("#simulation-model") instanceof Label l ? l.getText() : "";
    }

    private Button action() {
        return (Button) tab.getContent().lookup("#simulation-model-action");
    }

    /** Aspetta la domanda sullo scaricamento e risponde. */
    private void answer(ButtonType button, Runnable then) {
        waitFor("la domanda sullo scaricamento", () -> question() != null, () -> {
            check(question().getContentText().contains("finto-1"), "la domanda dice che cosa si scarica");
            ((Button) question().lookupButton(button)).fire();
            then.run();
        });
    }

    private static DialogPane question() {
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane p
                    && I18n.t("ai.local.confirmTitle").equals(p.getHeaderText())) {
                return p;
            }
        }
        return null;
    }

    private void execute(String sql, Runnable then) {
        tab.code().replaceText(sql);
        tab.code().moveTo(0);
        tab.runCurrent();
        later(0.2, () -> waitFor("la fine di " + sql, () -> !tab.isRunning(), () -> later(0.3, then)));
    }

    private void waitFor(String what, BooleanSupplier done, Runnable then) {
        waitFor(what, done, 0, then);
    }

    private void waitFor(String what, BooleanSupplier done, int tries, Runnable then) {
        if (done.getAsBoolean()) {
            then.run();
        } else if (tries > 300) {
            failures.add("non arriva: " + what + " (stato: " + status() + ")");
            end();
        } else {
            later(0.1, () -> waitFor(what, done, tries + 1, then));
        }
    }

    private List<String> lines(String name) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    Path file = bin.resolve(name);
                    return Files.exists(file) ? Files.readAllLines(file) : List.<String>of();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).join();
        } catch (RuntimeException e) {
            failures.add(name + ": " + e);
            return List.of();
        }
    }

    private void create(String name) {
        CompletableFuture.runAsync(() -> {
            try {
                Files.createFile(bin.resolve(name));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).join();
    }

    private void end() {
        if (http != null) {
            http.stop(0);
        }
        System.out.println("SMOKE simulazione interna: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
