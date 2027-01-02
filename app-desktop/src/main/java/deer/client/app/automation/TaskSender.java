package deer.client.app.automation;

import deer.client.analysis.send.SendDestination;
import deer.client.analysis.send.SendStore;
import deer.client.analysis.send.Smtp;
import deer.client.app.I18n;
import deer.client.app.tools.AdminGuard;
import deer.client.connections.CredentialService;
import deer.client.core.Secret;
import deer.client.core.SshSettings;
import deer.client.engine.SftpUpload;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Invia i file di un'attività a una destinazione configurata e accesa, se la policy lo permette. */
public final class TaskSender {
    private final Path configDir;
    private final CredentialService credentials;

    public TaskSender(Path configDir, CredentialService credentials) {
        this.configDir = configDir;
        this.credentials = credentials;
    }

    public void send(String name, String subject, List<Path> files, Consumer<String> log) throws Exception {
        if (AdminGuard.policy().forbidSending()) {
            throw new TaskEngine.RefusedException(I18n.t("send.forbidden"));
        }
        SendDestination to = new SendStore(configDir).byName(name)
                .orElseThrow(() -> new IOException(I18n.t("send.notFound", name)));
        if (!to.enabled()) {
            throw new TaskEngine.RefusedException(I18n.t("send.off", name));
        }
        for (Path file : files) {
            if (!Files.isRegularFile(file)) {
                throw new IOException(I18n.t("send.noFile", file));
            }
        }
        try (Secret secret = credentials.secret(to.secretKey()).orElseGet(() -> Secret.of(""))) {
            if (to.kind() == SendDestination.Kind.MAIL) {
                Smtp.send(to, secret.chars(), subject.isBlank() ? "Deer Client" : subject, subject, files);
            } else {
                var auth = to.privateKey().isEmpty() ? SshSettings.SshAuth.PASSWORD : SshSettings.SshAuth.KEY;
                SftpUpload.send(new SshSettings(true, to.host(), to.effectivePort(), to.user(), auth,
                        to.privateKey(), false), secret.chars(),
                        Path.of(System.getProperty("user.home"), ".ssh", "known_hosts"), to.directory(), files, null);
            }
        }
        log.accept(I18n.t("send.done", String.valueOf(files.size()), to.target()));
    }
}
