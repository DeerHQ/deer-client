package deer.client.app;

import deer.client.engine.plugins.SignedJarVerifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Le impostazioni dei plugin esterni, in {@code plugins.json} nella cartella
 * di configurazione, accanto a {@code settings.json}: i firmatari di cui
 * l'utente si fida e i plugin che ha disattivato. Un firmatario si aggiunge
 * solo dall'interfaccia, dopo che l'utente ne ha visto impronta e soggetto.
 *
 * @param trustedSigners i firmatari fidati
 * @param disabledPlugins i {@code Plugin-Id} disattivati
 */
public record PluginSettings(List<TrustedSigner> trustedSigners, List<String> disabledPlugins) {

    /**
     * Un firmatario fidato.
     *
     * @param fingerprint impronta SHA-256 del certificato, {@code AB:CD:…}
     * @param subject il soggetto del certificato, per riconoscerlo nell'elenco
     */
    public record TrustedSigner(String fingerprint, String subject) {}

    public static PluginSettings defaults() {
        return new PluginSettings(List.of(), List.of());
    }

    /** Impronte in forma canonica, senza doppioni né valori vuoti. */
    public PluginSettings normalized() {
        Map<String, TrustedSigner> signers = new LinkedHashMap<>();
        for (TrustedSigner s : trustedSigners == null ? List.<TrustedSigner>of() : trustedSigners) {
            if (s == null) {
                continue;
            }
            String f = SignedJarVerifier.normalizeFingerprint(s.fingerprint());
            if (!f.isEmpty()) {
                signers.putIfAbsent(f, new TrustedSigner(f, s.subject() == null ? "" : s.subject()));
            }
        }
        List<String> disabled = disabledPlugins == null ? List.of() : disabledPlugins.stream()
                .filter(id -> id != null && !id.isBlank()).map(String::strip).distinct().toList();
        return new PluginSettings(List.copyOf(signers.values()), disabled);
    }

    /** Le impronte fidate. */
    public Set<String> trustedFingerprints() {
        return normalized().trustedSigners().stream().map(TrustedSigner::fingerprint).collect(Collectors.toSet());
    }

    public boolean isTrusted(String fingerprint) {
        return trustedFingerprints().contains(SignedJarVerifier.normalizeFingerprint(fingerprint));
    }

    public boolean isDisabled(String pluginId) {
        return normalized().disabledPlugins().contains(pluginId);
    }

    /** Con questo firmatario tra quelli fidati. */
    public PluginSettings withTrusted(String fingerprint, String subject) {
        List<TrustedSigner> next = new ArrayList<>(normalized().trustedSigners());
        next.add(new TrustedSigner(fingerprint, subject));
        return new PluginSettings(next, disabledPlugins).normalized();
    }

    /** Senza questo firmatario. */
    public PluginSettings withoutTrusted(String fingerprint) {
        String f = SignedJarVerifier.normalizeFingerprint(fingerprint);
        return new PluginSettings(normalized().trustedSigners().stream().filter(s -> !s.fingerprint().equals(f))
                .toList(), disabledPlugins).normalized();
    }

    /** Con il plugin attivato o disattivato. */
    public PluginSettings withDisabled(String pluginId, boolean disabled) {
        List<String> next = new ArrayList<>(normalized().disabledPlugins());
        next.remove(pluginId);
        if (disabled) {
            next.add(pluginId);
        }
        return new PluginSettings(trustedSigners, next).normalized();
    }
}
