package deer.client.engine.project;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Il rapporto di una pubblicazione: che cosa cambierebbe e quali dati si
 * possono perdere.
 *
 * @param operations una riga per oggetto: operazione, tipo e nome
 * @param risks gli avvisi, con colonna o tabella nel testo
 */
public record DeployReport(List<String> operations, List<String> risks) {

    public DeployReport {
        operations = List.copyOf(operations);
        risks = List.copyOf(risks);
    }

    public static DeployReport read(Path file) throws IOException {
        var xml = SqlProject.xml(file);
        List<String> operations = new ArrayList<>();
        NodeList ops = xml.getElementsByTagName("Operation");
        for (int i = 0; i < ops.getLength(); i++) {
            Element op = (Element) ops.item(i);
            NodeList items = op.getElementsByTagName("Item");
            for (int j = 0; j < items.getLength(); j++) {
                Element item = (Element) items.item(j);
                operations.add(op.getAttribute("Name") + "  " + item.getAttribute("Type") + "  "
                        + item.getAttribute("Value"));
            }
        }
        List<String> risks = new ArrayList<>();
        NodeList alerts = xml.getElementsByTagName("Alert");
        for (int i = 0; i < alerts.getLength(); i++) {
            Element alert = (Element) alerts.item(i);
            NodeList issues = alert.getElementsByTagName("Issue");
            for (int j = 0; j < issues.getLength(); j++) {
                String value = ((Element) issues.item(j)).getAttribute("Value");
                if (!value.isEmpty()) {
                    risks.add(value);
                }
            }
        }
        return new DeployReport(operations, risks);
    }

    /** Due script sono lo stesso se differiscono solo per commenti e spazi. */
    public static boolean sameScript(String a, String b) {
        return strip(a).equals(strip(b));
    }

    private static String strip(String script) {
        return script.replaceAll("(?s)/\\*.*?\\*/", "").lines().map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("--")).reduce("", (x, y) -> x + y + "\n");
    }
}
