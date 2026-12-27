package deer.client.platform.windows;

import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;
import deer.client.platform.DocumentsFolderProvider;
import deer.client.platform.OperatingSystem;
import java.nio.file.Path;
import java.util.Optional;

/** La cartella Documenti che dice Windows, anche se spostata, per esempio in OneDrive. */
public final class WindowsDocumentsFolderProvider implements DocumentsFolderProvider {
    @Override
    public boolean supports(OperatingSystem os) {
        return os == OperatingSystem.WINDOWS;
    }

    @Override
    public Optional<Path> documents() {
        // FOLDERID_Documents, {FDD39AD0-238F-46AF-ADB4-6C85480369C7}.
        var documents = new KnownFolderApi.Guid(0xFDD39AD0, 0x238F, 0x46AF, 0xAD, 0xB4, 0x6C, 0x85, 0x48, 0x03,
                0x69, 0xC7);
        PointerByReference path = new PointerByReference();
        int result = KnownFolderApi.shell32().SHGetKnownFolderPath(documents, 0, null, path);
        Pointer text = path.getValue();
        try {
            return result == 0 && text != null ? Optional.of(Path.of(text.getWideString(0))) : Optional.empty();
        } finally {
            // Va liberata anche quando la chiamata non riesce.
            KnownFolderApi.ole32().CoTaskMemFree(text);
        }
    }
}
