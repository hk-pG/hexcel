import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Prints the manual health-check summary from Maven report files.
 * Uses only the JDK. Exits 0 when the reports can be read or are simply absent.
 */
public class HealthSummary {
    public static void main(String[] args) throws Exception {
        Path root = args.length > 0 ? Path.of(args[0]) : Path.of("").toAbsolutePath();
        StringBuilder out = new StringBuilder();
        out.append("== code health ==\n\n");
        appendJacoco(out, root);
        out.append('\n');
        appendPmd(out, root);
        out.append('\n');
        appendCpd(out, root);
        out.append('\n');
        appendArchUnit(out, root);
        System.out.print(out);
    }

    private static void appendJacoco(StringBuilder out, Path root) throws Exception {
        out.append("JaCoCo\n");
        Path xml = root.resolve("target/site/jacoco/jacoco.xml");
        Path html = root.resolve("target/site/jacoco/index.html");
        if (!Files.isRegularFile(xml)) {
            out.append("  report missing: ").append(display(root, xml)).append('\n');
        } else {
            Map<String, long[]> counters = directCounters(parse(xml));
            for (String type : List.of("INSTRUCTION", "BRANCH", "LINE")) {
                long[] counter = counters.get(type);
                if (counter == null) {
                    out.append(String.format(Locale.US, "  %-12s %s%n", type.toLowerCase(Locale.US), "n/a"));
                } else {
                    long missed = counter[0];
                    long covered = counter[1];
                    long total = missed + covered;
                    String pct = total == 0 ? "n/a" : String.format(Locale.US, "%.2f%%", covered * 100.0 / total);
                    out.append(String.format(
                            Locale.US, "  %-12s %7s  (covered %d / %d)%n", type.toLowerCase(Locale.US), pct, covered,
                            total));
                }
            }
        }
        out.append("  html  ").append(display(root, html)).append('\n');
    }

    private static void appendPmd(StringBuilder out, Path root) throws Exception {
        out.append("PMD\n");
        Path xml = root.resolve("target/pmd.xml");
        Path html = root.resolve("target/reports/pmd.html");
        if (!Files.isRegularFile(xml)) {
            out.append("  report missing: ").append(display(root, xml)).append('\n');
            out.append("  html  ").append(display(root, html)).append('\n');
            return;
        }
        Map<String, Integer> byRule = new LinkedHashMap<>();
        Map<String, Integer> byClass = new LinkedHashMap<>();
        int total = 0;
        for (Element violation : elements(parse(xml), "violation")) {
            total++;
            String rule = attribute(violation, "rule");
            if (rule.isEmpty()) {
                rule = "(no rule)";
            }
            byRule.merge(rule, 1, Integer::sum);
            byClass.merge(offender(violation), 1, Integer::sum);
        }
        out.append("  violations  ").append(total).append('\n');
        out.append("  by rule\n");
        if (byRule.isEmpty()) {
            out.append("    (none)\n");
        } else {
            for (Map.Entry<String, Integer> entry : sorted(byRule)) {
                out.append(String.format(Locale.US, "    %4d  %s%n", entry.getValue(), entry.getKey()));
            }
        }
        out.append("  top offenders\n");
        List<Map.Entry<String, Integer>> offenders = sorted(byClass);
        int limit = Math.min(10, offenders.size());
        if (limit == 0) {
            out.append("    (none)\n");
        } else {
            for (int i = 0; i < limit; i++) {
                Map.Entry<String, Integer> entry = offenders.get(i);
                out.append(String.format(Locale.US, "    %4d  %s%n", entry.getValue(), entry.getKey()));
            }
        }
        out.append("  html  ").append(display(root, html)).append('\n');
    }

    private static void appendCpd(StringBuilder out, Path root) throws Exception {
        out.append("CPD\n");
        Path xml = root.resolve("target/cpd.xml");
        Path html = root.resolve("target/reports/cpd.html");
        if (!Files.isRegularFile(xml)) {
            out.append("  report missing: ").append(display(root, xml)).append('\n');
        } else {
            out.append("  duplicates  ").append(elements(parse(xml), "duplication").size()).append('\n');
        }
        out.append("  html  ").append(display(root, html)).append('\n');
    }

    private static void appendArchUnit(StringBuilder out, Path root) throws Exception {
        out.append("ArchUnit\n");
        out.append("  cycles  ").append(cycleResult(root)).append('\n');
        Path metrics = root.resolve("target/metrics/archunit-metrics.txt");
        out.append("  metrics  ").append(display(root, metrics)).append('\n');
        if (Files.isRegularFile(metrics)) {
            String text = Files.readString(metrics, StandardCharsets.UTF_8);
            out.append(text);
            if (!text.endsWith("\n")) {
                out.append('\n');
            }
        }
    }

    private static String cycleResult(Path root) throws Exception {
        Path dir = root.resolve("target/surefire-reports");
        if (!Files.isDirectory(dir)) {
            return "not run (no surefire reports)";
        }
        boolean sawCycleTest = false;
        try (var files = Files.list(dir)) {
            List<Path> reports = files
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith("TEST-") && name.endsWith(".xml");
                    })
                    .sorted()
                    .toList();
            for (Path report : reports) {
                for (Element testcase : elements(parse(report), "testcase")) {
                    String name = attribute(testcase, "name");
                    String classname = attribute(testcase, "classname");
                    boolean cycleTest = classname.contains("ArchitectureMetrics")
                            && name.toLowerCase(Locale.US).contains("cycle");
                    if (!cycleTest) {
                        continue;
                    }
                    sawCycleTest = true;
                    String failure = childText(testcase, "failure");
                    String error = childText(testcase, "error");
                    if (failure != null) {
                        return "failed: " + oneLine(failure);
                    }
                    if (error != null) {
                        return "error: " + oneLine(error);
                    }
                }
            }
        }
        return sawCycleTest ? "none" : "not run";
    }

    private static String offender(Element violation) {
        String pkg = attribute(violation, "package");
        String type = attribute(violation, "class");
        String file = sourceFile(violation);
        if (type.isEmpty()) {
            return file.isEmpty() ? "(unknown)" : file;
        }
        String name = pkg.isEmpty() || type.contains(".") ? type : pkg + "." + type;
        if (!file.isEmpty() && !file.endsWith("/" + type + ".java") && !file.endsWith("\\" + type + ".java")) {
            return name + " (" + file.substring(Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\')) + 1) + ")";
        }
        return name;
    }

    private static String sourceFile(Element violation) {
        if (violation.getParentNode() instanceof Element parent) {
            return attribute(parent, "name");
        }
        return "";
    }

    private static List<Map.Entry<String, Integer>> sorted(Map<String, Integer> counts) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                .thenComparing(Map.Entry::getKey));
        return entries;
    }

    private static Map<String, long[]> directCounters(Document document) {
        Map<String, long[]> counters = new LinkedHashMap<>();
        NodeList children = document.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (!(node instanceof Element element) || !tagIs(element, "counter")) {
                continue;
            }
            counters.put(
                    element.getAttribute("type"),
                    new long[] { Long.parseLong(element.getAttribute("missed")),
                            Long.parseLong(element.getAttribute("covered")) });
        }
        return counters;
    }

    private static List<Element> elements(Document document, String name) {
        List<Element> found = new ArrayList<>();
        collect(document.getDocumentElement(), name, found);
        return found;
    }

    private static void collect(Element element, String name, List<Element> found) {
        if (tagIs(element, name)) {
            found.add(element);
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node instanceof Element child) {
                collect(child, name, found);
            }
        }
    }

    private static boolean tagIs(Element element, String name) {
        String tag = element.getLocalName() != null ? element.getLocalName() : element.getTagName();
        int colon = tag.indexOf(':');
        if (colon >= 0) {
            tag = tag.substring(colon + 1);
        }
        return name.equals(tag);
    }

    private static String attribute(Element element, String name) {
        return element.hasAttribute(name) ? element.getAttribute(name) : "";
    }

    private static String childText(Element element, String name) {
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node instanceof Element child && tagIs(child, name)) {
                return child.getTextContent();
            }
        }
        return null;
    }

    private static String oneLine(String text) {
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim().replaceAll("\\s+", " ");
        return flat.length() > 240 ? flat.substring(0, 240) + "..." : flat;
    }

    private static String display(Path root, Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        Path base = root.toAbsolutePath().normalize();
        String shown = absolute.startsWith(base)
                ? base.relativize(absolute).toString().replace('\\', '/')
                : absolute.toString();
        return Files.exists(path) ? shown : shown + " (missing)";
    }

    private static Document parse(Path path) throws IOException, ParserConfigurationException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setExpandEntityReferences(false);
        tryFeature(factory, XMLConstants.FEATURE_SECURE_PROCESSING, true);
        tryFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
        tryFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
        // JaCoCo names report.dtd in a DOCTYPE. Do not fetch it.
        tryFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        var builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
        try (InputStream in = Files.newInputStream(path)) {
            return builder.parse(in);
        }
    }

    private static void tryFeature(DocumentBuilderFactory factory, String feature, boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (ParserConfigurationException ignored) {
            // The empty entity resolver still blocks external DTDs.
        }
    }
}
