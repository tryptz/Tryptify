import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kotlin.jvm.functions.Function1;
import org.jetbrains.kotlin.backend.common.CompilationException;
import org.jetbrains.kotlin.backend.konan.NativeGenerationState;
import org.jetbrains.kotlin.cli.common.messages.GroupingMessageCollector;
import org.jetbrains.kotlin.cli.common.messages.MessageCollector;
import org.jetbrains.kotlin.cli.pipeline.CheckCompilationErrors;
import org.jetbrains.kotlin.config.CommonConfigurationKeysKt;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.config.phaser.NamedCompilerPhase;
import org.jetbrains.kotlin.ir.IrElement;
import org.jetbrains.kotlin.ir.IrElementBase;
import org.jetbrains.kotlin.ir.declarations.IrClass;
import org.jetbrains.kotlin.ir.declarations.IrDeclaration;
import org.jetbrains.kotlin.ir.declarations.IrDeclarationParent;
import org.jetbrains.kotlin.ir.declarations.IrDeclarationWithName;
import org.jetbrains.kotlin.ir.declarations.IrFile;
import org.jetbrains.kotlin.ir.declarations.IrPackageFragment;
import org.jetbrains.kotlin.ir.declarations.IrValueParameter;
import org.jetbrains.kotlin.ir.util.TransformKt;
import org.jetbrains.kotlin.ir.visitors.IrTransformer;
import org.jetbrains.kotlin.ir.visitors.IrVisitor;
import org.jetbrains.kotlin.konan.target.KonanTarget;

/** What the changed compiler (Agent.java) calls: it writes a fault down and lets the compiler go on. */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class Blame {
    private static final String SDK = System.getProperty("backend.sdk");
    /** The first phase that would call clang. Nothing past it is run. */
    private static final String END = System.getProperty("backend.end", "CStubs");
    private static final boolean TRACES = Boolean.getBoolean("backend.traces");
    private static final long START = System.currentTimeMillis();

    // ---- the Mac that is not here ----

    public static boolean isEnabled(Object manager, Object target) { return target.equals(KonanTarget.IOS_ARM64.INSTANCE) || target.equals(KonanTarget.LINUX_X64.INSTANCE); }
    public static Object getEnabled(Object manager) { return List.of(KonanTarget.IOS_ARM64.INSTANCE, KonanTarget.LINUX_X64.INSTANCE); }
    public static Object getDependencies(Object it) { return List.of(); }
    public static Object getAbsoluteTargetSysRoot(Object it) { return SDK; }
    public static Object getAbsoluteTargetToolchain(Object it) { return SDK; }
    public static Object getAbsoluteAdditionalToolsDir(Object it) { return SDK; }

    public static void generateWorkaroundForSwiftSR10177(Object exported, Object state) {}

    // ---- where the compiler is ----

    private static String phase = "";
    private static IrFile file;
    private static IrElement expression;

    /** A phase begins. */
    public static void invoke(Object it, Object config, Object state, Object context, Object input) {
        String name = ((NamedCompilerPhase) it).getName();
        expression = null;
        if (input instanceof IrFile) file = (IrFile) input;
        else if (!name.equals(phase)) {
            Runtime vm = Runtime.getRuntime();
            System.out.printf("backend: %4d s  %5d MB  %s%n", (System.currentTimeMillis() - START) / 1000,
                    (vm.totalMemory() - vm.freeMemory()) >> 20, name);
        }
        phase = name;
        if (name.equals(END)) {
            if (faults.isEmpty()) verify(context);
            finish(((NativeGenerationState) context).getConfig().getConfiguration());
        }
    }

    /** Bitcode is about to be written for this expression. */
    public static void updateBuilderDebugLocation(Object visitor, Object element) { expression = (IrElement) element; }

    /** LLVM's own check of the bitcode: only worth asking when every declaration got its own. */
    private static void verify(Object context) {
        try {
            Object module = context.getClass().getMethod("getLlvmModule").invoke(context);
            for (java.lang.reflect.Method m : Class.forName("org.jetbrains.kotlin.backend.konan.llvm.VerifyModuleKt").getMethods()) {
                if (m.getName().equals("verifyModule")) m.invoke(null, module, "");
            }
            System.out.println("backend: LLVM finds the bitcode well formed");
        } catch (java.lang.reflect.InvocationTargetException e) {
            file = null;
            phase = "LLVM's check";
            fault(e.getCause(), null);
        } catch (ReflectiveOperationException e) {
            System.out.println("backend: LLVM was not asked: " + e);
        }
    }

    // ---- the walks over declarations, one fault at a time ----

    public static void acceptChildren(Object parent, Object visitor, Object data) {
        IrVisitor v = (IrVisitor) visitor;
        if (parent instanceof IrClass) for (Object p : ((IrClass) parent).getTypeParameters()) ((IrElement) p).accept(v, data);
        for (IrDeclaration it : declarations(parent)) {
            try { it.accept(v, data); } catch (Throwable t) { fault(t, it); }
        }
        IrValueParameter self = parent instanceof IrClass ? ((IrClass) parent).getThisReceiver() : null;
        if (self != null) self.accept(v, data);
    }

    public static void transformChildren(Object parent, Object transformer, Object data) {
        IrTransformer v = (IrTransformer) transformer;
        IrClass owner = parent instanceof IrClass ? (IrClass) parent : null;
        if (owner != null) owner.setTypeParameters(TransformKt.transformIfNeeded(owner.getTypeParameters(), v, data));
        List<IrDeclaration> list = declarations(parent);
        for (int i = 0, n = list.size(); i < n; i++) {
            IrDeclaration it = list.get(i);
            try { list.set(i, (IrDeclaration) ((IrElementBase) it).transform(v, data)); } catch (Throwable t) { fault(t, it); }
        }
        if (owner != null && owner.getThisReceiver() != null) owner.setThisReceiver(owner.getThisReceiver().transform(v, data));
    }

    private static List<IrDeclaration> declarations(Object parent) {
        return parent instanceof IrClass ? ((IrClass) parent).getDeclarations() : ((IrPackageFragment) parent).getDeclarations();
    }

    public static Function1 guard(Function1 function) {
        return it -> {
            try { return function.invoke(it); } catch (Throwable t) { fault(t, it); return null; }
        };
    }

    // ---- the faults ----

    private static final class Fault {
        String file, declaration, message, phase, where, note = "";
        int line;
    }

    private static final Map<String, Fault> faults = new LinkedHashMap<>();
    private static final List<String> broken = new ArrayList<>();

    /** Writes down that the compiler cannot compile this declaration (or file). */
    public static void fault(Throwable t, Object at) {
        if (t instanceof OutOfMemoryError) { System.out.println("backend: out of memory in " + phase); Runtime.getRuntime().halt(4); }
        Throwable cause = t;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        Fault f = new Fault();
        f.phase = phase;
        f.message = message(cause);
        f.where = where(cause);
        IrFile in = file;
        if (at instanceof IrDeclaration) {
            IrDeclaration declaration = (IrDeclaration) at;
            IrFile own = fileOf(declaration);
            if (own != null) in = own;
            f.declaration = name(declaration);
            f.line = line(in, start(declaration));
            if (expression != null && declaration.getStartOffset() >= 0 && expression.getStartOffset() >= declaration.getStartOffset()
                    && expression.getEndOffset() <= declaration.getEndOffset()) f.line = line(in, expression.getStartOffset());
        } else {
            if (at instanceof IrFile) in = (IrFile) at;
            f.declaration = "(the file)";
            for (Throwable e = t; e != null; e = e.getCause() == e ? null : e.getCause()) {
                if (e instanceof CompilationException && ((CompilationException) e).getIrStartOffset() != null)
                    f.line = line(in, ((CompilationException) e).getIrStartOffset());
            }
        }
        f.file = in == null ? "?" : in.getFileEntry().getName();
        if (broken.contains(f.file)) f.note = "maybe only because of an earlier one in this file";
        else broken.add(f.file);
        String key = f.file + "|" + f.declaration + "|" + f.message;
        if (faults.putIfAbsent(key, f) == null) {
            System.out.println("backend: fault " + faults.size() + " in " + f.phase + ": " + f.file + " " + f.declaration);
            if (TRACES) t.printStackTrace(System.out);
        }
    }

    private static String message(Throwable cause) {
        String text = String.valueOf(cause.getMessage()).strip().replaceAll("@[0-9a-f]{4,8}\\b", "");
        String[] lines = text.split("\n");
        String first = lines[0].length() > 400 ? lines[0].substring(0, 400) + "..." : lines[0];
        String type = cause.getClass().getSimpleName();
        return type.equals("IllegalStateException") || type.equals("IllegalArgumentException") ? first : type + ": " + first;
    }

    /** The compiler's own functions on the way to the fault, the nearest first. */
    private static String where(Throwable cause) {
        List<String> names = new ArrayList<>();
        for (StackTraceElement e : cause.getStackTrace()) {
            if (!e.getClassName().startsWith("org.jetbrains.kotlin.backend.")) continue;
            String at = e.getFileName() + ":" + e.getLineNumber();
            if (!names.contains(at)) names.add(at);
            if (names.size() == 3) break;
        }
        return String.join(" < ", names);
    }

    private static IrFile fileOf(IrDeclaration declaration) {
        Object at = declaration;
        for (int i = 0; i < 100 && at instanceof IrDeclaration; i++) {
            try { at = ((IrDeclaration) at).getParent(); } catch (Throwable t) { return null; }
        }
        return at instanceof IrFile ? (IrFile) at : null;
    }

    private static String name(IrDeclaration declaration) {
        StringBuilder text = new StringBuilder();
        Object at = declaration;
        for (int i = 0; i < 100 && at instanceof IrDeclaration; i++) {
            String part = at instanceof IrDeclarationWithName ? ((IrDeclarationWithName) at).getName().asString() : at.getClass().getSimpleName();
            text.insert(0, text.length() == 0 ? part : part + ".");
            IrDeclarationParent parent;
            try { parent = ((IrDeclaration) at).getParent(); } catch (Throwable t) { break; }
            at = parent;
        }
        return text.toString();
    }

    /** Where it begins; what the compiler made itself begins where its owner does. */
    private static int start(IrDeclaration declaration) {
        Object at = declaration;
        while (at instanceof IrDeclaration) {
            if (((IrDeclaration) at).getStartOffset() >= 0) return ((IrDeclaration) at).getStartOffset();
            try { at = ((IrDeclaration) at).getParent(); } catch (Throwable t) { break; }
        }
        return -1;
    }

    private static int line(IrFile in, int offset) {
        try { return in == null || offset < 0 ? 0 : in.getFileEntry().getLineNumber(offset) + 1; } catch (Throwable t) { return 0; }
    }

    private static void finish(CompilerConfiguration settings) {
        // The compiler's own messages, which it keeps for the end.
        CheckCompilationErrors.CheckDiagnosticCollector.INSTANCE.reportToMessageCollector(settings);
        MessageCollector messages = CommonConfigurationKeysKt.getMessageCollector(settings);
        if (messages instanceof GroupingMessageCollector) ((GroupingMessageCollector) messages).flush();
        System.out.println("backend: done after " + (System.currentTimeMillis() - START) / 1000 + " s");
        for (Fault f : faults.values()) {
            System.out.println("FAULT\t" + f.file + "\t" + f.line + "\t" + f.declaration + "\t" + f.phase + "\t" + f.message.replace('\t', ' ')
                    + "\t" + f.where + "\t" + f.note);
        }
        System.out.println("END\t" + faults.size());
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
