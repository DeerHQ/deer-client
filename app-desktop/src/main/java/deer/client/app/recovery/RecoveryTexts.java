package deer.client.app.recovery;

import deer.client.app.I18n;
import deer.client.db.Recovery;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** I testi che dipendono dai dati del recupero. */
final class RecoveryTexts {
    private RecoveryTexts() {}

    static String local(Instant instant, ZoneId zone) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(instant.atZone(zone));
    }

    /** Fin dove si può tornare, per ciò che il server rende noto, e perché non oltre. */
    static String limit(Recovery.Table table, ZoneId zone) {
        Recovery.Versioning v = table.versioning();
        if (v != null) {
            if (v.history()) {
                return I18n.t("recovery.limit.historyTable");
            }
            if (!v.active()) {
                return I18n.t("recovery.limit.notVersioned");
            }
            String kept = v.retention().isEmpty() ? I18n.t("recovery.limit.forever")
                    : I18n.t("recovery.limit.retention", v.retention());
            return (table.earliest() == null ? I18n.t("recovery.limit.noHistory")
                    : I18n.t("recovery.limit.since", local(table.earliest(), zone))) + " " + kept;
        }
        return table.retentionSeconds() == null ? I18n.t("recovery.limit.unknown")
                : I18n.t("recovery.limit.undo", Duration.ofSeconds(table.retentionSeconds()).toMinutes());
    }
}
