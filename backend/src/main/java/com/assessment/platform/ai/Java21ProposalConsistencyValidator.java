package com.assessment.platform.ai;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Validates AI-generated Java 21 single-file {@code Main.java} proposals via in-memory
 * {@code javac} compilation ({@code -proc:none}) and AST constructor/method signature inspection
 * without loading classes or executing any code inside Spring Boot.
 */
public final class Java21ProposalConsistencyValidator {

    private static final Pattern FENCED_CODE_BLOCK = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern TYPED_METHOD_SPEC = Pattern.compile(
            "(?<![A-Za-z0-9_.])(void|boolean|byte|short|char|int|long|float|double|String|"
                    + "(?:List|ArrayList|Set|Map)<[^>()\\r\\n]{1,40}>)"
                    + "\\s+([a-z][A-Za-z0-9_]*)\\s*\\(([^()\\r\\n]{0,160})\\)");
    private static final Set<String> JAVA_TYPE_KEYWORDS = Set.of(
            "boolean", "byte", "short", "char", "int", "long", "float", "double", "void",
            "String", "Object", "Integer", "Double", "Long", "Boolean", "Character",
            "List", "ArrayList", "Set", "HashSet", "Map", "HashMap");

    private Java21ProposalConsistencyValidator() {
    }

    public static void validateStarterCodeCompiles(String starterCode) {
        JavaCompiler compiler = requireCompiler();
        CompilationAnalysis starter = compileInMemory(compiler, starterCode, "starterCode");
        verifyMainEntry(starter, "starterCode");
    }

    public static void validateCodingAssessmentConsistency(
            String promptMarkdown,
            String starterCode,
            String referenceSolutionCode) {
        JavaCompiler compiler = requireCompiler();
        CompilationAnalysis starter = compileInMemory(compiler, starterCode, "starterCode");
        verifyMainEntry(starter, "starterCode");

        CompilationAnalysis reference = compileInMemory(compiler, referenceSolutionCode, "referenceSolutionCode");
        verifyMainEntry(reference, "referenceSolutionCode");

        validateSharedHelperClasses(starter, reference);
        validatePromptSignatures(promptMarkdown, starter, reference);
    }

    private static JavaCompiler requireCompiler() {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw invalid("Java 21 system compiler is unavailable for proposal validation.");
        }
        return compiler;
    }

    private static CompilationAnalysis compileInMemory(
            JavaCompiler compiler,
            String sourceCode,
            String fieldLabel) {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        JavaFileObject sourceObj = new InMemoryJavaSource("Main.java", sourceCode);

        try (StandardJavaFileManager stdManager = compiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8);
             JavaFileManager memManager = new InMemoryClassFileManager(stdManager)) {

            JavacTask task = (JavacTask) compiler.getTask(
                    null,
                    memManager,
                    diagnostics,
                    List.of("--release", "21", "-proc:none", "-Xlint:none"),
                    null,
                    List.of(sourceObj));

            Iterable<? extends CompilationUnitTree> astUnits = task.parse();
            task.analyze();

            List<String> errors = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> diag : diagnostics.getDiagnostics()) {
                if (diag.getKind() == Diagnostic.Kind.ERROR) {
                    long line = diag.getLineNumber();
                    String loc = line > 0 ? "line " + line + ": " : "";
                    errors.add(loc + diag.getMessage(Locale.ROOT));
                    if (errors.size() >= 3) {
                        break;
                    }
                }
            }
            if (!errors.isEmpty()) {
                throw invalid("Java 21 compilation failed in " + fieldLabel + ": " + String.join(" | ", errors));
            }

            Map<String, ClassApi> classes = new LinkedHashMap<>();
            for (CompilationUnitTree unit : astUnits) {
                for (Tree typeDecl : unit.getTypeDecls()) {
                    collectClassApis(typeDecl, classes);
                }
            }
            return new CompilationAnalysis(classes);
        } catch (IOException ex) {
            throw new IllegalStateException("In-memory Java compiler I/O failure", ex);
        }
    }

    private static void collectClassApis(Tree tree, Map<String, ClassApi> out) {
        if (!(tree instanceof ClassTree classTree)) {
            return;
        }
        String className = classTree.getSimpleName().toString();
        if (className.isBlank()) {
            return;
        }
        Set<SignatureKey> constructors = new LinkedHashSet<>();
        Set<SignatureKey> methods = new LinkedHashSet<>();
        Set<Modifier> classMods = classTree.getModifiers().getFlags();

        for (Tree member : classTree.getMembers()) {
            if (member instanceof MethodTree methodTree) {
                Set<Modifier> mods = methodTree.getModifiers().getFlags();
                List<String> paramTypes = new ArrayList<>();
                for (VariableTree param : methodTree.getParameters()) {
                    paramTypes.add(normalizeAstType(param.getType() != null ? param.getType().toString() : ""));
                }
                if (methodTree.getReturnType() == null) {
                    constructors.add(new SignatureKey(
                            className,
                            "<init>",
                            "",
                            paramTypes,
                            mods.contains(Modifier.PRIVATE)));
                } else {
                    String retType = normalizeAstType(methodTree.getReturnType().toString());
                    methods.add(new SignatureKey(
                            className,
                            methodTree.getName().toString(),
                            retType,
                            paramTypes,
                            mods.contains(Modifier.PRIVATE)));
                }
            } else if (member instanceof ClassTree nested) {
                collectClassApis(nested, out);
            }
        }
        out.put(className, new ClassApi(className, classMods.contains(Modifier.ABSTRACT), constructors, methods));
    }

    private static void verifyMainEntry(CompilationAnalysis analysis, String fieldLabel) {
        ClassApi mainClass = analysis.classes().get("Main");
        if (mainClass == null) {
            throw invalid("Java 21 " + fieldLabel + " must declare public class Main.");
        }
        boolean hasMain = mainClass.methods().stream().anyMatch(m ->
                "main".equals(m.name())
                        && "void".equals(m.returnType())
                        && m.paramTypes().size() == 1
                        && ("String[]".equals(m.paramTypes().get(0)) || "String...".equals(m.paramTypes().get(0))));
        if (!hasMain) {
            throw invalid("Java 21 Main.java " + fieldLabel + " must contain public static void main(String[] args).");
        }
    }

    private static void validateSharedHelperClasses(
            CompilationAnalysis starter,
            CompilationAnalysis reference) {
        for (Map.Entry<String, ClassApi> entry : starter.classes().entrySet()) {
            String className = entry.getKey();
            if ("Main".equals(className)) {
                continue;
            }
            ClassApi starterClass = entry.getValue();
            ClassApi refClass = reference.classes().get(className);
            if (refClass == null) {
                throw invalid("Coding starterCode declares helper class '" + className
                        + "' that is missing from referenceSolutionCode.");
            }
            for (SignatureKey ctor : starterClass.constructors()) {
                if (!ctor.isPrivate() && !refClass.hasConstructorParams(ctor.paramTypes())) {
                    throw invalid("Constructor mismatch on class '" + className + "': starterCode declares "
                            + ctor.formatDisplay() + " which is missing in referenceSolutionCode.");
                }
            }
            for (SignatureKey method : starterClass.methods()) {
                if (!method.isPrivate() && !refClass.hasMethod(method.name(), method.returnType(), method.paramTypes())) {
                    throw invalid("Method mismatch on class '" + className + "': starterCode declares "
                            + method.formatDisplay() + " which is missing in referenceSolutionCode.");
                }
            }
            for (SignatureKey refCtor : refClass.constructors()) {
                if (!refCtor.isPrivate() && !starterClass.hasConstructorParams(refCtor.paramTypes())) {
                    throw invalid("Starter code helper class '" + className + "' is missing required constructor stub "
                            + refCtor.formatDisplay() + " used by referenceSolutionCode.");
                }
            }
            for (SignatureKey refMethod : refClass.methods()) {
                if (!refMethod.isPrivate()
                        && !starterClass.hasMethod(refMethod.name(), refMethod.returnType(), refMethod.paramTypes())) {
                    throw invalid("Starter code helper class '" + className + "' is missing required method stub "
                            + refMethod.formatDisplay() + " used by referenceSolutionCode.");
                }
            }
        }
    }

    private static void validatePromptSignatures(
            String promptMarkdown,
            CompilationAnalysis starter,
            CompilationAnalysis reference) {
        if (promptMarkdown == null || promptMarkdown.isBlank()) {
            return;
        }
        String proseOnly = FENCED_CODE_BLOCK.matcher(promptMarkdown).replaceAll(" ");

        // 1. Validate explicit constructor specs referencing helper classes declared in referenceSolutionCode
        for (Map.Entry<String, ClassApi> entry : reference.classes().entrySet()) {
            String className = entry.getKey();
            if ("Main".equals(className)) {
                continue;
            }
            Pattern ctorPattern = Pattern.compile("\\b" + Pattern.quote(className) + "\\s*\\(([^()\\r\\n]{0,160})\\)");
            Matcher m = ctorPattern.matcher(proseOnly);
            while (m.find()) {
                List<String> expectedParams = parsePromptParamTypes(m.group(1));
                if (expectedParams == null) {
                    continue;
                }
                ClassApi refClass = entry.getValue();
                if (!refClass.hasConstructorParams(expectedParams)) {
                    throw invalid("Reference solution class '" + className + "' is missing prompt-specified constructor "
                            + className + "(" + String.join(", ", expectedParams) + ").");
                }
                ClassApi starterClass = starter.classes().get(className);
                if (starterClass != null && !starterClass.hasConstructorParams(expectedParams)) {
                    throw invalid("Starter code class '" + className + "' is missing prompt-specified constructor "
                            + className + "(" + String.join(", ", expectedParams) + ").");
                }
            }
        }

        // 2. Validate explicit typed method signatures such as `void updateMarks(int bonus)` or `String getGrade()`
        Matcher methodMatcher = TYPED_METHOD_SPEC.matcher(proseOnly);
        while (methodMatcher.find()) {
            String retType = normalizeAstType(methodMatcher.group(1));
            String methodName = methodMatcher.group(2);
            if ("main".equals(methodName) || "toString".equals(methodName)
                    || "equals".equals(methodName) || "hashCode".equals(methodName)
                    || "compareTo".equals(methodName)) {
                continue;
            }
            List<String> expectedParams = parsePromptParamTypes(methodMatcher.group(3));
            if (expectedParams == null) {
                continue;
            }
            boolean existsInReference = reference.classes().values().stream()
                    .anyMatch(c -> c.hasMethod(methodName, retType, expectedParams));
            if (!existsInReference) {
                throw invalid("Reference solution is missing prompt-specified method signature `"
                        + retType + " " + methodName + "(" + String.join(", ", expectedParams) + ")`.");
            }
            for (ClassApi starterClass : starter.classes().values()) {
                if ("Main".equals(starterClass.name())) {
                    continue;
                }
                ClassApi refCounterpart = reference.classes().get(starterClass.name());
                if (refCounterpart != null
                        && refCounterpart.hasMethod(methodName, retType, expectedParams)
                        && !starterClass.hasMethod(methodName, retType, expectedParams)) {
                    throw invalid("Starter code class '" + starterClass.name()
                            + "' is missing prompt-specified method stub `"
                            + retType + " " + methodName + "(" + String.join(", ", expectedParams) + ")`.");
                }
            }
        }
    }

    private static List<String> parsePromptParamTypes(String rawParamList) {
        String trimmed = rawParamList == null ? "" : rawParamList.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        List<String> parts = splitTopLevelComma(trimmed);
        List<String> types = new ArrayList<>(parts.size());
        for (String part : parts) {
            String token = part.trim();
            if (token.isEmpty()) {
                return null;
            }
            // Strip parameter variable name if declared as "<Type> <varName>"
            int lastSpace = findLastTopLevelSpace(token);
            String candidateType = lastSpace > 0 ? token.substring(0, lastSpace).trim() : token;
            String normalized = normalizeAstType(candidateType);
            if (!looksLikeJavaType(normalized)) {
                return null;
            }
            types.add(normalized);
        }
        return types;
    }

    private static boolean looksLikeJavaType(String normalized) {
        if (normalized.isEmpty()) {
            return false;
        }
        String base = normalized.replace("[]", "");
        int lt = base.indexOf('<');
        if (lt > 0) {
            base = base.substring(0, lt);
        }
        return JAVA_TYPE_KEYWORDS.contains(base) || Character.isUpperCase(base.charAt(0));
    }

    private static List<String> splitTopLevelComma(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '<') {
                depth++;
            } else if (ch == '>' && depth > 0) {
                depth--;
            } else if (ch == ',' && depth == 0) {
                out.add(s.substring(start, i));
                start = i + 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }

    private static int findLastTopLevelSpace(String s) {
        int depth = 0;
        int idx = -1;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '<') {
                depth++;
            } else if (ch == '>' && depth > 0) {
                depth--;
            } else if (Character.isWhitespace(ch) && depth == 0) {
                idx = i;
            }
        }
        return idx;
    }

    private static String normalizeAstType(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replaceAll("\\s+", "")
                .replace("java.lang.", "")
                .replace("java.util.", "");
        if (s.endsWith("...")) {
            s = s.substring(0, s.length() - 3) + "[]";
        }
        return s;
    }

    private static AiProviderException invalid(String message) {
        return new AiProviderException(AiProviderException.ErrorCategory.INVALID_RESPONSE, message);
    }

    private record CompilationAnalysis(Map<String, ClassApi> classes) {
    }

    private record ClassApi(
            String name,
            boolean isAbstract,
            Set<SignatureKey> constructors,
            Set<SignatureKey> methods) {

        boolean hasConstructorParams(List<String> expectedParams) {
            if (constructors.isEmpty() && expectedParams.isEmpty()) {
                return true; // implicit default no-arg constructor
            }
            return constructors.stream().anyMatch(c -> c.paramTypes().equals(expectedParams));
        }

        boolean hasMethod(String name, String returnType, List<String> expectedParams) {
            return methods.stream().anyMatch(m ->
                    m.name().equals(name)
                            && m.returnType().equals(returnType)
                            && m.paramTypes().equals(expectedParams));
        }
    }

    private record SignatureKey(
            String ownerClass,
            String name,
            String returnType,
            List<String> paramTypes,
            boolean isPrivate) {

        String formatDisplay() {
            if ("<init>".equals(name)) {
                return ownerClass + "(" + String.join(", ", paramTypes) + ")";
            }
            return returnType + " " + name + "(" + String.join(", ", paramTypes) + ")";
        }
    }

    private static final class InMemoryJavaSource extends SimpleJavaFileObject {
        private final String content;

        private InMemoryJavaSource(String fileName, String content) {
            super(URI.create("string:///" + fileName), Kind.SOURCE);
            this.content = content;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return content;
        }
    }

    private static final class InMemoryClassFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        private InMemoryClassFileManager(StandardJavaFileManager delegate) {
            super(delegate);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(
                Location location,
                String className,
                JavaFileObject.Kind kind,
                FileObject sibling) {
            return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind) {
                @Override
                public OutputStream openOutputStream() {
                    return new ByteArrayOutputStream(256);
                }
            };
        }
    }
}
