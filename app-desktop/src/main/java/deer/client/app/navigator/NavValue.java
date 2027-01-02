package deer.client.app.navigator;

import deer.client.app.ExplanationTexts;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Arrays;
import deer.client.db.DbText;

/** Che cosa c'è in un nodo dell'albero. */
public sealed interface NavValue {
    String label();

    record Folder(String label) implements NavValue {}

    /** Il nodo «Segnalibri» in cima all'albero: sotto ci sono gli oggetti con un segnalibro. */
    record Bookmarks(String label) implements NavValue {}

    /** Le cartelle degli oggetti del server: la radice, senza vista, e una voce per vista. */
    record ServerObjects(ConnectionProfile profile, String areaId, String viewId, String label) implements NavValue {}

    record Connection(ConnectionProfile profile) implements NavValue {
        @Override
        public String label() {
            return profile.name();
        }
    }

    record Meta(ConnectionProfile profile, MetaNode node) implements NavValue {
        @Override
        public String label() {
            if (node.kind() == MetaKind.PARTITION && node.parentSchema() != null) {
                return node.qualifiedName();
            }
            return node.kind() == MetaKind.FOLDER && node.folderOf() != null ? folderLabel(node) : node.name();
        }

        /**
         * Il nome di una cartella nella lingua dell'interfaccia: il motore e i
         * plugin la chiamano in italiano, qui si traduce per tipo di contenuto.
         */
        private static String folderLabel(MetaNode folder) {
            // Una cartella di trigger sotto la connessione, fuori dagli schemi, è quella dei trigger di evento.
            if (folder.folderOf() == MetaKind.TRIGGER && !"Trigger".equals(folder.name())) {
                return I18n.t("nav.folder.eventTriggers");
            }
            return switch (folder.folderOf()) {
                case TABLE -> I18n.t("nav.folder.tables");
                case VIEW -> I18n.t("nav.folder.views");
                case MATERIALIZED_VIEW -> I18n.t("nav.folder.materializedViews");
                case PROCEDURE, FUNCTION -> DbText.MACROS.italian().equals(folder.name())
                        ? ExplanationTexts.text(DbText.MACROS.text()) : I18n.t("nav.folder.procedures");
                case COLUMN -> I18n.t("nav.folder.columns");
                case PRIMARY_KEY -> I18n.t("nav.folder.primaryKey");
                case FOREIGN_KEY -> I18n.t("nav.folder.foreignKeys");
                case INDEX -> I18n.t("nav.folder.indexes");
                case SEQUENCE -> I18n.t("nav.folder.sequences");
                case TRIGGER -> I18n.t("nav.folder.triggers");
                case SYNONYM -> I18n.t("nav.folder.synonyms");
                case PACKAGE -> I18n.t("nav.folder.packages");
                case ROLE -> I18n.t("nav.folder.roles");
                case PARTITION -> I18n.t("nav.folder.partitions");
                case TYPE -> I18n.t("nav.folder.types");
                case JOB -> I18n.t("nav.folder.jobs");
                case DB_LINK -> I18n.t("nav.folder.dbLinks");
                case QUEUE -> I18n.t("nav.folder.queues");
                // Le altre cartelle (dizionari, eventi) si riconoscono dal nome italiano.
                default -> Arrays.stream(DbText.values()).filter(t -> t.italian().equals(folder.name()))
                        .findFirst().map(t -> ExplanationTexts.text(t.text())).orElse(folder.name());
            };
        }
    }

    record Message(String label, boolean error) implements NavValue {}
}
