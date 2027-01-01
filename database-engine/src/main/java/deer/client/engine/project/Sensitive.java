package deer.client.engine.project;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** I valori di un profilo di pubblicazione che non si mostrano né si passano come argomenti. */
public final class Sensitive {
    private static final Pattern NAME = Pattern.compile("(?i)password|passwd|pwd|secret|token|key");
    private static final Pattern IN_TEXT = Pattern.compile("(?i)(password|pwd|access ?token)\\s*=\\s*[^;\"'\\s]+");

    private Sensitive() {}

    public static boolean name(String variable) {
        return NAME.matcher(variable).find();
    }

    /** I valori delle variabili con un nome da segreto scritti nel profilo. */
    public static List<String> values(Path profile) throws IOException {
        List<String> out = new ArrayList<>();
        NodeList variables = SqlProject.xml(profile).getElementsByTagName("SqlCmdVariable");
        for (int i = 0; i < variables.getLength(); i++) {
            Element v = (Element) variables.item(i);
            if (name(v.getAttribute("Include"))) {
                NodeList value = v.getElementsByTagName("Value");
                if (value.getLength() > 0 && !value.item(0).getTextContent().isBlank()) {
                    out.add(value.item(0).getTextContent().strip());
                }
            }
        }
        return out;
    }

    public static String mask(String text, List<String> values) {
        String out = IN_TEXT.matcher(text).replaceAll("$1=••••");
        for (String v : values) {
            out = out.replace(v, "••••");
        }
        return out;
    }
}
