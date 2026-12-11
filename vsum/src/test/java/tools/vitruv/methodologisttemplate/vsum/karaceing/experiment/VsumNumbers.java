package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.io.IOException;
import java.io.Writer;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;

import tools.vitruv.change.composite.MetamodelDescriptor;
import tools.vitruv.change.propagation.ChangePropagationSpecification;
import tools.vitruv.dsls.reactions.runtime.reactions.AbstractReactionsChangePropagationSpecification;
import tools.vitruv.methodologisttemplate.vsum.karaceing.InitialStateLoader;
import tools.vitruv.methodologisttemplate.vsum.karaceing.KARaceIngChangePropagationSpecifications;

/**
 * Size numbers of the KA-RaceIng V-SUM, written as CSV files (Apache Commons CSV):
 * <ul>
 * <li>{@link #modelElements(List)}: the model elements of every model of the persisted initial state (root and all contained
 * elements, as in {@code vsum/uuid.uuid}); file {@code model_elements_per_model.csv}, columns
 * {@code model_file,metamodel,elements}, last row {@code TOTAL}.</li>
 * <li>{@link #cprs}: the consistency preservation rules (CPRs) between metamodels, one row per change propagation specification
 * (= one direction between a source and a target metamodel descriptor), with its number of reactions; file
 * {@code cprs_between_metamodels.csv}, columns {@code source_metamodel,target_metamodel,reactions}. The metamodels are the
 * namespace URIs of the {@link MetamodelDescriptor}s of the specification.</li>
 * <li>{@link #outgoing}: the same CPRs summed per source metamodel; file {@code cprs_outgoing_per_metamodel.csv}, columns
 * {@code source_metamodel,outgoing_cprs,outgoing_reactions}.</li>
 * </ul>
 * Both can be restricted by a list of {@link MetamodelDescriptor}s: only CPRs whose source and target metamodel are in the list
 * ({@link #restrictedTo(List, List)}) and only models of a metamodel in the list ({@link #modelElements(List)}) are counted.
 * Without a list everything counts.
 */
public final class VsumNumbers {

    /** One change propagation specification: a direction between two metamodel descriptors with its reactions. */
    public record Cpr(MetamodelDescriptor source, MetamodelDescriptor target, int reactions) {
    }

    /** The CPRs that start at one metamodel: their number and the sum of their reactions (also those to the metamodel itself). */
    public record Outgoing(MetamodelDescriptor source, int cprs, int reactions) {
    }

    /** One model of the initial state. */
    public record ModelSize(String file, String metamodel, int elements) {
    }

    /** The metamodels of the evaluation: CAD, brake specification, simulation, BOM, electrical, thermal, requirements, test bench (no feature model, no configuration). */
    public static final List<MetamodelDescriptor> EVALUATED_METAMODELS = List.of(
            MetamodelDescriptor.with("http://demonstrator.kit.edu/cad"),
            MetamodelDescriptor.with("http://www.example.org/brakesystem"),
            MetamodelDescriptor.with("http://www.example.org/simulink"),
            MetamodelDescriptor.with("http://example.org/bom"),
            MetamodelDescriptor.with("http://vitruv.tools/methodologisttemplate/electrical"),
            MetamodelDescriptor.with("http://vitruv.tools/methodologisttemplate/thermal"),
            MetamodelDescriptor.with("http://vitruv.tools/methodologisttemplate/requirements"),
            MetamodelDescriptor.with("http://vitruv.tools/methodologisttemplate/testbench"));

    private VsumNumbers() {
    }

    /** The specifications of the V-SUM with the number of their reactions, all of them. */
    public static List<Cpr> cprs() {
        return cprs(KARaceIngChangePropagationSpecifications.all());
    }

    /** As {@link #cprs()} for the given specifications; one that is not a reactions specification has 0 reactions. */
    public static List<Cpr> cprs(Iterable<ChangePropagationSpecification> specifications) {
        List<Cpr> result = new ArrayList<>();
        for (ChangePropagationSpecification specification : specifications) {
            int reactions = specification instanceof AbstractReactionsChangePropagationSpecification reactionsSpecification
                    ? reactionsSpecification.getReactions().size() : 0;
            result.add(new Cpr(specification.getSourceMetamodelDescriptor(), specification.getTargetMetamodelDescriptor(), reactions));
        }
        return result;
    }

    /**
     * The CPRs whose source and target metamodel are both in the list: each of the two descriptors must be contained in at least
     * one descriptor of the list, e.g. {@code List.of(MetamodelDescriptor.with("http://demonstrator.kit.edu/cad"), MetamodelDescriptor.with("http://example.org/bom"))}
     * keeps CAD to BOM, BOM to CAD and CAD to CAD. An empty list keeps none.
     */
    public static List<Cpr> restrictedTo(List<Cpr> cprs, List<MetamodelDescriptor> metamodels) {
        return cprs.stream().filter(cpr -> isIn(cpr.source(), metamodels) && isIn(cpr.target(), metamodels)).toList();
    }

    private static boolean isIn(MetamodelDescriptor descriptor, List<MetamodelDescriptor> metamodels) {
        return metamodels.stream().anyMatch(listed -> listed.contains(descriptor));
    }

    /** The outgoing CPRs and reactions per source metamodel of the given CPRs, in the order the metamodels first appear as source. */
    public static List<Outgoing> outgoing(List<Cpr> cprs) {
        java.util.Map<MetamodelDescriptor, int[]> sums = new java.util.LinkedHashMap<>();
        for (Cpr cpr : cprs) {
            int[] sum = sums.computeIfAbsent(cpr.source(), source -> new int[2]);
            sum[0]++;
            sum[1] += cpr.reactions();
        }
        return sums.entrySet().stream().map(entry -> new Outgoing(entry.getKey(), entry.getValue()[0], entry.getValue()[1])).toList();
    }

    /** The elements of each model file of the persisted initial state (src/test/resources/initialstate). */
    public static List<ModelSize> modelElements() throws IOException {
        return modelElements(null);
    }

    /**
     * As {@link #modelElements()}, but only the models whose metamodel is in the list (as for {@link #restrictedTo(List, List)});
     * {@code null} keeps all models, an empty list none.
     */
    public static List<ModelSize> modelElements(List<MetamodelDescriptor> metamodels) throws IOException {
        InitialStateLoader.registerPackages();
        Path folder;
        try {
            folder = Path.of(VsumNumbers.class.getResource("/initialstate").toURI());
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        ResourceSet resourceSet = new ResourceSetImpl();
        List<ModelSize> result = new ArrayList<>();
        for (String file : InitialStateLoader.MODEL_FILES) {
            Resource resource = resourceSet.getResource(URI.createFileURI(folder.resolve(file).toString()), true);
            String metamodel = resource.getContents().get(0).eClass().getEPackage().getNsURI();
            if (metamodels != null && !isIn(MetamodelDescriptor.with(metamodel), metamodels)) {
                continue;
            }
            int elements = 0;
            for (var iterator = resource.getAllContents(); iterator.hasNext(); iterator.next()) {
                elements++;
            }
            result.add(new ModelSize(file, metamodel, elements));
        }
        return result;
    }

    /** Writes {@code model_elements_per_model.csv} with the given models to the folder (created if missing). */
    public static void writeModelElements(Path folder, List<ModelSize> sizes) throws IOException {
        try (CSVPrinter printer = printer(folder.resolve("model_elements_per_model.csv"), "model_file", "metamodel", "elements")) {
            for (ModelSize size : sizes) {
                printer.printRecord(size.file(), size.metamodel(), size.elements());
            }
            printer.printRecord("TOTAL", "", sizes.stream().mapToInt(ModelSize::elements).sum());
        }
    }

    /** Writes {@code cprs_between_metamodels.csv} with the given CPRs to the folder (created if missing). */
    public static void writeCprs(Path folder, List<Cpr> cprs) throws IOException {
        try (CSVPrinter printer = printer(folder.resolve("cprs_between_metamodels.csv"), "source_metamodel", "target_metamodel", "reactions")) {
            for (Cpr cpr : cprs) {
                printer.printRecord(uris(cpr.source()), uris(cpr.target()), cpr.reactions());
            }
        }
    }

    /** Writes {@code cprs_outgoing_per_metamodel.csv} (columns {@code source_metamodel,outgoing_cprs,outgoing_reactions}) for the given CPRs to the folder. */
    public static void writeOutgoing(Path folder, List<Cpr> cprs) throws IOException {
        try (CSVPrinter printer = printer(folder.resolve("cprs_outgoing_per_metamodel.csv"), "source_metamodel", "outgoing_cprs", "outgoing_reactions")) {
            for (Outgoing outgoing : outgoing(cprs)) {
                printer.printRecord(uris(outgoing.source()), outgoing.cprs(), outgoing.reactions());
            }
        }
    }

    private static String uris(MetamodelDescriptor descriptor) {
        return new TreeSet<>(descriptor.getNsUris()).stream().collect(Collectors.joining(" "));
    }

    private static CSVPrinter printer(Path file, String... header) throws IOException {
        Files.createDirectories(file.getParent());
        Writer writer = Files.newBufferedWriter(file);
        return new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setHeader(header).get());
    }

    /** Writes both CSV files, restricted to {@link #EVALUATED_METAMODELS}, to the folder given as argument, by default target/experiment-results. */
    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args.length > 0 ? args[0] : System.getProperty("experiment.results.dir", "target/experiment-results"));
        writeModelElements(folder, modelElements(EVALUATED_METAMODELS));
        List<Cpr> evaluated = restrictedTo(cprs(), EVALUATED_METAMODELS);
        writeCprs(folder, evaluated);
        writeOutgoing(folder, evaluated);
    }
}
