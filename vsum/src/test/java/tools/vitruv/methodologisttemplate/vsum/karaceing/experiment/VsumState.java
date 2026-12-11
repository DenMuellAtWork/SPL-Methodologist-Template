package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;

import tools.vitruv.methodologisttemplate.vsum.karaceing.InitialStateLoader;
import tools.vitruv.methodologisttemplate.vsum.karaceing.KARaceIngTestBase;

/**
 * The state of a V-SUM as a set of text lines that can be compared with the state of another V-SUM (see {@link #diff}): the elements
 * of all its models with their attribute values and references, the correspondences of every element and the notifications that were
 * shown. Independent of UUIDs and file locations; the order of the lines (and of the elements in lists) is not part of the state,
 * so two states are equal if they have the same lines. Example lines:
 * <pre>
 * model des.cad.model/Cad[Brake]/FrontBrakeDisc : Disc {thickness=22.0}
 * corr des.cad.model/Cad[Brake]/FrontBrakeDisc ~ karaceing.bom/Bom/DES-FrontBrakeDisc
 * notified [Notify -> Design Engineer] New requirement ANF-R01 ...
 * </pre>
 */
final class VsumState {

    /** Only static methods. */
    private VsumState() {
    }

    /**
     * The state of the V-SUM of the test, a sorted list of lines without duplicates. Example:
     * {@code VsumState.of(target)} for the test the changes were applied on, before its V-SUM is disposed.
     */
    static List<String> of(KARaceIngTestBase test) {
        // one path per element: file name, then the names (or type and position) of the containers
        Map<EObject, String> paths = new IdentityHashMap<>();
        List<EObject> all = new ArrayList<>();
        for (Resource resource : test.vsum.getViewSourceModels()) {
            String file = resource.getURI().lastSegment();
            for (EObject root : resource.getContents()) {
                register(root, file + "/" + label(root, 0, List.of(root)), paths, all);
            }
        }
        TreeSet<String> lines = new TreeSet<>();
        for (EObject element : all) {
            String path = paths.get(element);
            lines.add("model " + path + " : " + element.eClass().getName() + " {" + features(element, paths) + "}");
            try {
                for (EObject other : test.correspondencesOf(element)) {
                    lines.add("corr " + path + " ~ " + paths.getOrDefault(other, "(outside) " + InitialStateLoader.nameOf(other)));
                }
            } catch (RuntimeException e) {
                lines.add("corr " + path + " ~ ERROR " + e);
            }
        }
        test.notificationLines().forEach(n -> lines.add("notified " + n));
        return new ArrayList<>(lines);
    }

    /**
     * The lines that are only in a and those only in b, as text: "only in A", "only in B" and the lines, or an empty string if the
     * states are equal. Example: {@code diff("R6->R9", a, "R6||R9", b)}.
     */
    static String diff(String nameA, List<String> a, String nameB, List<String> b) {
        List<String> onlyA = a.stream().filter(line -> !b.contains(line)).toList();
        List<String> onlyB = b.stream().filter(line -> !a.contains(line)).toList();
        StringBuilder out = new StringBuilder();
        onlyA.forEach(line -> out.append("only in ").append(nameA).append(": ").append(line).append('\n'));
        onlyB.forEach(line -> out.append("only in ").append(nameB).append(": ").append(line).append('\n'));
        return out.toString();
    }

    private static void register(EObject element, String path, Map<EObject, String> paths, List<EObject> all) {
        paths.put(element, path);
        all.add(element);
        // siblings with the same label get their position, so that their paths differ
        Map<String, Integer> counts = new HashMap<>();
        List<EObject> children = element.eContents();
        for (EObject child : children) {
            counts.merge(label(child, 0, children), 1, Integer::sum);
        }
        Map<String, Integer> seen = new HashMap<>();
        for (EObject child : children) {
            String base = label(child, 0, children);
            int position = seen.merge(base, 1, Integer::sum) - 1;
            register(child, path + "/" + (counts.get(base) > 1 ? base + "#" + position : base), paths, all);
        }
    }

    /** E.g. "Disc[FrontBrakeDisc]" for a named element, "Parameter" for an unnamed one (position is added by the caller if needed). */
    private static String label(EObject element, int unused, Collection<EObject> siblings) {
        String name = InitialStateLoader.nameOf(element);
        return element.eClass().getName() + (name == null ? "" : "[" + name + "]");
    }

    private static String features(EObject element, Map<EObject, String> paths) {
        List<String> parts = new ArrayList<>();
        for (EStructuralFeature feature : element.eClass().getEAllStructuralFeatures()) {
            if (feature.isDerived() || feature.isTransient() || !element.eIsSet(feature)) {
                continue;
            }
            if (feature instanceof EReference reference && reference.isContainment()) {
                continue;
            }
            Object value = element.eGet(feature);
            String text;
            if (feature instanceof EAttribute) {
                text = value instanceof Collection<?> c ? c.stream().map(String::valueOf).sorted().collect(Collectors.joining(",", "[", "]"))
                        : String.valueOf(value);
            } else if (value instanceof Collection<?> c) {
                text = c.stream().map(o -> pathOf(o, paths)).sorted().collect(Collectors.joining(",", "[", "]"));
            } else {
                text = pathOf(value, paths);
            }
            parts.add(feature.getName() + "=" + text);
        }
        parts.sort(null);
        return String.join("; ", parts);
    }

    private static String pathOf(Object target, Map<EObject, String> paths) {
        return target instanceof EObject o ? "->" + paths.getOrDefault(o, "(outside) " + InitialStateLoader.nameOf(o)) : String.valueOf(target);
    }
}
