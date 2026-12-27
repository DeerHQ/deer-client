package deer.client.platform.windows;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;

/** Le quattro funzioni di Credential Manager in Advapi32.dll, versione Unicode. */
interface CredApi extends Library {
    int CRED_TYPE_GENERIC = 1;
    int CRED_PERSIST_LOCAL_MACHINE = 2;
    int ERROR_NOT_FOUND = 1168;

    static CredApi load() {
        return Native.load("Advapi32", CredApi.class);
    }

    boolean CredWriteW(Credential credential, int flags);

    boolean CredReadW(WString targetName, int type, int flags, PointerByReference credential);

    boolean CredDeleteW(WString targetName, int type, int flags);

    void CredFree(Pointer buffer);

    /** La struttura CREDENTIALW di wincred.h. */
    @Structure.FieldOrder({"Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh",
            "CredentialBlobSize", "CredentialBlob", "Persist", "AttributeCount", "Attributes", "TargetAlias",
            "UserName"})
    class Credential extends Structure {
        public int Flags;
        public int Type;
        public WString TargetName;
        public WString Comment;
        public int LastWrittenLow;
        public int LastWrittenHigh;
        public int CredentialBlobSize;
        public Pointer CredentialBlob;
        public int Persist;
        public int AttributeCount;
        public Pointer Attributes;
        public WString TargetAlias;
        public WString UserName;

        public Credential() {
            super();
        }

        public Credential(Pointer p) {
            super(p);
            read();
        }
    }
}
