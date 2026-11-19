package tools.vitruv.methodologisttemplate.consistency.karaceing;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;

import tools.vitruv.methodologisttemplate.model.cad.Assembly;
import tools.vitruv.methodologisttemplate.model.cad.BooleanOperation;
import tools.vitruv.methodologisttemplate.model.cad.BooleanType;
import tools.vitruv.methodologisttemplate.model.cad.Box;
import tools.vitruv.methodologisttemplate.model.cad.Cone;
import tools.vitruv.methodologisttemplate.model.cad.Cylinder;
import tools.vitruv.methodologisttemplate.model.cad.DocumentObject;
import tools.vitruv.methodologisttemplate.model.cad.Solid;
import tools.vitruv.methodologisttemplate.model.cad.Sphere;

/**
 * The few helpers the overlap reactions ({@code karaceing/overlap/Overlap*To*.reactions}) cannot express in the
 * Reactions language itself: the owner role of a model, the geometry computations of the CAD model (mass, heat
 * capacity, radius, venting) and the material table. Everything else (which elements correspond, what is created,
 * updated, deleted or notified) is written in the reactions. Use as static extension methods
 * ({@code import static extension ...OverlapUtil.*}).
 */
public final class OverlapUtil {

    /** density kg/m3, specific heat capacity J/(kg K), thermal conductivity W/(m K); same table as initstate.py. */
    private static final Map<String, double[]> MATERIALS = Map.of(
            "Steel", new double[] { 7850, 460, 45 },
            "Aluminium", new double[] { 2700, 900, 205 },
            "CFRP", new double[] { 1600, 1000, 5 },
            "Titanium", new double[] { 4500, 520, 7 },
            "StainlessSteel", new double[] { 8000, 500, 16 });

    /** Model file -> stakeholder role that owns it. */
    private static final Map<String, String> ROLES = Map.ofEntries(
            Map.entry("des.cad", "Design Engineer"),
            Map.entry("crash.cad", "Crash Structure Engineer"),
            Map.entry("kin.cad", "Kinematics Engineer"),
            Map.entry("aero.cad", "Aerodynamics Engineer"),
            Map.entry("thermo.thermal", "Thermodynamics Engineer"),
            Map.entry("elec.electrical", "Electrical Engineer"),
            Map.entry("sim.simulink", "Simulation Engineer"),
            Map.entry("val.testbench", "Validation Engineer"),
            Map.entry("karaceing.bom", "Procurement Manager"),
            Map.entry("des.brakesystem", "Project Manager"),
            Map.entry("prj.requirements", "Project Manager"));

    private OverlapUtil() {
    }

    // ------------------------------------------------------------------ models and roles

    /** File name of the model the element belongs to (e.g. des.cad), or "" for an element outside a model. */
    public static String file(EObject element) {
        EObject root = element == null ? null : EcoreUtil.getRootContainer(element);
        Resource resource = root == null ? null : root.eResource();
        return resource == null || resource.getURI() == null ? "" : resource.getURI().lastSegment();
    }

    /** The stakeholder role that owns the model of the element. */
    public static String role(EObject element) {
        return ROLES.getOrDefault(file(element), "Product Line Engineer");
    }

    /** Id prefix of BOM items for parts of the element's model: DES-, CRASH-, ELEC- ... */
    public static String itemPrefix(EObject element) {
        String file = file(element);
        return file.isEmpty() ? "" : file.substring(0, file.indexOf('.')).toUpperCase() + "-";
    }

    /** Name of an element for messages: its name, id or instance name (BOM items and brake components have ids). */
    public static String displayName(EObject element) {
        if (element == null) {
            return "-";
        }
        for (String attribute : List.of("name", "id", "instanceName")) {
            var feature = element.eClass().getEStructuralFeature(attribute);
            if (feature != null && element.eGet(feature) != null) {
                return String.valueOf(element.eGet(feature));
            }
        }
        return element.eClass().getName();
    }

    /** true if the element is (still) part of a model. */
    public static boolean isAlive(EObject element) {
        return element != null && EcoreUtil.getRootContainer(element).eResource() != null;
    }

    // ------------------------------------------------------------------ CAD geometry (same rules as initstate.py)

    /**
     * A physical part of a CAD model: an assembly or a visible solid that is not a boolean operation and not consumed
     * by a boolean operation next to it. Sketches, construction geometry (invisible solids) and the tools / bases of
     * boolean operations are not parts.
     */
    public static boolean isPart(DocumentObject element) {
        if (element instanceof Assembly) {
            return true;
        }
        return element instanceof Solid && !(element instanceof BooleanOperation) && element.isVisible() && !isConsumed(element);
    }

    /** A visible element that changes the geometry of its assembly: a part or a boolean operation (e.g. a cut). */
    public static boolean isGeometry(DocumentObject element) {
        return isPart(element) || element instanceof BooleanOperation && element.isVisible();
    }

    private static boolean isConsumed(DocumentObject element) {
        return element.eContainer() instanceof Assembly assembly && consumed(assembly).contains(element);
    }

    private static Set<DocumentObject> consumed(Assembly assembly) {
        Set<DocumentObject> out = new HashSet<>();
        for (DocumentObject child : assembly.getChildren()) {
            if (child instanceof BooleanOperation operation) {
                if (operation.getBase() != null) {
                    out.add(operation.getBase());
                }
                out.addAll(operation.getTools());
            }
        }
        return out;
    }

    /** The parts of an assembly that carry mass: children without construction geometry and consumed solids. */
    private static List<DocumentObject> massParts(Assembly assembly, DocumentObject excluded) {
        Set<DocumentObject> consumed = new HashSet<>();
        for (DocumentObject child : assembly.getChildren()) {
            if (child instanceof BooleanOperation operation && child != excluded) {
                if (operation.getBase() != null) {
                    consumed.add(operation.getBase());
                }
                consumed.addAll(operation.getTools());
            }
        }
        List<DocumentObject> out = new ArrayList<>();
        for (DocumentObject child : assembly.getChildren()) {
            if (child != excluded && child.isVisible() && !consumed.contains(child)) {
                out.add(child);
            }
        }
        return out;
    }

    private static double volume(DocumentObject o) {
        if (o instanceof Box b) {
            return b.getLength() * b.getWidth() * b.getHeight();
        }
        if (o instanceof Cylinder c) {
            return Math.PI * c.getRadius() * c.getRadius() * c.getHeight();
        }
        if (o instanceof Sphere s) {
            return 4.0 / 3 * Math.PI * Math.pow(s.getRadius(), 3);
        }
        if (o instanceof Cone c) {
            double r1 = c.getRadius1();
            double r2 = c.getRadius2();
            return Math.PI * c.getHeight() * (r1 * r1 + r1 * r2 + r2 * r2) / 3;
        }
        if (o instanceof BooleanOperation op) {
            double base = op.getBase() == null ? 0 : volume(op.getBase());
            double tools = op.getTools().stream().mapToDouble(OverlapUtil::volume).sum();
            if (op.getOperation() == BooleanType.CUT) {
                return Math.max(base - tools, 0);
            }
            if (op.getOperation() == BooleanType.COMMON) {
                return op.getTools().stream().mapToDouble(OverlapUtil::volume).reduce(base, Math::min);
            }
            return base + tools;
        }
        return 0;
    }

    private static Solid materialCarrier(DocumentObject o) {
        if (o instanceof BooleanOperation op) {
            return op.getBase() == null ? null : materialCarrier(op.getBase());
        }
        return o instanceof Solid s ? s : null;
    }

    /** Name of the material of a solid (of the base of a boolean operation), or null. */
    public static String materialName(DocumentObject o) {
        Solid s = materialCarrier(o);
        return s == null || s.getMaterial() == null ? null : s.getMaterial().getName();
    }

    private static double density(DocumentObject o) {
        Solid s = materialCarrier(o);
        return s == null || s.getMaterial() == null ? 0 : s.getMaterial().getDensity();
    }

    /** Mass in kg: volume x density of a solid, the sum of the parts of an assembly. */
    public static double mass(DocumentObject o) {
        if (o instanceof Assembly a) {
            return massParts(a, null).stream().mapToDouble(OverlapUtil::mass).sum();
        }
        return o instanceof Solid ? volume(o) * density(o) : 0;
    }

    /** Mass the part adds to its assembly (negative for a cut): mass of the assembly with and without the part. */
    public static double addedMass(Assembly assembly, DocumentObject part) {
        double without = massParts(assembly, part).stream().mapToDouble(OverlapUtil::mass).sum();
        return mass(assembly) - without;
    }

    /** Heat capacity in J/K: sum of mass x specific heat capacity of the parts. */
    public static double heatCapacity(DocumentObject o) {
        if (o instanceof Assembly a) {
            return massParts(a, null).stream().mapToDouble(OverlapUtil::heatCapacity).sum();
        }
        return o instanceof Solid ? volume(o) * density(o) * specificHeat(materialName(o)) : 0;
    }

    /** Largest radius of the cylinders of the element (the disc radius for the inertia 1/2 m r^2). */
    public static double outerRadius(DocumentObject o) {
        double r = 0;
        for (DocumentObject s : solids(o)) {
            Solid base = materialCarrier(s);
            if (base instanceof Cylinder c) {
                r = Math.max(r, c.getRadius());
            }
        }
        return r;
    }

    /** The mass-carrying solids of an element (the element itself, or the solids below an assembly). */
    public static List<DocumentObject> solids(DocumentObject o) {
        List<DocumentObject> out = new ArrayList<>();
        if (o instanceof Assembly a) {
            for (DocumentObject part : massParts(a, null)) {
                out.addAll(solids(part));
            }
        } else if (o instanceof Solid) {
            out.add(o);
        }
        return out;
    }

    /** The distinct material names of the solids of an element. */
    public static List<String> materials(DocumentObject o) {
        List<String> out = new ArrayList<>();
        for (DocumentObject s : solids(o)) {
            String m = materialName(s);
            if (m != null && !out.contains(m)) {
                out.add(m);
            }
        }
        return out;
    }

    /** A disc with ventilation holes: the element (or a part below it) is a Cut boolean operation. */
    public static boolean isVented(DocumentObject o) {
        if (o instanceof BooleanOperation op && op.getOperation() == BooleanType.CUT) {
            return true;
        }
        return o instanceof Assembly a && a.getChildren().stream().anyMatch(OverlapUtil::isVented);
    }

    /**
     * Housing of a caliper assembly by the naming convention of the CAD model: two or more parts named *Half ->
     * "two-piece", a part named *Body -> "monobloc", otherwise null.
     */
    public static String housing(DocumentObject o) {
        if (!(o instanceof Assembly a)) {
            return null;
        }
        long halves = a.getChildren().stream().filter(c -> c.getName() != null && c.getName().contains("Half")).count();
        if (halves >= 2) {
            return "two-piece";
        }
        return a.getChildren().stream().anyMatch(c -> c.getName() != null && c.getName().endsWith("Body")) ? "monobloc" : null;
    }

    // ------------------------------------------------------------------ material table

    public static double specificHeat(String material) {
        double[] data = material == null ? null : MATERIALS.get(material);
        return data == null ? 0 : data[1];
    }

    public static double conductivity(String material) {
        double[] data = material == null ? null : MATERIALS.get(material);
        return data == null ? 0 : data[2];
    }

    public static double densityOf(String material) {
        double[] data = material == null ? null : MATERIALS.get(material);
        return data == null ? 0 : data[0];
    }

    public static boolean isKnownMaterial(String material) {
        return material != null && MATERIALS.containsKey(material);
    }

    // ------------------------------------------------------------------ numbers

    /** Five significant digits, without trailing zeros (as in the initial state). */
    public static String fmt(double value) {
        if (value == 0) {
            return "0";
        }
        return new BigDecimal(value).round(new MathContext(5)).stripTrailingZeros().toPlainString();
    }

    /** Value rounded to the given number of decimals. */
    public static double round(double value, int decimals) {
        return BigDecimal.valueOf(value).setScale(decimals, java.math.RoundingMode.HALF_UP).doubleValue();
    }
}
