package tools.vitruv.methodologisttemplate.consistency;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;

/**
 * Translates the cross-tree constraints of a UVL model (instance of {@code UVL.ecore}) into VitruvOCL (OCL#)
 * invariants over the configurations of the product line V-SUM.
 *
 * <h2>Semantics</h2>
 * Every constraint becomes one invariant on {@code configurationPackage::Configuration}. A feature reference
 * {@code X} means "X is selected in this configuration":
 * {@code self.feature.exists(f | f.name == "X" and f.isSelected)}. A feature that is not (or no longer) part of a
 * configuration therefore counts as not selected.
 * <ul>
 * <li>{@code !A} becomes {@code (not A)}, {@code A & B} becomes {@code (A and B)}, {@code A | B} becomes
 * {@code (A or B)}, {@code A => B} becomes {@code (A implies B)}, and {@code A <=> B} becomes
 * {@code ((A implies B) and (B implies A))}.</li>
 * <li>A predicate over values ({@code MaxVehicleMass == 220}) cannot be checked on configurations, because the
 * configuration metamodel stores no feature values. Only its presence part is checked: all features that the
 * predicate refers to are selected. The value comparison is reported in {@link Invariant#valueParts()} and as a
 * comment in the generated file.</li>
 * </ul>
 * The output has the same format as {@code karaceing-generator/oclgen.py} and {@code feature_constraints.ocl}
 * (invariants {@code C001}, {@code C002}, ... in the order of {@code UVLModel.constraints.constraint}).
 *
 * <h2>Metamodel</h2>
 * The class reads the UVL model reflectively (by class and feature names), so it does not depend on the generated
 * code of {@code UVL.ecore}. It needs the structural features in {@link MM}, which {@code UVL.ecore} has since the
 * extension of 2026-11-23 (see {@code docs/UVL_CONSTRAINTS_TO_OCL.md}); for a model of an older metamodel,
 * {@link #translate(EObject)} throws an {@link UnsupportedConstraintException} that names the missing feature.
 *
 * <h2>Use in the V-SUM</h2>
 * The constraint CPRs ({@code karaceing/constraints/FeatureConstraintsToVOCL.reactions}) call
 * {@link #writeToConstraintStore(EObject)} whenever a constraint is added or removed, and
 * {@link #constraintsReferringTo(EObject, EObject)} when a feature is removed (its constraints are deleted).
 */
public final class UVLConstraintsToVitruvOCL {

    /** Names of the classes and structural features of {@code UVL.ecore} that the translation reads. */
    public static final class MM {
        // already in UVL.ecore
        public static final String UVL_MODEL_CONSTRAINTS = "constraints";      // UVLModel.constraints : Constraints
        public static final String CONSTRAINTS_CONSTRAINT = "constraint";      // Constraints.constraint : Constraint[*]
        public static final String CONSTRAINT_FORMULA = "formula";             // Constraint.formula : Formula
        public static final String CONSTRAINT_NAME = "name";                   // Constraint.name : EString (invariant name)
        public static final String BINARY_OPERATOR = "has";                    // BinaryConst.has, Predicate.has, BinaryExpression.has
        public static final String BINARY_OPERANDS = "connects";               // BinaryConst.connects : Formula[2], Predicate.connects : Term[2]
        public static final String FEATURE_NAME = "name";                      // Feature.name
        // added by the extension of 2026-11-23 (docs/UVL_CONSTRAINTS_TO_OCL.md)
        public static final String REFERENCE_FEATURE = "feature";              // Reference.feature, TermReference.feature : Feature
        public static final String UNARY_OPERAND = "formula";                  // Negation.formula, ParenthesisConst.formula : Formula
        public static final String PARENTHESIS_TERM = "term";                  // ParenthesisExpression.term : Term
        public static final String CONSTANT_VALUE = "value";                   // Constant.value : EDouble (or any value)
        public static final String FUNCTION_ARGUMENT = "feature";              // Sum/Average/Length.feature : Feature (optional)

        private MM() {
        }
    }

    /** Settings of the generated invariants. */
    public record Options(String namePrefix, int firstNumber, String context, String severity, List<String> header) {

        /** {@code C001}, {@code C002}, ... on {@code configurationPackage::Configuration}, severity CRITICAL. */
        public static Options defaults() {
            return new Options("C", 1, "configurationPackage::Configuration", "CRITICAL", List.of(
                    "-- Cross-tree constraints of the feature model as VitruvOCL (OCL#) constraints.",
                    "-- GENERATED by UVLConstraintsToVitruvOCL from the UVL model of the V-SUM; do not edit by hand.",
                    "--",
                    "-- Each invariant checks one constraint on every configuration of the V-SUM. \"X\" stands for \"the feature X is",
                    "-- selected in the configuration\": self.feature.exists(f | f.name == \"X\" and f.isSelected). A feature that is",
                    "-- not (or no longer) part of a configuration counts as not selected.",
                    "-- The tree structure of the feature model is checked by feature_tree.ocl."));
        }

        public Options withNamePrefix(String prefix) {
            return new Options(prefix, firstNumber, context, severity, header);
        }

        public Options withHeader(List<String> lines) {
            return new Options(namePrefix, firstNumber, context, severity, List.copyOf(lines));
        }
    }

    /**
     * One generated invariant.
     *
     * @param name       invariant name, e.g. {@code C004} ({@code Constraint.name}, or numbered if the constraint has none)
     * @param source     where the constraint is stored, e.g. {@code karaceing.uvl}
     * @param uvl        the constraint in UVL syntax, e.g. {@code AutonomousBrakeHardware <=> Driverless}
     * @param ocl        the OCL# expression (fully parenthesised)
     * @param features   names of the features the constraint refers to
     * @param valueParts value comparisons that are checked for their presence part only
     * @param warnings   problems that did not stop the translation (e.g. a reference to a removed feature)
     */
    public record Invariant(String name, String source, String uvl, String ocl, Set<String> features, List<String> valueParts,
            List<String> warnings) {

        /** The invariant as a block of an {@code .ocl} file (comment lines, context, severity, message, expression). */
        public String render(Options options) {
            StringBuilder sb = new StringBuilder();
            sb.append("-- ").append(name).append(" (").append(source).append("): ").append(uvl).append('\n');
            if (!valueParts.isEmpty()) {
                sb.append("-- Value comparison not checkable on configurations (no values): ").append(String.join("; ", valueParts))
                        .append(". Only the presence part is checked.\n");
            }
            for (String w : warnings) {
                sb.append("-- WARNING: ").append(w).append('\n');
            }
            sb.append("context ").append(options.context()).append(" inv ").append(name).append(":\n");
            sb.append("    @severity ").append(options.severity()).append('\n');
            sb.append("    @message \"Configuration {self.name} violates ").append(name).append(": ").append(escapeMessage(uvl))
                    .append(valueParts.isEmpty() ? "" : " (presence part)").append("\"\n");
            sb.append(wrap(ocl, 110, "    ")).append('\n');
            return sb.toString();
        }
    }

    /** The UVL model, or the metamodel it conforms to, cannot be translated. */
    public static final class UnsupportedConstraintException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public UnsupportedConstraintException(String message) {
            super(message);
        }
    }

    private UVLConstraintsToVitruvOCL() {
    }

    // ------------------------------------------------------------------ public API

    /** Translates all constraints of the UVL model with the default options. */
    public static List<Invariant> translate(EObject uvlModel) {
        return translate(uvlModel, Options.defaults());
    }

    /**
     * Translates all constraints of the UVL model ({@code UVLModel.constraints.constraint}, in this order). An invariant
     * gets the name of its constraint ({@code Constraint.name}); a constraint without a name gets the next free number
     * ({@code C001}, {@code C002}, ...).
     */
    public static List<Invariant> translate(EObject uvlModel, Options options) {
        List<Invariant> result = new ArrayList<>();
        List<EObject> constraints = constraintsOf(uvlModel);
        Set<String> used = new LinkedHashSet<>();
        for (EObject constraint : constraints) {
            String name = constraintName(constraint);
            if (name != null) {
                if (!used.add(name)) {
                    throw new UnsupportedConstraintException("two constraints are named " + name);
                }
            }
        }
        int number = options.firstNumber();
        for (EObject constraint : constraints) {
            String name = constraintName(constraint);
            if (name == null) {
                do {
                    name = String.format("%s%03d", options.namePrefix(), number++);
                } while (used.contains(name));
                used.add(name);
            }
            result.add(translateConstraint(constraint, name));
        }
        return result;
    }

    /** Translates one {@code Constraint} into an invariant with the given name. */
    public static Invariant translateConstraint(EObject constraint, String name) {
        EObject formula = (EObject) get(constraint, MM.CONSTRAINT_FORMULA);
        if (formula == null) {
            throw new UnsupportedConstraintException("Constraint " + name + " has no formula");
        }
        Translation t = new Translation();
        String ocl = t.ocl(formula);
        return new Invariant(name, sourceOf(constraint), uvlText(formula), ocl, Collections.unmodifiableSet(new LinkedHashSet<>(t.features)), List.copyOf(t.valueParts),
                List.copyOf(t.warnings));
    }

    /** The complete content of an {@code .ocl} file for all constraints of the UVL model. */
    public static String generate(EObject uvlModel, Options options) {
        List<Invariant> invariants = translate(uvlModel, options);
        StringBuilder sb = new StringBuilder();
        options.header().forEach(l -> sb.append(l).append('\n'));
        sb.append('\n');
        for (Invariant inv : invariants) {
            sb.append(inv.render(options)).append('\n');
        }
        List<Invariant> withValues = invariants.stream().filter(i -> !i.valueParts().isEmpty()).toList();
        if (!withValues.isEmpty()) {
            sb.append("-- ---------------------------------------------------------------------------------------------------------\n");
            sb.append("-- Value comparisons not checked on configurations (").append(withValues.size()).append(" constraints): the configuration metamodel\n");
            sb.append("-- stores no values of typed features, so only the presence part of these constraints is checked above.\n");
            for (Invariant inv : withValues) {
                sb.append("--   ").append(inv.name()).append(": ").append(String.join("; ", inv.valueParts())).append('\n');
            }
        }
        return sb.toString();
    }

    public static String generate(EObject uvlModel) {
        return generate(uvlModel, Options.defaults());
    }

    /** Writes the generated constraints to {@code file} (e.g. {@code <storage folder>/constraints/feature_constraints.ocl}). */
    public static void write(EObject uvlModel, Path file, Options options) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, generate(uvlModel, options), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void write(EObject uvlModel, Path file) {
        write(uvlModel, file, Options.defaults());
    }

    /** Relative path of the VitruvOCL file of the cross-tree constraints in the constraint store of the V-SUM. */
    public static final String CONSTRAINT_STORE_FILE = "constraints/feature_constraints.ocl";

    /**
     * Writes the invariants of all constraints of the UVL model to the constraint store of the V-SUM:
     * {@value #CONSTRAINT_STORE_FILE}, relative to the folder of the file that stores the UVL model. Does nothing for
     * a UVL model that is not stored in a file.
     *
     * @return the written file, or {@code null}
     */
    public static Path writeToConstraintStore(EObject uvlModel) {
        Resource resource = uvlModel.eResource();
        URI uri = resource == null ? null : resource.getURI();
        if (uri == null || !uri.isFile()) {
            return null;
        }
        Path file = Path.of(uri.toFileString()).toAbsolutePath().getParent().resolve(CONSTRAINT_STORE_FILE);
        write(uvlModel, file);
        return file;
    }

    /**
     * The constraints of the UVL model that refer to the feature or to a feature below it (in a {@code Reference},
     * {@code TermReference} or {@code Function}). Used when a feature is removed: such a constraint would refer to a
     * feature outside the feature model.
     */
    public static List<EObject> constraintsReferringTo(EObject uvlModel, EObject feature) {
        List<EObject> result = new ArrayList<>();
        for (EObject constraint : constraintsOf(uvlModel)) {
            Object formula = getOptional(constraint, MM.CONSTRAINT_FORMULA);
            if (formula instanceof EObject f && refersTo(f, feature)) {
                result.add(constraint);
            }
        }
        return result;
    }

    /** "C039 (BackfireProtection <=> Hydrogen & Combustion), C040 (...)": names and formulas of the constraints. */
    public static String describe(List<? extends EObject> constraints) {
        List<String> parts = new ArrayList<>();
        for (EObject c : constraints) {
            Object formula = getOptional(c, MM.CONSTRAINT_FORMULA);
            String name = constraintName(c);
            parts.add((name == null ? "unnamed constraint" : name) + (formula instanceof EObject f ? " (" + uvlText(f) + ")" : ""));
        }
        return String.join(", ", parts);
    }

    /** true if the element, or an element below it, refers to the feature or to a feature below it. */
    private static boolean refersTo(EObject element, EObject feature) {
        if (is(element, "Reference") || is(element, "TermReference") || is(element, "Function")) {
            Object target = getOptional(element, MM.REFERENCE_FEATURE);
            if (target instanceof EObject t && isSameOrBelow(t, feature)) {
                return true;
            }
        }
        for (String name : List.of(MM.BINARY_OPERANDS, MM.UNARY_OPERAND, MM.PARENTHESIS_TERM)) {
            for (EObject child : asObjects(getOptional(element, name))) {
                if (refersTo(child, feature)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isSameOrBelow(EObject candidate, EObject ancestor) {
        for (EObject o = candidate; o != null; o = o.eContainer()) {
            if (o == ancestor) {
                return true;
            }
        }
        return false;
    }

    private static String constraintName(EObject constraint) {
        Object name = getOptional(constraint, MM.CONSTRAINT_NAME);
        return name == null || name.toString().isBlank() ? null : name.toString();
    }

    private static String sourceOf(EObject element) {
        Resource resource = element.eResource();
        URI uri = resource == null ? null : resource.getURI();
        return uri == null || uri.lastSegment() == null ? "UVL model" : uri.lastSegment();
    }

    /** The formula in UVL syntax with the feature names of the model (e.g. {@code A => (B | !C)}). */
    public static String uvlText(EObject formula) {
        return text(formula, 0);
    }

    // ------------------------------------------------------------------ translation to OCL#

    private static final class Translation {
        final Set<String> features = new LinkedHashSet<>();
        final List<String> valueParts = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        String ocl(EObject f) {
            if (is(f, "Reference")) {
                return selected(referencedFeature(f, "Reference"));
            }
            if (is(f, "Negation")) {
                return "(not " + ocl(operand(f, "Negation")) + ")";
            }
            if (is(f, "ParenthesisConst")) {
                return ocl(operand(f, "ParenthesisConst"));
            }
            if (is(f, "BinaryConst")) {
                List<EObject> ops = operands(f, "BinaryConst");
                String a = ocl(ops.get(0));
                String b = ocl(ops.get(1));
                return switch (logicalOperator(f)) {
                case "And" -> "(" + a + " and " + b + ")";
                case "LogicalOr" -> "(" + a + " or " + b + ")";
                case "Implication" -> "(" + a + " implies " + b + ")";
                case "Equivalence" -> "((" + a + " implies " + b + ") and (" + b + " implies " + a + "))";
                default -> throw new UnsupportedConstraintException("unknown logical operator in " + uvlText(f));
                };
            }
            if (is(f, "Predicate")) {
                valueParts.add(uvlText(f));
                List<String> names = new ArrayList<>(new LinkedHashSet<>(termFeatures(f)));
                if (names.isEmpty()) {
                    warnings.add("the predicate " + uvlText(f) + " refers to no feature and is not checked");
                    return "true";
                }
                List<String> parts = names.stream().map(this::selectedName).toList();
                return parts.size() == 1 ? parts.get(0) : "(" + String.join(" and ", parts) + ")";
            }
            throw new UnsupportedConstraintException("unsupported formula class " + f.eClass().getName());
        }

        String selected(EObject feature) {
            String name = featureName(feature);
            features.add(name);
            if (feature.eContainer() == null) {
                warnings.add("the constraint refers to the feature " + name + ", which is no longer part of the feature tree");
            }
            return selectedName(name);
        }

        String selectedName(String name) {
            features.add(name);
            return "self.feature.exists(f | f.name == \"" + escapeString(name) + "\" and f.isSelected)";
        }

        /** Features that the terms of a predicate refer to (presence part). */
        List<String> termFeatures(EObject term) {
            List<String> out = new ArrayList<>();
            if (is(term, "TermReference")) {
                out.add(featureName(referencedFeature(term, "TermReference")));
            } else if (is(term, "Function")) {
                Object feature = getOptional(term, MM.FUNCTION_ARGUMENT);
                if (feature instanceof EObject fe) {
                    out.add(featureName(fe));
                }
            } else {
                for (String name : List.of(MM.BINARY_OPERANDS, MM.PARENTHESIS_TERM)) {
                    Object v = getOptional(term, name);
                    for (EObject child : asObjects(v)) {
                        out.addAll(termFeatures(child));
                    }
                }
            }
            features.addAll(out);
            return out;
        }
    }

    // ------------------------------------------------------------------ rendering in UVL syntax

    private static final int IFF = 1;
    private static final int IMP = 2;
    private static final int OR = 3;
    private static final int AND = 4;
    private static final int NOT = 5;
    private static final int CMP = 6;
    private static final int ARITH = 7;

    private static String text(EObject f, int parent) {
        if (is(f, "Reference")) {
            return featureName(referencedFeature(f, "Reference"));
        }
        if (is(f, "Negation")) {
            return "!" + text(operand(f, "Negation"), NOT);
        }
        if (is(f, "ParenthesisConst")) {
            return "(" + text(operand(f, "ParenthesisConst"), 0) + ")";
        }
        if (is(f, "BinaryConst")) {
            List<EObject> ops = operands(f, "BinaryConst");
            String op = logicalOperator(f);
            int prec = switch (op) {
            case "Equivalence" -> IFF;
            case "Implication" -> IMP;
            case "LogicalOr" -> OR;
            default -> AND;
            };
            String symbol = switch (op) {
            case "Equivalence" -> "<=>";
            case "Implication" -> "=>";
            case "LogicalOr" -> "|";
            default -> "&";
            };
            // implication is right-associative: (A => B) => C needs parentheses on the left
            String s = text(ops.get(0), prec + (prec == IMP ? 1 : 0)) + " " + symbol + " " + text(ops.get(1), prec);
            return prec < parent || (prec == IMP && parent == IMP + 1) ? "(" + s + ")" : s;
        }
        if (is(f, "Predicate")) {
            List<EObject> ops = operands(f, "Predicate");
            return term(ops.get(0)) + " " + comparison(f) + " " + term(ops.get(1));
        }
        throw new UnsupportedConstraintException("unsupported formula class " + f.eClass().getName());
    }

    private static String term(EObject t) {
        if (is(t, "TermReference")) {
            return featureName(referencedFeature(t, "TermReference"));
        }
        if (is(t, "Constant")) {
            Object v = get(t, MM.CONSTANT_VALUE);
            if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()) && !Double.isInfinite(n.doubleValue())) {
                return Long.toString(n.longValue());
            }
            return String.valueOf(v);
        }
        if (is(t, "ParenthesisExpression")) {
            return "(" + term((EObject) get(t, MM.PARENTHESIS_TERM)) + ")";
        }
        if (is(t, "BinaryExpression")) {
            List<EObject> ops = operands(t, "BinaryExpression");
            Object has = get(t, MM.BINARY_OPERATOR);
            String op = has instanceof EObject o ? switch (o.eClass().getName()) {
            case "Add" -> "+";
            case "Subtract" -> "-";
            case "Multiply" -> "*";
            case "Division" -> "/";
            default -> throw new UnsupportedConstraintException("unknown term operator " + o.eClass().getName());
            } : "?";
            return term(ops.get(0)) + " " + op + " " + term(ops.get(1));
        }
        if (is(t, "Function")) {
            String fn = switch (t.eClass().getName()) {
            case "Sum" -> "sum";
            case "Average" -> "avg";
            case "Length" -> "len";
            default -> t.eClass().getName().toLowerCase();
            };
            Object arg = getOptional(t, MM.FUNCTION_ARGUMENT);
            return fn + "(" + (arg instanceof EObject a ? featureName(a) : "") + ")";
        }
        throw new UnsupportedConstraintException("unsupported term class " + t.eClass().getName());
    }

    private static String comparison(EObject predicate) {
        Object has = get(predicate, MM.BINARY_OPERATOR);
        if (!(has instanceof EObject o)) {
            throw new UnsupportedConstraintException("Predicate without operator (Predicate.has)");
        }
        return switch (o.eClass().getName()) {
        case "Equals" -> "==";
        case "Unequals" -> "!=";
        case "Greather" -> ">";
        case "Lesser" -> "<";
        case "GreatherEquals" -> ">=";
        case "LesserEquals" -> "<=";
        default -> throw new UnsupportedConstraintException("unknown comparison operator " + o.eClass().getName());
        };
    }

    // ------------------------------------------------------------------ reflective access to the UVL model

    private static List<EObject> constraintsOf(EObject uvlModel) {
        Object constraints = get(uvlModel, MM.UVL_MODEL_CONSTRAINTS);
        if (constraints == null) {
            return List.of();
        }
        return asObjects(get((EObject) constraints, MM.CONSTRAINTS_CONSTRAINT));
    }

    private static EObject referencedFeature(EObject reference, String className) {
        Object feature = get(reference, MM.REFERENCE_FEATURE, className + "." + MM.REFERENCE_FEATURE + " : Feature");
        if (!(feature instanceof EObject f)) {
            throw new UnsupportedConstraintException(className + " does not refer to a feature");
        }
        return f;
    }

    private static EObject operand(EObject formula, String className) {
        Object op = get(formula, MM.UNARY_OPERAND, className + "." + MM.UNARY_OPERAND + " : Formula (containment)");
        if (!(op instanceof EObject o)) {
            throw new UnsupportedConstraintException(className + " has no operand");
        }
        return o;
    }

    private static List<EObject> operands(EObject formula, String className) {
        List<EObject> ops = asObjects(get(formula, MM.BINARY_OPERANDS, className + "." + MM.BINARY_OPERANDS + " (2 operands)"));
        if (ops.size() != 2) {
            throw new UnsupportedConstraintException(className + " needs two operands but has " + ops.size());
        }
        return ops;
    }

    private static String logicalOperator(EObject binaryConst) {
        Object has = get(binaryConst, MM.BINARY_OPERATOR);
        if (!(has instanceof EObject o)) {
            throw new UnsupportedConstraintException("BinaryConst without operator (BinaryConst.has)");
        }
        for (String name : List.of("And", "LogicalOr", "Implication", "Equivalence")) {
            if (is(o, name)) {
                return name;
            }
        }
        return o.eClass().getName();
    }

    private static String featureName(EObject feature) {
        Object name = get(feature, MM.FEATURE_NAME);
        if (name == null) {
            throw new UnsupportedConstraintException("a feature in a constraint has no name");
        }
        return name.toString();
    }

    /** true if the object is an instance of the class with this name or of one of its subclasses. */
    private static boolean is(EObject o, String className) {
        EClass c = o.eClass();
        if (className.equals(c.getName())) {
            return true;
        }
        for (EClass s : c.getEAllSuperTypes()) {
            if (className.equals(s.getName())) {
                return true;
            }
        }
        return false;
    }

    private static Object get(EObject o, String feature) {
        return get(o, feature, o.eClass().getName() + "." + feature);
    }

    /** Value of a structural feature; throws with a hint if the metamodel does not have the feature. */
    private static Object get(EObject o, String feature, String required) {
        EStructuralFeature f = o.eClass().getEStructuralFeature(feature);
        if (f == null) {
            throw new UnsupportedConstraintException("The UVL metamodel lacks " + required + " (needed to translate "
                    + o.eClass().getName() + " to VitruvOCL)");
        }
        return o.eGet(f);
    }

    private static Object getOptional(EObject o, String feature) {
        EStructuralFeature f = o.eClass().getEStructuralFeature(feature);
        return f == null ? null : o.eGet(f);
    }

    private static List<EObject> asObjects(Object value) {
        if (value instanceof EObject e) {
            return List.of(e);
        }
        if (value instanceof Collection<?> c) {
            List<EObject> out = new ArrayList<>();
            for (Object x : c) {
                if (x instanceof EObject e) {
                    out.add(e);
                }
            }
            return out;
        }
        return List.of();
    }

    // ------------------------------------------------------------------ text helpers

    private static String escapeString(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** Message text: no double quotes and no braces (OCL# interpolates {...} in messages). */
    private static String escapeMessage(String s) {
        return s.replace("\"", "'").replace("{", "(").replace("}", ")");
    }

    /** Breaks a long expression after {@code implies}, {@code and}, {@code or} at nesting depth 1 (as oclgen.py). */
    static String wrap(String expr, int width, String indent) {
        if (expr.length() + indent.length() <= width) {
            return indent + expr;
        }
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        for (String t : expr.split(" ")) {
            if (cur.length() > 0) {
                cur.append(' ');
            }
            cur.append(t);
            depth += count(t, '(') - count(t, ')');
            if ((t.equals("implies") || t.equals("and") || t.equals("or")) && depth <= 1 && cur.length() > 40) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) {
            lines.add(cur.toString());
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(indent).append(i == 0 ? "" : "    ").append(lines.get(i));
        }
        return sb.toString();
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }
}
