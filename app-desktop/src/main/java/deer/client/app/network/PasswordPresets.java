package deer.client.app.network;

import java.util.List;

/**
 * Modelli del comando della password per i gestori di segreti più diffusi.
 * Ogni modello ha dei segnaposto tra parentesi angolari da sostituire: il
 * comando non contiene mai la password, la stampa il programma.
 */
public final class PasswordPresets {
    private PasswordPresets() {}

    /**
     * Un modello.
     *
     * @param id identificatore stabile
     * @param name nome mostrato (il nome del prodotto)
     * @param template il comando, con i segnaposto {@code <...>}
     */
    public record Preset(String id, String name, String template) {
        /** Vero se il modello ha ancora segnaposto da sostituire. */
        public static boolean hasPlaceholders(String command) {
            return command != null && command.matches("(?s).*<[a-z][a-z0-9 _./-]*>.*");
        }
    }

    /** I modelli, nell'ordine del menu. */
    public static List<Preset> all() {
        return List.of(
                new Preset("1password", "1Password CLI", "op read \"op://<vault>/<item>/password\""),
                new Preset("vault", "HashiCorp Vault", "vault kv get -field=password <secret/path>"),
                new Preset("aws", "AWS Secrets Manager",
                        "aws secretsmanager get-secret-value --secret-id <secret-id> --query SecretString --output text"),
                new Preset("azure", "Azure Key Vault",
                        "az keyvault secret show --vault-name <vault> --name <secret> --query value -o tsv"),
                new Preset("gcp", "GCP Secret Manager",
                        "gcloud secrets versions access latest --secret=<secret> --project=<project>"),
                new Preset("pass", "pass", "pass show <path> | head -n 1"),
                new Preset("keychain", "macOS Keychain",
                        "security find-generic-password -w -s <service> -a <account>"));
    }
}
