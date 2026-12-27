package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.db.Aggregation;
import javafx.util.StringConverter;

/** I nomi mostrati delle funzioni di aggregazione e dei tipi di grafico. */
public final class AnalysisTexts {
    private AnalysisTexts() {}

    /** Il nome di una funzione di aggregazione. */
    public static String aggregation(Aggregation a) {
        return switch (a) {
            case SUM -> I18n.t("grid.analysis.sum");
            case COUNT -> I18n.t("grid.analysis.count");
            case AVG -> I18n.t("grid.analysis.avg");
            case MIN -> I18n.t("grid.analysis.min");
            case MAX -> I18n.t("grid.analysis.max");
        };
    }

    /** Il nome di un tipo di grafico. */
    public static String chartKind(ChartKind k) {
        return switch (k) {
            case BAR -> I18n.t("grid.chart.bar");
            case LINE -> I18n.t("grid.chart.line");
            case AREA -> I18n.t("grid.chart.area");
            case PIE -> I18n.t("grid.chart.pie");
            case SCATTER -> I18n.t("grid.chart.scatter");
            case TIME_SERIES -> I18n.t("grid.chart.time");
        };
    }

    /** Per i menu a tendina delle funzioni. */
    public static StringConverter<Aggregation> aggregationConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(Aggregation a) {
                return a == null ? "" : aggregation(a);
            }

            @Override
            public Aggregation fromString(String s) {
                return null;
            }
        };
    }

    /** Per il menu a tendina dei tipi di grafico. */
    public static StringConverter<ChartKind> chartKindConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(ChartKind k) {
                return k == null ? "" : chartKind(k);
            }

            @Override
            public ChartKind fromString(String s) {
                return null;
            }
        };
    }
}
