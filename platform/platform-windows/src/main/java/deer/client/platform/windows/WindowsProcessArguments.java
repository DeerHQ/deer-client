package deer.client.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import deer.client.platform.OperatingSystem;
import deer.client.platform.ProcessArguments;
import java.util.Optional;

/** Su Windows ProcessHandle.Info può dare l'eseguibile senza i suoi argomenti. */
public final class WindowsProcessArguments implements ProcessArguments {
    interface Kernel32 extends StdCallLibrary {
        Pointer GetCommandLineW();

        Pointer LocalFree(Pointer memory);
    }

    interface Shell32 extends StdCallLibrary {
        Pointer CommandLineToArgvW(Pointer command, IntByReference count);
    }

    @Override
    public Optional<String[]> current() {
        if (OperatingSystem.current() != OperatingSystem.WINDOWS) {
            return Optional.empty();
        }
        try {
            Kernel32 kernel = Native.load("kernel32", Kernel32.class);
            Shell32 shell = Native.load("shell32", Shell32.class);
            IntByReference count = new IntByReference();
            Pointer argv = shell.CommandLineToArgvW(kernel.GetCommandLineW(), count);
            if (argv == null) {
                return Optional.empty();
            }
            try {
                // argv[0] può essere relativo. Conserviamo il percorso dato da ProcessHandle.
                return count.getValue() < 2 ? Optional.empty()
                        : Optional.of(argv.getWideStringArray(Native.POINTER_SIZE, count.getValue() - 1));
            } finally {
                kernel.LocalFree(argv);
            }
        } catch (LinkageError | RuntimeException unavailable) {
            // Se il sistema impedisce di caricare JNA, «Riavvia» resta indisponibile.
            return Optional.empty();
        }
    }
}
