package deer.client.app.admin;

import deer.client.app.I18n;
import deer.client.db.admin.ServerQueryHistory.ReadOnlyReason;
import deer.client.db.admin.ServerQueryHistory.State;
import deer.client.db.admin.ServerQueryHistory.Status;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Lo stato della raccolta detto a parole. */
final class QueryHistoryText {
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private QueryHistoryText() {}

    static String time(Instant t) {
        return t == null ? I18n.t("qhist.unavailable") : TIME.format(LocalDateTime.ofInstant(t, ZoneId.systemDefault()));
    }

    static boolean full(Status s) {
        return ReadOnlyReason.of(s.readOnlyBits()).contains(ReadOnlyReason.SIZE_LIMIT);
    }

    /** Se la storia è affidabile, e perché no. */
    static String describe(Status s) {
        List<String> lines = new ArrayList<>();
        String stateKey = "qhist.state." + s.actual();
        lines.add(I18n.t(stateKey));
        if (s.actual() == State.READ_ONLY) {
            for (ReadOnlyReason r : ReadOnlyReason.of(s.readOnlyBits())) {
                String key = "qhist.reason." + r;
                lines.add(I18n.t(key));
            }
        }
        if (s.desired() != s.actual()) {
            String wanted = "qhist.state." + s.desired();
            lines.add(I18n.t("qhist.desired", I18n.t(wanted)));
        }
        if (s.actual() != State.OFF) {
            lines.add(I18n.t("qhist.space", s.usedMb(), s.maxMb()));
        }
        lines.add(s.first() == null ? I18n.t("qhist.noData") : I18n.t("qhist.covered", time(s.first()),
                time(s.last())));
        return String.join("\n", lines);
    }
}
