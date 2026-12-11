package metrics;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaPackage;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import com.tngtech.archunit.library.metrics.ArchitectureMetrics;
import com.tngtech.archunit.library.metrics.ComponentDependencyMetrics;
import com.tngtech.archunit.library.metrics.LakosMetrics;
import com.tngtech.archunit.library.metrics.MetricsComponents;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Runs only with {@code -Pmetrics}. The class name is outside Surefire's default patterns. */
class ArchitectureMetricsCheck {
    private static final String ROOT = "jp.hexcel";

    @Test
    void slicesUnderJpHexcelAreFreeOfCycles() {
        JavaClasses classes = productionClasses();
        assertFalse(classes.isEmpty(), "imported no production classes");
        SlicesRuleDefinition.slices()
                .matching(ROOT + ".(*)..")
                .should()
                .beFreeOfCycles()
                .check(classes);
    }

    @Test
    void fullPackageNamesAreFreeOfCycles() {
        SlicesRuleDefinition.slices()
                .matching(ROOT + ".(**)")
                .should()
                .beFreeOfCycles()
                .check(productionClasses());
    }

    @Test
    void coreDoesNotDependOnAwtSwingOrUi() {
        noClasses()
                .that().resideInAPackage(ROOT + ".core..")
                .should().dependOnClassesThat().resideInAnyPackage("java.awt..", "javax.swing..", ROOT + ".ui..")
                .check(productionClasses());
    }

    @Test
    void writesComponentAndLakosMetrics() throws IOException {
        JavaClasses classes = productionClasses();
        List<JavaPackage> topLevel = classes.getPackage(ROOT).getSubpackages().stream()
                .filter(ArchitectureMetricsCheck::isTopLevel)
                .sorted(Comparator.comparing(JavaPackage::getName))
                .toList();
        assertFalse(topLevel.isEmpty(), "no top-level packages under " + ROOT);

        var components = MetricsComponents.fromPackages(topLevel);
        var dependencies = ArchitectureMetrics.componentDependencyMetrics(components);
        var lakos = ArchitectureMetrics.lakosMetrics(components);
        String text = render(topLevel, dependencies, lakos);

        Path out = Path.of("target", "metrics", "archunit-metrics.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, text, StandardCharsets.UTF_8);
        assertTrue(text.contains(ROOT + ".core"), text);
        assertTrue(text.contains(ROOT + ".ui"), text);
        assertTrue(text.contains("CCD"), text);
        assertTrue(text.contains("NCCD"), text);
        assertTrue(Files.isRegularFile(out));
    }

    private static boolean isTopLevel(JavaPackage pkg) {
        String name = pkg.getName();
        String prefix = ROOT + ".";
        return name.startsWith(prefix) && name.indexOf('.', prefix.length()) < 0;
    }

    private static JavaClasses productionClasses() {
        return new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    private static String render(
            List<JavaPackage> packages, ComponentDependencyMetrics dependencies, LakosMetrics lakos) {
        StringBuilder out = new StringBuilder();
        out.append("Component dependency metrics (top-level packages under ").append(ROOT).append(")\n");
        out.append(String.format(
                Locale.US,
                "%-22s %4s %4s %12s %13s %9s%n",
                "package",
                "Ca",
                "Ce",
                "Instability",
                "Abstractness",
                "Distance"));
        for (JavaPackage pkg : packages) {
            String id = pkg.getName();
            out.append(String.format(
                    Locale.US,
                    "%-22s %4d %4d %12.4f %13.4f %9.4f%n",
                    id,
                    dependencies.getAfferentCoupling(id),
                    dependencies.getEfferentCoupling(id),
                    dependencies.getInstability(id),
                    dependencies.getAbstractness(id),
                    dependencies.getNormalizedDistanceFromMainSequence(id)));
        }
        out.append('\n');
        out.append("Lakos metrics\n");
        out.append("CCD ").append(lakos.getCumulativeComponentDependency()).append('\n');
        out.append(String.format(Locale.US, "ACD %.4f%n", lakos.getAverageComponentDependency()));
        out.append(String.format(Locale.US, "RACD %.4f%n", lakos.getRelativeAverageComponentDependency()));
        out.append(String.format(Locale.US, "NCCD %.4f%n", lakos.getNormalizedCumulativeComponentDependency()));
        return out.toString();
    }
}
