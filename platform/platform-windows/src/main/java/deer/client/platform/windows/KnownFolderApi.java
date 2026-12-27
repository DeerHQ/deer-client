package deer.client.platform.windows;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.ptr.PointerByReference;

/** {@code SHGetKnownFolderPath} di Shell32.dll, con la funzione di Ole32.dll che ne libera il risultato. */
interface KnownFolderApi {

    interface Shell32 extends Library {
        /** @return 0 ({@code S_OK}) se {@code path} ha il percorso */
        int SHGetKnownFolderPath(Guid folderId, int flags, Pointer token, PointerByReference path);
    }

    interface Ole32 extends Library {
        void CoTaskMemFree(Pointer memory);
    }

    /** La struttura GUID. */
    @Structure.FieldOrder({"data1", "data2", "data3", "data4"})
    class Guid extends Structure {
        public int data1;
        public short data2;
        public short data3;
        public byte[] data4 = new byte[8];

        Guid(int data1, int data2, int data3, int... data4) {
            this.data1 = data1;
            this.data2 = (short) data2;
            this.data3 = (short) data3;
            for (int i = 0; i < this.data4.length; i++) {
                this.data4[i] = (byte) data4[i];
            }
        }
    }

    static Shell32 shell32() {
        return Native.load("Shell32", Shell32.class);
    }

    static Ole32 ole32() {
        return Native.load("Ole32", Ole32.class);
    }
}
