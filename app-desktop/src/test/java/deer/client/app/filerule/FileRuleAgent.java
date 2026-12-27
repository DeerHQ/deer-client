package deer.client.app.filerule;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.AccessFlag;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Agente Java delle sole prove: aggiunge all'inizio delle operazioni sui
 * file del JDK una chiamata a {@link FileHook#hit}. Il comportamento dei metodi
 * e i tipi che restituiscono restano quelli veri. Il jar lo fa il task
 * {@code fileRuleAgent} di {@code app-desktop}; l'applicazione non lo porta.
 */
public final class FileRuleAgent {
    /** I metodi di {@link File} che toccano il disco. */
    private static final Set<String> FILE_METHODS = Set.of("exists", "isFile", "isDirectory", "isHidden",
            "canRead", "canWrite", "canExecute", "length", "lastModified", "createNewFile", "createTempFile",
            "delete", "list", "listFiles", "mkdir", "mkdirs", "renameTo", "setLastModified", "setReadOnly",
            "setReadable", "setWritable", "setExecutable", "getTotalSpace", "getFreeSpace", "getUsableSpace",
            "getCanonicalPath");

    private static final Set<String> CHANNEL_METHODS = Set.of("force", "lock", "tryLock", "truncate");

    private FileRuleAgent() {}

    public static void premain(String args, Instrumentation instrumentation) throws Exception {
        List<Class<?>> classes = new ArrayList<>(List.of(Files.class, File.class, FileInputStream.class,
                FileOutputStream.class, RandomAccessFile.class, FileChannel.class,
                AsynchronousFileChannel.class,
                Class.forName("sun.nio.ch.FileChannelImpl"),
                // La classe dei percorsi del sistema, per toRealPath.
                Path.of("").getClass()));
        Set<String> wanted = new HashSet<>();
        classes.forEach(c -> wanted.add(c.getName().replace('.', '/')));
        Set<String> done = new HashSet<>();
        List<Throwable> errors = new ArrayList<>();
        ClassFileTransformer transformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain,
                    byte[] bytes) {
                if (name == null || !wanted.contains(name)) {
                    return null;
                }
                try {
                    Set<String> changed = new HashSet<>();
                    byte[] out = instrument(name, bytes, changed);
                    // Un metodo rinominato dal JDK renderebbe la regola cieca senza dirlo.
                    if (!changed.containsAll(required(name))) {
                        throw new IllegalStateException(name + ": attesi " + required(name) + ", modificati " + changed);
                    }
                    done.add(name);
                    return out;
                } catch (Throwable e) {
                    errors.add(e);
                    return null;
                }
            }
        };
        instrumentation.addTransformer(transformer, true);
        instrumentation.retransformClasses(classes.toArray(Class<?>[]::new));
        instrumentation.removeTransformer(transformer);
        // Una classe saltata renderebbe la regola cieca senza dirlo: la JVM non parte.
        if (!done.containsAll(wanted)) {
            throw new IllegalStateException("Regola dei file: non modificate " + wanted + ", solo " + done + " "
                    + errors);
        }
        FileHook.installed = true;
    }

    /** I metodi che in una classe ci devono essere. */
    private static Set<String> required(String owner) {
        return switch (owner) {
            case "java/nio/file/Files" -> Set.of("exists", "readAttributes", "newByteChannel", "newInputStream",
                    "newOutputStream", "newDirectoryStream", "createDirectory", "delete", "move", "copy");
            case "java/io/File" -> FILE_METHODS;
            case "java/io/FileInputStream", "java/io/FileOutputStream", "java/io/RandomAccessFile",
                    "java/nio/channels/FileChannel", "java/nio/channels/AsynchronousFileChannel" -> Set.of("open");
            case "sun/nio/ch/FileChannelImpl" -> CHANNEL_METHODS;
            default -> Set.of("toRealPath");
        };
    }

    private static byte[] instrument(String owner, byte[] bytes, Set<String> changed) {
        ClassFile classFile = ClassFile.of();
        return classFile.transformClass(classFile.parse(bytes), (builder, element) -> {
            if (element instanceof MethodModel method && method.code().isPresent() && watched(owner, method)) {
                changed.add(method.methodName().stringValue());
                builder.transformMethod(method, MethodTransform.transformingCode(hit(slot(owner, method))));
            } else {
                builder.with(element);
            }
        });
    }

    private static boolean watched(String owner, MethodModel method) {
        String name = method.methodName().stringValue();
        boolean isStatic = method.flags().has(AccessFlag.STATIC);
        boolean isPublic = method.flags().has(AccessFlag.PUBLIC);
        return switch (owner) {
            // getFileAttributeView non legge niente: leggono i metodi della vista.
            case "java/nio/file/Files" -> isPublic && isStatic && !name.equals("getFileAttributeView");
            case "java/io/File" -> isPublic && FILE_METHODS.contains(name);
            // Tutti i costruttori che aprono un nome passano da open.
            case "java/io/FileInputStream", "java/io/FileOutputStream", "java/io/RandomAccessFile" ->
                    name.equals("open");
            case "java/nio/channels/FileChannel", "java/nio/channels/AsynchronousFileChannel" -> isStatic && name.equals("open");
            case "sun/nio/ch/FileChannelImpl" -> !isStatic && CHANNEL_METHODS.contains(name);
            default -> name.equals("toRealPath");
        };
    }

    /** La variabile locale con il file: il primo parametro di un metodo statico o di open, altrimenti this. */
    private static int slot(String owner, MethodModel method) {
        if (method.flags().has(AccessFlag.STATIC)) {
            var parameters = method.methodTypeSymbol().parameterList();
            return !parameters.isEmpty() && !parameters.getFirst().isPrimitive() ? 0 : -1;
        }
        return method.methodName().equalsString("open") ? 1 : 0;
    }

    private static CodeTransform hit(int slot) {
        return new CodeTransform() {
            @Override
            public void atStart(CodeBuilder code) {
                if (slot < 0) {
                    code.aconst_null();
                } else {
                    code.loadLocal(TypeKind.REFERENCE, slot);
                }
                code.invokestatic(ClassDesc.of(FileHook.class.getName()), "hit",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                code.with(element);
            }
        };
    }
}
