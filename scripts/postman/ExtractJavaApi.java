import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/** Parses source without starting Spring, loading application classes or accessing the database. */
public class ExtractJavaApi {
    static Object expression(ExpressionTree tree) {
        if (tree instanceof LiteralTree literal) return literal.getValue();
        if (tree instanceof NewArrayTree array && array.getInitializers() != null)
            return array.getInitializers().stream().map(ExtractJavaApi::expression).toList();
        if (tree instanceof BinaryTree binary && tree.getKind() == Tree.Kind.PLUS) {
            Object left = expression(binary.getLeftOperand()), right = expression(binary.getRightOperand());
            if (left instanceof String && right instanceof String) return left.toString() + right;
        }
        return Map.of("expression", tree.toString());
    }
    static List<Object> annotations(ModifiersTree modifiers) {
        List<Object> result = new ArrayList<>();
        for (AnnotationTree annotation : modifiers.getAnnotations()) {
            Map<String,Object> args = new LinkedHashMap<>();
            for (ExpressionTree arg : annotation.getArguments()) {
                if (arg instanceof AssignmentTree assign) args.put(assign.getVariable().toString(), expression(assign.getExpression()));
                else args.put("value", expression(arg));
            }
            Map<String,Object> entry = new LinkedHashMap<>();
            entry.put("name", annotation.getAnnotationType().toString());
            entry.put("args", args);
            result.add(entry);
        }
        return result;
    }
    static Object variable(VariableTree variable) {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("name", variable.getName().toString());
        result.put("type", variable.getType().toString());
        result.put("annotations", annotations(variable.getModifiers()));
        result.put("modifiers", variable.getModifiers().getFlags().toString());
        if (variable.getInitializer() != null) result.put("initializer", expression(variable.getInitializer()));
        return result;
    }
    static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Map<?,?> map) return map.entrySet().stream().map(e -> json(e.getKey().toString()) + ":" + json(e.getValue())).collect(Collectors.joining(",", "{", "}"));
        if (value instanceof Collection<?> list) return list.stream().map(ExtractJavaApi::json).collect(Collectors.joining(",", "[", "]"));
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toString().toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(String.format("\\u%04x", (int)c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        List<Path> sources;
        try (var files = Files.walk(root)) {
            sources = files.filter(p -> p.toString().endsWith(".java") && p.toString().contains("/src/main/java/") && !p.toString().contains("/target/"))
                    .sorted().toList();
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask)compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null, manager.getJavaFileObjectsFromPaths(sources));
            Trees trees = Trees.instance(task);
            List<Object> classes = new ArrayList<>();
            for (CompilationUnitTree unit : task.parse()) {
                String source = root.relativize(Path.of(unit.getSourceFile().toUri())).toString();
                new TreeScanner<Void,String>() {
                    @Override public Void visitClass(ClassTree type, String parent) {
                        String simple = type.getSimpleName().toString();
                        if (simple.isEmpty()) return null;
                        String name = parent == null ? simple : parent + "." + simple;
                        Map<String,Object> item = new LinkedHashMap<>();
                        item.put("name", name); item.put("package", String.valueOf(unit.getPackageName()));
                        item.put("source", source); item.put("kind", type.getKind().toString());
                        item.put("imports", unit.getImports().stream().map(Object::toString).toList());
                        item.put("annotations", annotations(type.getModifiers()));
                        item.put("modifiers", type.getModifiers().getFlags().toString());
                        item.put("extends", type.getExtendsClause() == null ? "" : type.getExtendsClause().toString());
                        item.put("implements", type.getImplementsClause().stream().map(Object::toString).toList());
                        List<Object> methods = new ArrayList<>(), fields = new ArrayList<>();
                        for (Tree member : type.getMembers()) {
                            if (member instanceof VariableTree field) fields.add(variable(field));
                            if (member instanceof MethodTree method && method.getReturnType() != null) {
                                Map<String,Object> m = new LinkedHashMap<>();
                                m.put("name", method.getName().toString()); m.put("returnType", method.getReturnType().toString());
                                m.put("annotations", annotations(method.getModifiers()));
                                m.put("parameters", method.getParameters().stream().map(ExtractJavaApi::variable).toList());
                                m.put("line", unit.getLineMap().getLineNumber(trees.getSourcePositions().getStartPosition(unit, method)));
                                String doc = trees.getDocComment(TreePath.getPath(unit, method));
                                m.put("doc", doc == null ? "" : doc);
                                methods.add(m);
                            }
                        }
                        item.put("methods", methods); item.put("fields", fields); classes.add(item);
                        for (Tree member : type.getMembers()) if (member instanceof ClassTree nested) visitClass(nested, name);
                        return null;
                    }
                }.scan(unit, null);
            }
            List<String> errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).map(Object::toString).toList();
            if (!errors.isEmpty()) throw new IllegalStateException(String.join("\n", errors));
            Files.writeString(Path.of(args[1]), json(Map.of("sourceFiles", sources.size(), "classes", classes)) + "\n");
            System.out.println("Parsed " + sources.size() + " Java sources; " + classes.size() + " named types.");
        }
    }
}
