package deer.client.app.intro;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.Group;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;

/**
 * Il logo che si compone: i dischi del database cadono uno sull'altro e il
 * cervo ne esce. I tracciati sono quelli di {@code docs/assets/mark-light.svg}.
 */
final class LogoScene extends IntroScene {
    private static final List<String> BANDS = List.of(
            "M353,1006 C390,1052 510,1071 625,1071 C740,1071 868,1050 902,1003 L903,1092 C903,1140 775,1177 625,1177 "
                    + "C475,1177 352,1140 352,1092Z",
            "M354,881 C390,927 510,947 625,947 C740,947 868,925 900,878 L901,968 C890,1020 740,1048 625,1048 "
                    + "C510,1048 370,1025 353,968Z",
            "M354,755 C390,797 510,815 625,815 C740,815 868,795 898,747 L899,842 C890,893 740,922 625,922 "
                    + "C510,922 370,900 354,842Z",
            "M398,696 L425,770 C385,762 357,746 357,728 C357,714 377,703 398,696Z");
    private static final List<String> BODY = List.of(
            "M322,188 Q321,173 333,174 C420,175 506,203 560,265 C625,232 705,235 758,282 C774,296 782,312 803,325 "
                    + "C830,343 862,353 895,368 L917,436 C905,452 893,467 868,466 C825,463 790,455 745,455 "
                    + "C600,456 462,580 425,714 C385,610 410,510 493,368 C370,362 328,285 322,188Z "
                    + "M383,226 C398,293 455,336 548,334 C510,265 455,228 383,226Z",
            "M697,484 C670,530 683,590 735,612 C800,640 855,672 891,722 C850,775 740,792 625,792 "
                    + "C560,792 500,786 443,775 C452,660 560,535 697,484Z");
    private static final String NOSE =
            "M895,368 L929,383 Q942,390 938,403 C933,417 925,425 917,436 C875,428 872,385 895,368Z";
    private static final String EYE =
            "M657,311 C685,310 705,311 722,319 C738,328 748,341 755,355 C720,356 705,356 690,347 C675,338 667,326 657,311Z";

    private static final double SCALE = 0.32;
    /** Quanto parte in basso il cervo, nelle unità del disegno: tutto dentro il cilindro. */
    private static final double HIDDEN = 640;

    private final List<SVGPath> bands = new ArrayList<>();
    private final Group deer = new Group();
    private final SVGPath eye = path(EYE, "intro-eye");
    private final Circle glow = new Circle(WIDTH / 2, HEIGHT / 2, 170);

    LogoScene() {
        super(I18n.t("intro.welcome.title"), I18n.t("intro.welcome.text"), 4.5);
        Group logo = new Group();
        for (String b : BANDS) {
            SVGPath p = path(b, "intro-ink");
            bands.add(p);
            logo.getChildren().add(p);
        }
        for (String b : BODY) {
            deer.getChildren().add(path(b, "intro-orange"));
        }
        deer.getChildren().addAll(path(NOSE, "intro-ink"), eye);
        // Il cervo si vede solo sopra l'orlo del cilindro, finché sale.
        Group window = new Group(deer);
        window.setClip(new Rectangle(250, 100, 750, 695));
        logo.getChildren().add(window);
        logo.getTransforms().addAll(new javafx.scene.transform.Translate(WIDTH / 2 - 632 * SCALE, 24 - 173 * SCALE),
                new javafx.scene.transform.Scale(SCALE, SCALE));
        glow.getStyleClass().add("intro-glow");
        pane.getChildren().addAll(glow, logo);
    }

    private static SVGPath path(String d, String style) {
        SVGPath p = new SVGPath();
        p.setContent(d);
        p.setFillRule(FillRule.EVEN_ODD);
        p.getStyleClass().add(style);
        return p;
    }

    @Override
    void at(double t) {
        for (int i = 0; i < bands.size(); i++) {
            double start = 0.15 + i * 0.22;
            bands.get(i).setOpacity(part(t, start, 0.15));
            bands.get(i).setTranslateY((spring(t, start, 0.5) - 1) * 420);
        }
        double up = spring(t, 1.2, 1.1);
        deer.setTranslateY((1 - up) * HIDDEN);
        // Un battito di ciglia, quando si è posato.
        eye.setScaleY(1 - 0.92 * press(t, 2.9, 0.28));
        double k = ease(t, 0.9, 1.6);
        glow.setOpacity(k);
        glow.setScaleX(0.5 + 0.5 * k);
        glow.setScaleY(0.5 + 0.5 * k);
    }
}
