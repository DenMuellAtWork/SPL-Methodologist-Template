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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The constraint store of one VSUM: copies of the VitruvOCL files of the feature model ({@code feature_tree.ocl},
 * {@code feature_constraints.ocl}) in the storage folder of the VSUM ({@code <storage>/constraints}). The cross-tree
 * constraints cannot be stored in the UVL model (see KARACEING.md), so this file is where scenarios 2 and 5 add and
 * remove constraints; {@link FeatureModelConstraints#check} evaluates the store.
 *
 * <p>New constraints are given in the constraint syntax of the role models ({@code prj.Hydrogen => des.SidePodMounting},
 * {@code !}, {@code &}, {@code |}, {@code =>}, {@code <=>}, parentheses, {@code X == 200}) and translated like
 * {@code karaceing-generator/oclgen.py} does: a feature reference means "the feature is selected in the configuration";
 * of a value comparison of a typed feature only the presence part is checked (configurations store no values).
 */
public final class ConstraintStore {

    /** One change of the store (for the snapshot / explorer). */
    public record Change(String op, String id, String source, String constraint, String ocl, List<String> features, List<String> valueParts) {
    }

    private final Path folder;
    private final List<Change> changes = new ArrayList<>();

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

    public List<Path> files() {
        return FeatureModelConstraints.FILES.stream().map(f -> folder.resolve(f.getFileName())).toList();
    }

    public List<Change> changes() {
        return List.copyOf(changes);
    }

    private Path crossTree() {
        return folder.resolve(FeatureModelConstraints.FEATURE_CONSTRAINTS.getFileName());
    }

    /** Adds a cross-tree constraint (constraint syntax of the role models) as invariant {@code id}; returns its OCL#. */
    public String add(String id, String source, String constraint) {
        Translation t = translate(constraint);
        StringBuilder block = new StringBuilder();
        block.append("-- ").append(id).append(" (").append(source).append("): ").append(constraint).append('\n');
        if (!t.valueParts.isEmpty()) {
            block.append("-- Value comparison not checkable on configurations (no values): ").append(String.join("; ", t.valueParts))
                    .append(". Only the presence part is checked.\n");
        }
        String ocl = "context configurationPackage::Configuration inv " + id + ":\n"
                + "    @severity CRITICAL\n"
                + "    @message \"Configuration {self.name} violates " + id + ": " + unqualified(constraint) + (t.valueParts.isEmpty() ? "" : " (presence part)") + "\"\n"
                + "    " + t.ocl + "\n";
        block.append(ocl);
        String content = read(crossTree());
        int footer = content.indexOf("-- -----");
        content = footer < 0 ? content + "\n" + block + "\n" : content.substring(0, footer) + block + "\n" + content.substring(footer);
        write(crossTree(), content);
        changes.add(new Change("added", id, source, constraint, ocl.strip(), List.copyOf(t.features), List.copyOf(t.valueParts)));
        return ocl;
    }

    /** Removes the invariant {@code id} (with its comment lines) from the store; returns the removed block. */
    public String remove(String id) {
        String content = read(crossTree());
        Matcher m = Pattern.compile("(?m)^-- " + Pattern.quote(id) + " \\(([^)]*)\\): (.*)\\n(?:--.*\\n)*context [^\\n]* inv " + Pattern.quote(id)
                + ":\\n(?:[^\\n]+\\n)*\\n?").matcher(content);
        if (!m.find()) {
            throw new AssertionError("constraint " + id + " is not in the store");
        }
        String block = m.group();
        String constraint = m.group(2);
        content = content.substring(0, m.start()) + content.substring(m.end());
        content = content.replaceAll("(?m)^--   " + Pattern.quote(id) + ": .*\\n", "");     // value-comparison footer
        write(crossTree(), content);
        Translation t = translate(constraint);
        String ocl = block.substring(block.indexOf("context ")).strip();
        changes.add(new Change("removed", id, m.group(1), constraint, ocl, List.copyOf(t.features), List.copyOf(t.valueParts)));
        return block;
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
