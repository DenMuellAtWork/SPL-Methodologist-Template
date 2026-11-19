package tools.vitruv.methodologisttemplate.consistency.karaceing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * Remainder of the former Java implementation of the overlap rules. The overlap rules AR1-AR13 are now written in
 * the overlap reactions themselves ({@code karaceing/overlap/Overlap*To*.reactions}, helpers in {@link OverlapUtil}).
 * What is left here is used by the reverse Feature CPRs ({@code karaceing/reverse}), which are not part of the
 * overlap rework: the notification about the trace links of a newly mapped requirement, and the classification of
 * requirements and solution-space artefacts used by {@link KARaceIngUtil}.
 */
public final class KARaceIngOverlapRules {

    /** Title of all KA-RaceIng notification dialogs. */
    public static final String TITLE = "KA-RaceIng consistency";

    private KARaceIngOverlapRules() {
    }

    /**
     * A requirement was mapped to a feature: it traces to all artefacts of the feature. The owners of these
     * artefacts are informed (one notification per role); Vitruvius cannot infer what the requirement means for them.
     */
    public static synchronized List<String> newRequirementTraces(EObject requirement, String featureName, Iterable<EObject> artefacts) {
        Map<String, List<String>> byRole = new LinkedHashMap<>();
        for (EObject a : KARaceIngUtil.alive(artefacts)) {
            if (!isRequirement(a) && isSolutionArtefact(a)) {
                byRole.computeIfAbsent(OverlapUtil.role(a), k -> new ArrayList<>()).add(OverlapUtil.displayName(a) + " (" + OverlapUtil.file(a) + ")");
            }
        }
        List<String> out = new ArrayList<>();
        byRole.forEach((r, arts) -> out.add("[Notify → " + r + "] New requirement " + OverlapUtil.displayName(requirement) + " '" + text(requirement)
                + "' (mapped to the feature " + featureName + ") traces to your artefacts " + abbreviate(arts, 10) + ". Vitruvius cannot infer its"
                + " semantic consequences: check whether the artefacts satisfy it. Contact: Project Manager (prj.requirements)."));
        return out;
    }

    /** true for a requirement of the requirements specification. */
    static boolean isRequirement(EObject o) {
        return o != null && "Requirement".equals(o.eClass().getName());
    }

    /** true for an element of a solution-space model (not the feature model, the configurations or the requirements). */
    static boolean isSolutionArtefact(EObject o) {
        String file = OverlapUtil.file(o);
        String kind = file.isEmpty() ? o.eClass().getEPackage().getName().toLowerCase() : file.substring(file.lastIndexOf('.') + 1);
        return !Set.of("uvl", "config", "configuration", "requirements").contains(kind);
    }

    private static String text(EObject requirement) {
        EStructuralFeature f = requirement.eClass().getEStructuralFeature("text");
        Object v = f == null ? null : requirement.eGet(f);
        return v == null ? "" : String.valueOf(v);
    }

    private static String abbreviate(List<String> items, int max) {
        if (items.size() <= max) {
            return String.join(", ", items);
        }
        return String.join(", ", items.subList(0, max)) + " and " + (items.size() - max) + " more";
    }
}
