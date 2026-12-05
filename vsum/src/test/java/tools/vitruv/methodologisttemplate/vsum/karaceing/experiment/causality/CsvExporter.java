package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.uuidText;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts.Conflict;

/**
 * Writes all eChanges of causal graphs as CSV, one row per eChange, for an evaluation outside of the tests (e.g. with a
 * spreadsheet or pandas). Example row:
 * <pre>
 * id,scenario,commit,origin,depth,reaction,trigger,model,uuid,element,feature,conflicts,text
 * R1.c2.n2,R1,2,REACTION,1,overlapBrakesystemToBom::DiskVentilatedChanged,R1.c2.n1,karaceing.bom,ord__vjU...,StringParameterValue of DES-FrontBrakeDisc,value,,"Changed ... value solid to vented"
 * </pre>
 * conflicts lists the IDs of the conflicting eChanges of the other scenario, separated by spaces.
 */
public final class CsvExporter {

    private static final String HEADER = "id,scenario,commit,origin,depth,reaction,trigger,model,uuid,element,feature,conflicts,text";

    /** Only static methods. */
    private CsvExporter() {
    }

    /**
     * Writes the eChanges of both graphs.
     *
     * @param file      e.g. target/causality/R1_R7.csv
     * @param conflicts the conflicts of a and b (see {@link EChangeConflicts#find})
     */
    public static void write(Path file, CausalGraph a, CausalGraph b, List<Conflict> conflicts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        Stream.of(a, b).flatMap(CausalGraph::nodes).forEach(node -> lines.add(row(node, conflicts)));
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.write(file, lines);
    }

    private static String row(ChangeNode node, List<Conflict> conflicts) {
        String conflictsWith = conflicts.stream()
                .flatMap(conflict -> conflict.a() == node ? Stream.of(conflict.b()) : conflict.b() == node ? Stream.of(conflict.a()) : Stream.empty())
                .map(ChangeNode::id).collect(Collectors.joining(" "));
        return Stream.of(node.id(), node.commit().scenario(), String.valueOf(node.commit().number()), node.origin().name(),
                String.valueOf(node.depth()), node.cause() == null ? "" : node.cause().reaction(),
                node.cause() == null ? "" : node.cause().trigger().id(), node.model(), node.element() == null ? "" : uuidText(node.element()),
                node.elementName(), node.feature() == null ? "" : node.feature(), conflictsWith, node.text())
                .map(CsvExporter::field).collect(Collectors.joining(","));
    }

    /** The value as CSV field: in quotes if it contains a comma, quote or line break. */
    private static String field(String value) {
        return value.matches("(?s).*[,\"\n].*") ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }
}
