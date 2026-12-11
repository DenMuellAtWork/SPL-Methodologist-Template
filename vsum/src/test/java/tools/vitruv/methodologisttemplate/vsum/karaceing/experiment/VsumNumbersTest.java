package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.vitruv.change.composite.MetamodelDescriptor;

/** Writes the size numbers of the V-SUM as CSV files (see {@link VsumNumbers}) and checks them against the persisted initial state. */
public class VsumNumbersTest {

    private static final Path FOLDER = Path.of(System.getProperty("experiment.results.dir", "target/experiment-results"));

    @Test
    public void modelElements() throws IOException {
        VsumNumbers.writeModelElements(FOLDER, VsumNumbers.modelElements(VsumNumbers.EVALUATED_METAMODELS));
        assertEquals(5801 - 1057 - 781, VsumNumbers.modelElements(VsumNumbers.EVALUATED_METAMODELS).stream().mapToInt(VsumNumbers.ModelSize::elements).sum(),
                "elements of the 11 models of the evaluated metamodels (5,801 lines in vsum/uuid.uuid minus feature model and configuration)");
        assertTrue(Files.exists(FOLDER.resolve("model_elements_per_model.csv")));
    }

    @Test
    public void modelElementsRestricted() throws IOException {
        MetamodelDescriptor cad = MetamodelDescriptor.with("http://demonstrator.kit.edu/cad");
        MetamodelDescriptor bom = MetamodelDescriptor.with("http://example.org/bom");
        List<VsumNumbers.ModelSize> sizes = VsumNumbers.modelElements(List.of(cad, bom));
        assertEquals(java.util.Set.of("des.cad", "crash.cad", "kin.cad", "aero.cad", "karaceing.bom"),
                sizes.stream().map(VsumNumbers.ModelSize::file).collect(java.util.stream.Collectors.toSet()));
        assertEquals(285 + 369, sizes.stream().mapToInt(VsumNumbers.ModelSize::elements).sum());
    }

    @Test
    public void cprs() throws IOException {
        List<VsumNumbers.Cpr> all = VsumNumbers.cprs();
        List<VsumNumbers.Cpr> evaluated = VsumNumbers.restrictedTo(all, VsumNumbers.EVALUATED_METAMODELS);
        VsumNumbers.writeCprs(FOLDER, evaluated);
        VsumNumbers.writeOutgoing(FOLDER, evaluated);
        List<VsumNumbers.Outgoing> outgoing = VsumNumbers.outgoing(evaluated);
        assertEquals(8, outgoing.size());
        assertEquals(evaluated.stream().mapToInt(VsumNumbers.Cpr::reactions).sum(), outgoing.stream().mapToInt(VsumNumbers.Outgoing::reactions).sum());
        MetamodelDescriptor cad = MetamodelDescriptor.with("http://demonstrator.kit.edu/cad");
        MetamodelDescriptor bom = MetamodelDescriptor.with("http://example.org/bom");
        List<VsumNumbers.Cpr> restricted = VsumNumbers.restrictedTo(all, List.of(cad, bom));
        assertTrue(restricted.stream().allMatch(c -> List.of(cad, bom).contains(c.source()) && List.of(cad, bom).contains(c.target())));
        assertEquals(15, restricted.stream().filter(c -> c.source().equals(cad) && c.target().equals(bom)).findFirst().orElseThrow().reactions());
        assertEquals(0, VsumNumbers.restrictedTo(all, List.of()).size());
        System.out.println("CPRs: " + all.size() + " specifications, " + all.stream().mapToInt(VsumNumbers.Cpr::reactions).sum() + " reactions");
    }
}
