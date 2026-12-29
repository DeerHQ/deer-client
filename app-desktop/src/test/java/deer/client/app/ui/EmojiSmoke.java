package deer.client.app.ui;

import java.util.List;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

/** Le emoji si vedono e si distinguono nei caratteri dell'interfaccia e del codice. */
public final class EmojiSmoke {
    private EmojiSmoke() {}

    /** Sul thread JavaFX. */
    public static void run(List<String> failures) {
        for (String family : List.of(Fonts.uiFamily(), Fonts.monoFamily())) {
            int[] rocket = pixels(family, "🚀");
            int[] deer = pixels(family, "🦌");
            long inkRocket = ink(rocket);
            long inkDeer = ink(deer);
            System.out.println("SMOKE emoji: " + family + " pixel del razzo=" + inkRocket + " del cervo=" + inkDeer);
            if (inkRocket < 20 || inkDeer < 20 || java.util.Arrays.equals(rocket, deer)) {
                failures.add("emoji che non si vedono con " + family);
            }
        }
    }

    private static int[] pixels(String family, String text) {
        Text node = new Text(4, 30, text);
        node.setFont(Font.font(family, 24));
        WritableImage image = new Scene(new Group(node), 48, 48, Color.WHITE).snapshot(null);
        int[] out = new int[48 * 48];
        image.getPixelReader().getPixels(0, 0, 48, 48, javafx.scene.image.PixelFormat.getIntArgbInstance(), out, 0, 48);
        return out;
    }

    private static long ink(int[] pixels) {
        return java.util.Arrays.stream(pixels).filter(p -> p != 0xFFFFFFFF).count();
    }
}
