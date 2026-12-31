import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import org.jetbrains.org.objectweb.asm.ClassReader;
import org.jetbrains.org.objectweb.asm.ClassVisitor;
import org.jetbrains.org.objectweb.asm.ClassWriter;
import org.jetbrains.org.objectweb.asm.Label;
import org.jetbrains.org.objectweb.asm.MethodVisitor;
import org.jetbrains.org.objectweb.asm.Opcodes;
import org.jetbrains.org.objectweb.asm.Type;

/**
 * Changes a few methods of the Kotlin/Native compiler as it loads them, so
 * that its back end runs for iPhone on Linux and does not stop at the first
 * thing it cannot compile (ios/port/backend.sh). What the changes call is in
 * Blame.java. A method that is not found any more stops the run with its name:
 * a new compiler version needs a look at this file.
 *
 * The JVM must not verify the changed classes: no stack maps are written.
 */
public final class Agent implements Opcodes {
    private static final String IR = "org/jetbrains/kotlin/ir/", KONAN = "org/jetbrains/kotlin/backend/konan/",
            TARGET = "org/jetbrains/kotlin/konan/target/";

    /** What is done to a method. */
    private enum Change {
        /** The whole body is a call of the method of the same name in Blame. */
        REPLACE,
        /** The method of the same name in Blame is called before the body. */
        ENTER,
        /** The last argument, a boolean, is what the method of the same name in Blame says. */
        DECIDE,
        /** A fault in the body is written down against the last IR argument, and the method returns it (or nothing). */
        GUARD,
        /** The function given as the last argument is guarded, one call at a time. */
        GUARD_FUNCTION,
    }

    private record Edit(String owner, String method, Change change) {}

    private static final Edit[] EDITS = {
        // The compiler lets only a Mac build for iPhone, and asks Xcode for its SDK.
        new Edit(TARGET + "HostManager", "isEnabled", Change.REPLACE),
        new Edit(TARGET + "HostManager", "getEnabled", Change.REPLACE),
        new Edit(TARGET + "AppleConfigurablesImpl", "getDependencies", Change.REPLACE),
        new Edit(TARGET + "AppleConfigurablesImpl", "getAbsoluteTargetSysRoot", Change.REPLACE),
        new Edit(TARGET + "AppleConfigurablesImpl", "getAbsoluteTargetToolchain", Change.REPLACE),
        new Edit(TARGET + "AppleConfigurablesImpl", "getAbsoluteAdditionalToolsDir", Change.REPLACE),
        // One line of C for Swift's sake, the only thing it asks clang for on the way.
        new Edit(KONAN + "objcexport/ObjCExportKt", "generateWorkaroundForSwiftSR10177", Change.REPLACE),
        // Where the compiler is, and where to stop it.
        new Edit("org/jetbrains/kotlin/config/phaser/NamedCompilerPhase", "invoke", Change.ENTER),
        new Edit("org/jetbrains/kotlin/backend/common/phaser/PhaseEngine", "runPhase", Change.DECIDE),
        // The lowerings: one fault per declaration, then the next declaration.
        new Edit(KONAN + "driver/phases/NativeLoweringPhasesKt", "createFileLoweringPhaseImpl$lambda$1", Change.GUARD),
        new Edit(IR + "declarations/IrPackageFragment", "acceptChildren", Change.REPLACE),
        new Edit(IR + "declarations/IrPackageFragment", "transformChildren", Change.REPLACE),
        new Edit(IR + "declarations/IrClass", "acceptChildren", Change.REPLACE),
        new Edit(IR + "declarations/IrClass", "transformChildren", Change.REPLACE),
        new Edit(IR + "util/TransformKt", "transformDeclarationsFlat", Change.GUARD_FUNCTION),
        // The same for what writes the bitcode.
        new Edit(KONAN + "llvm/CodeGeneratorVisitor", "updateBuilderDebugLocation", Change.ENTER),
        new Edit(KONAN + "llvm/CodeGeneratorVisitor", "visitSimpleFunction", Change.GUARD),
        new Edit(KONAN + "llvm/CodeGeneratorVisitor", "visitClass", Change.GUARD),
        new Edit(KONAN + "llvm/CodeGeneratorVisitor", "visitField", Change.GUARD),
        new Edit(KONAN + "llvm/RTTIGenerator", "generate", Change.GUARD),
        new Edit(KONAN + "llvm/DeclarationsGeneratorVisitor", "visitSimpleFunction", Change.GUARD),
        new Edit(KONAN + "llvm/DeclarationsGeneratorVisitor", "visitField", Change.GUARD),
    };

    public static void premain(String args, Instrumentation jvm) {
        jvm.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] bytes) {
                boolean ours = false;
                for (Edit edit : EDITS) ours |= edit.owner.equals(name);
                if (!ours) return null;
                try {
                    return change(name, bytes);
                } catch (Throwable t) {
                    System.out.println("backend: " + name + " could not be changed: " + t);
                    Runtime.getRuntime().halt(3);
                    return null;
                }
            }
        });
    }

    private static byte[] change(String owner, byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        boolean[] found = new boolean[EDITS.length];
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] thrown) {
                MethodVisitor to = super.visitMethod(access, name, desc, signature, thrown);
                if ((access & (ACC_ABSTRACT | ACC_BRIDGE | ACC_SYNTHETIC)) != 0 && !name.contains("$lambda$")) return to;
                for (int i = 0; i < EDITS.length; i++) {
                    if (EDITS[i].owner.equals(owner) && EDITS[i].method.equals(name)
                            && (EDITS[i].change != Change.DECIDE || desc.contains("Z)"))) {
                        found[i] = true;
                        return edit(EDITS[i].change, to, (access & ACC_STATIC) != 0, owner, name, desc);
                    }
                }
                return to;
            }
        }, ClassReader.SKIP_FRAMES);
        for (int i = 0; i < EDITS.length; i++) {
            if (EDITS[i].owner.equals(owner) && !found[i]) throw new IllegalStateException("no method " + EDITS[i].method);
        }
        return writer.toByteArray();
    }

    private static MethodVisitor edit(Change change, MethodVisitor to, boolean isStatic, String owner, String name, String desc) {
        Type[] arguments = Type.getArgumentTypes(desc);
        Type result = Type.getReturnType(desc);
        int last = arguments.length - (isStatic ? 1 : 0);
        switch (change) {
            case REPLACE: {
                // Blame's method takes this and the arguments, all as Object.
                to.visitCode();
                for (int i = 0; i <= last; i++) to.visitVarInsn(ALOAD, i);
                String call = "(" + "Ljava/lang/Object;".repeat(last + 1);
                boolean object = result.getSort() == Type.OBJECT;
                to.visitMethodInsn(INVOKESTATIC, "Blame", name, call + ")" + (object ? "Ljava/lang/Object;" : result.getDescriptor()), false);
                if (object) to.visitTypeInsn(CHECKCAST, result.getInternalName());
                to.visitInsn(result.getOpcode(IRETURN));
                to.visitMaxs(0, 0);
                to.visitEnd();
                return null;
            }
            case ENTER:
                return new MethodVisitor(ASM9, to) {
                    @Override public void visitCode() {
                        super.visitCode();
                        for (int i = 0; i <= last; i++) visitVarInsn(ALOAD, i);
                        visitMethodInsn(INVOKESTATIC, "Blame", name, "(" + "Ljava/lang/Object;".repeat(last + 1) + ")V", false);
                    }
                };
            case DECIDE:
                return new MethodVisitor(ASM9, to) {
                    @Override public void visitCode() {
                        super.visitCode();
                        visitVarInsn(ALOAD, 1);
                        visitVarInsn(ILOAD, last);
                        visitMethodInsn(INVOKESTATIC, "Blame", name, "(Ljava/lang/Object;Z)Z", false);
                        visitVarInsn(ISTORE, last);
                    }
                };
            case GUARD_FUNCTION:
                return new MethodVisitor(ASM9, to) {
                    @Override public void visitCode() {
                        super.visitCode();
                        visitVarInsn(ALOAD, last);
                        visitMethodInsn(INVOKESTATIC, "Blame", "guard", "(Lkotlin/jvm/functions/Function1;)Lkotlin/jvm/functions/Function1;", false);
                        visitVarInsn(ASTORE, last);
                    }
                };
            default:
                return new MethodVisitor(ASM9, to) {
                    private final Label start = new Label(), end = new Label();

                    @Override public void visitCode() {
                        super.visitCode();
                        visitLabel(start);
                    }

                    // Last of all, so that the method's own handlers come first.
                    @Override public void visitMaxs(int stack, int locals) {
                        visitLabel(end);
                        visitTryCatchBlock(start, end, end, "java/lang/Throwable");
                        visitVarInsn(ALOAD, last);
                        visitMethodInsn(INVOKESTATIC, "Blame", "fault", "(Ljava/lang/Throwable;Ljava/lang/Object;)V", false);
                        if (result.getSort() == Type.VOID) visitInsn(RETURN);
                        else { visitVarInsn(ALOAD, last); visitInsn(ARETURN); }
                        super.visitMaxs(stack, locals);
                    }
                };
        }
    }
}
