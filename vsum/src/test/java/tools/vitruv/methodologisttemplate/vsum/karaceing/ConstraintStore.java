package tools.vitruv.methodologisttemplate.vsum.karaceing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import UVLPackage.BinaryConst;
import UVLPackage.Constant;
import UVLPackage.Constraint;
import UVLPackage.Constraints;
import UVLPackage.Feature;
import UVLPackage.Formula;
import UVLPackage.Negation;
import UVLPackage.Predicate;
import UVLPackage.Reference;
import UVLPackage.Term;
import UVLPackage.TermReference;
import UVLPackage.UVLModel;
import UVLPackage.uvlFactory;
import tools.vitruv.methodologisttemplate.consistency.UVLConstraintsToVitruvOCL;
import tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil;

/**
 * The constraint store of one VSUM: the VitruvOCL files of the feature model ({@code feature_tree.ocl},
 * {@code feature_constraints.ocl}) in the storage folder of the VSUM ({@code <storage>/constraints}); the files of the
 * consistency module are copied there when the VSUM is opened. {@link FeatureModelConstraints#check} evaluates the store.
 *
 * <p>Since 2026-11-23 the cross-tree constraints are part of the UVL model ({@code UVLModel.constraints}). Scenarios 2
 * and 5 therefore add and remove constraints as changes of the UVL model ({@link #add}, {@link #remove}): the constraint
 * CPRs ({@code karaceing/constraints/FeatureConstraintsToVOCL.reactions}) generate {@code feature_constraints.ocl} again
 * from the model (UVLConstraintsToVitruvOCL), and this class checks that they did.
 *
 * <p>New constraints are given in the constraint syntax of the role models ({@code prj.Hydrogen => des.SidePodMounting},
 * {@code !}, {@code &}, {@code |}, {@code =>}, {@code <=>}, parentheses, {@code X == 200}) and built as UVL formula
 * elements. In the invariants, a feature reference means "the feature is selected in the configuration"; of a value
 * comparison of a typed feature only the presence part is checked (configurations store no values).
 */
public final class ConstraintStore {

    /** One change of the store (for the snapshot / explorer). */
    public record Change(String op, String id, String source, String constraint, String ocl, List<String> features, List<String> valueParts) {
    }

    private final Path folder;
    private final List<Change> changes = new ArrayList<>();
    /** Changes the UVL model of the VSUM through a view and commits (set by the test base once the VSUM is open). */
    private Consumer<Consumer<UVLModel>> featureModelChanger;

    private ConstraintStore(Path folder) {
        this.folder = folder;
    }

    /** Copies the constraint files of the consistency module into {@code <storageFolder>/constraints}. */
    public static ConstraintStore create(Path storageFolder) {
        Path folder = storageFolder.resolve("constraints");
        try {
            Files.createDirectories(folder);
            for (Path file : FeatureModelConstraints.FILES) {
                Files.copy(file, folder.resolve(file.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ConstraintStore(folder);
    }

    /** Connects the store to the VSUM: constraints are added and removed through this change of the UVL model. */
    public void attach(Consumer<Consumer<UVLModel>> changer) {
        this.featureModelChanger = changer;
    }

    public List<Path> files() {
        return FeatureModelConstraints.FILES.stream().map(f -> folder.resolve(f.getFileName())).toList();
    }

    public List<Change> changes() {
        return List.copyOf(changes);
    }

    private Path crossTree() {
        return folder.resolve(FeatureModelConstraints.FEATURE_CONSTRAINTS.getFileName());
    }

    /**
     * Adds a cross-tree constraint (constraint syntax of the role models) named {@code id} to the UVL model of the VSUM
     * and checks that the constraint CPRs generated its invariant; returns the invariant (OCL#).
     */
    public String add(String id, String source, String constraint) {
        Translation t = translate(constraint);
        requireAttached();
        featureModelChanger.accept(model -> {
            Constraints constraints = model.getConstraints();
            if (constraints == null) {
                constraints = uvlFactory.eINSTANCE.createConstraints();
                model.setConstraints(constraints);
            }
            if (constraints.getConstraint().stream().anyMatch(c -> id.equals(c.getName()))) {
                throw new AssertionError("constraint " + id + " is already in the UVL model");
            }
            Constraint c = uvlFactory.eINSTANCE.createConstraint();
            c.setName(id);
            c.setFormula(FormulaBuilder.build(constraint, model));
            constraints.getConstraint().add(c);
        });
        String ocl = invariant(id);
        if (ocl == null) {
            throw new AssertionError("the constraint CPRs did not generate the invariant " + id + " in " + crossTree());
        }
        changes.add(new Change("added", id, source, constraint, ocl, List.copyOf(t.features), List.copyOf(t.valueParts)));
        return ocl;
    }

    /**
     * Removes the constraint {@code id} from the UVL model of the VSUM and checks that the constraint CPRs removed its
     * invariant; returns the removed invariant (OCL#).
     */
    public String remove(String id) {
        requireAttached();
        String ocl = invariant(id);
        String[] removed = new String[1];
        featureModelChanger.accept(model -> {
            Constraint c = model.getConstraints() == null ? null
                    : model.getConstraints().getConstraint().stream().filter(x -> id.equals(x.getName())).findFirst().orElse(null);
            if (c == null) {
                throw new AssertionError("constraint " + id + " is not in the UVL model");
            }
            removed[0] = UVLConstraintsToVitruvOCL.uvlText(c.getFormula());
            model.getConstraints().getConstraint().remove(c);
        });
        if (invariant(id) != null) {
            throw new AssertionError("the constraint CPRs did not remove the invariant " + id + " from " + crossTree());
        }
        Translation t = translate(removed[0]);
        Matcher source = Pattern.compile("(?m)^-- " + Pattern.quote(id) + " \\(([^)]*)\\):").matcher(ocl == null ? "" : ocl);
        changes.add(new Change("removed", id, source.find() ? source.group(1) : "UVL model", removed[0], ocl == null ? "" : ocl.substring(ocl.indexOf("context ")).strip(),
                List.copyOf(t.features), List.copyOf(t.valueParts)));
        return ocl;
    }

    /** The block of the invariant {@code id} (comment lines and invariant) in feature_constraints.ocl, or null. */
    private String invariant(String id) {
        Matcher m = Pattern.compile("(?m)^-- " + Pattern.quote(id) + " \\([^)]*\\): .*\\n(?:--.*\\n)*context [^\\n]* inv " + Pattern.quote(id)
                + ":\\n(?:[^\\n]+\\n)*").matcher(read(crossTree()));
        return m.find() ? m.group() : null;
    }

    private void requireAttached() {
        if (featureModelChanger == null) {
            throw new IllegalStateException("the constraint store is not attached to a VSUM (KARaceIngTestBase.openInitialState)");
        }
    }

    /** The invariant names in the store (tree structure and cross-tree constraints). */
    public Set<String> names() {
        Set<String> names = new LinkedHashSet<>();
        for (Path f : files()) {
            Matcher m = Pattern.compile("(?m)^context \\S+ inv (\\w+):").matcher(read(f));
            while (m.find()) {
                names.add(m.group(1));
            }
        }
        return names;
    }

    // ------------------------------------------------------------------ translation (as oclgen.py)

    record Translation(String ocl, Set<String> features, List<String> valueParts) {
    }

    private static final Pattern TOKEN = Pattern.compile("\\s*(<=>|=>|==|!=|>=|<=|[!&|()<>]|[A-Za-z_][\\w.]*|\\d+(?:\\.\\d+)?)");

    static Translation translate(String constraint) {
        List<String> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(constraint);
        int pos = 0;
        while (pos < constraint.length() && m.find(pos) && m.start() == pos) {
            tokens.add(m.group(1));
            pos = m.end();
        }
        if (!constraint.substring(pos).isBlank()) {
            throw new IllegalArgumentException("cannot parse '" + constraint + "' at " + pos);
        }
        Parser p = new Parser(tokens);
        String ocl = p.iff();
        if (p.i != tokens.size()) {
            throw new IllegalArgumentException("cannot parse '" + constraint + "'");
        }
        return new Translation(ocl, p.features, p.values);
    }

    private static final class Parser {
        final List<String> t;
        int i;
        final Set<String> features = new LinkedHashSet<>();
        final List<String> values = new ArrayList<>();

        Parser(List<String> tokens) {
            this.t = tokens;
        }

        String peek() {
            return i < t.size() ? t.get(i) : "";
        }

        String iff() {
            String a = imp();
            while (peek().equals("<=>")) {
                i++;
                String b = imp();
                a = "((" + a + " implies " + b + ") and (" + b + " implies " + a + "))";
            }
            return a;
        }

        String imp() {
            String a = or();
            if (peek().equals("=>")) {
                i++;
                a = "(" + a + " implies " + imp() + ")";
            }
            return a;
        }

        String or() {
            String a = and();
            while (peek().equals("|")) {
                i++;
                a = "(" + a + " or " + and() + ")";
            }
            return a;
        }

        String and() {
            String a = not();
            while (peek().equals("&")) {
                i++;
                a = "(" + a + " and " + not() + ")";
            }
            return a;
        }

        String not() {
            if (peek().equals("!")) {
                i++;
                return "(not " + not() + ")";
            }
            return atom();
        }

        String atom() {
            String tok = t.get(i++);
            if (tok.equals("(")) {
                String a = iff();
                i++; // ')'
                return a;
            }
            String feature = tok.contains(".") ? tok.substring(tok.indexOf('.') + 1) : tok;
            features.add(feature);
            if (Set.of("==", "!=", ">=", "<=", "<", ">").contains(peek())) {
                String op = t.get(i++);
                String value = t.get(i++);
                values.add(tok + " " + op + " " + value);
            }
            return "self.feature.exists(f | f.name == \"" + feature + "\" and f.isSelected)";
        }
    }

    /** Builds the UVL formula elements of a constraint in the syntax of the role models (features looked up by name). */
    private static final class FormulaBuilder {
        final List<String> t;
        final UVLModel model;
        int i;

        private FormulaBuilder(List<String> tokens, UVLModel model) {
            this.t = tokens;
            this.model = model;
        }

        static Formula build(String constraint, UVLModel model) {
            List<String> tokens = new ArrayList<>();
            Matcher m = TOKEN.matcher(constraint);
            int pos = 0;
            while (pos < constraint.length() && m.find(pos) && m.start() == pos) {
                tokens.add(m.group(1));
                pos = m.end();
            }
            FormulaBuilder b = new FormulaBuilder(tokens, model);
            Formula f = b.iff();
            if (b.i != tokens.size() || !constraint.substring(pos).isBlank()) {
                throw new IllegalArgumentException("cannot parse '" + constraint + "'");
            }
            return f;
        }

        String peek() {
            return i < t.size() ? t.get(i) : "";
        }

        Formula binary(UVLPackage.LogicalOperator op, Formula a, Formula b) {
            BinaryConst c = uvlFactory.eINSTANCE.createBinaryConst();
            c.setHas(op);
            c.getConnects().add(a);
            c.getConnects().add(b);
            return c;
        }

        Formula iff() {
            Formula a = imp();
            while (peek().equals("<=>")) {
                i++;
                a = binary(uvlFactory.eINSTANCE.createEquivalence(), a, imp());
            }
            return a;
        }

        Formula imp() {
            Formula a = or();
            if (peek().equals("=>")) {
                i++;
                a = binary(uvlFactory.eINSTANCE.createImplication(), a, imp());
            }
            return a;
        }

        Formula or() {
            Formula a = and();
            while (peek().equals("|")) {
                i++;
                a = binary(uvlFactory.eINSTANCE.createLogicalOr(), a, and());
            }
            return a;
        }

        Formula and() {
            Formula a = not();
            while (peek().equals("&")) {
                i++;
                a = binary(uvlFactory.eINSTANCE.createAnd(), a, not());
            }
            return a;
        }

        Formula not() {
            if (peek().equals("!")) {
                i++;
                Negation n = uvlFactory.eINSTANCE.createNegation();
                n.setFormula(not());
                return n;
            }
            return atom();
        }

        Formula atom() {
            String tok = t.get(i++);
            if (tok.equals("(")) {
                Formula a = iff();
                i++; // ')'
                return a;
            }
            Feature feature = feature(tok);
            if (Set.of("==", "!=", ">=", "<=", "<", ">").contains(peek())) {
                String op = t.get(i++);
                Predicate p = uvlFactory.eINSTANCE.createPredicate();
                p.setHas(switch (op) {
                case "==" -> uvlFactory.eINSTANCE.createEquals();
                case "!=" -> uvlFactory.eINSTANCE.createUnequals();
                case ">" -> uvlFactory.eINSTANCE.createGreather();
                case "<" -> uvlFactory.eINSTANCE.createLesser();
                case ">=" -> uvlFactory.eINSTANCE.createGreatherEquals();
                default -> uvlFactory.eINSTANCE.createLesserEquals();
                });
                TermReference left = uvlFactory.eINSTANCE.createTermReference();
                left.setFeature(feature);
                Constant right = uvlFactory.eINSTANCE.createConstant();
                right.setValue(Double.parseDouble(t.get(i++)));
                p.getConnects().add(left);
                p.getConnects().add((Term) right);
                return p;
            }
            Reference r = uvlFactory.eINSTANCE.createReference();
            r.setFeature(feature);
            return r;
        }

        Feature feature(String token) {
            String name = token.contains(".") ? token.substring(token.indexOf('.') + 1) : token;
            Feature f = KARaceIngUtil.findFeature(model, name);
            if (f == null) {
                throw new AssertionError("feature " + name + " of the constraint is not in the feature model");
            }
            return f;
        }
    }

    private static String unqualified(String constraint) {
        return constraint.replaceAll("\\b[a-z]+\\.([A-Z])", "$1");
    }

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path p, String content) {
        try {
            Files.writeString(p, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** JSON of the changes (for the snapshot). */
    public String changesJson() {
        return "[" + changes.stream().map(c -> "{\"op\":" + json(c.op()) + ",\"id\":" + json(c.id()) + ",\"source\":" + json(c.source())
                + ",\"constraint\":" + json(c.constraint()) + ",\"ocl\":" + json(c.ocl()) + ",\"features\":["
                + c.features().stream().map(ConstraintStore::json).collect(Collectors.joining(",")) + "],\"valueParts\":["
                + c.valueParts().stream().map(ConstraintStore::json).collect(Collectors.joining(",")) + "]}").collect(Collectors.joining(",")) + "]";
    }

    static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
            case '"' -> sb.append("\\\"");
            case '\\' -> sb.append("\\\\");
            case '\n' -> sb.append("\\n");
            case '\r' -> sb.append("\\r");
            case '\t' -> sb.append("\\t");
            default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
            }
        }
        return sb.append('"').toString();
    }
}
