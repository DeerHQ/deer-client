package deer.client.platform.windows;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import deer.client.platform.ExplainedCredentialException;
import deer.client.platform.PlatformProblem;
import deer.client.platform.common.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Windows Credential Manager, con le funzioni native {@code CredWriteW},
 * {@code CredReadW} e {@code CredDeleteW}. Le credenziali sono di tipo
 * generico, con destinazione {@code deer-client/<chiave>}, e restano
 * sull'account Windows dell'utente.
 */
public final class WindowsCredentialStore implements CredentialStore {
    private CredApi api;

    @Override
    public String displayName() {
        return "Gestione credenziali di Windows";
    }

    @Override
    public String id() {
        return "windows-credentials";
    }

    @Override
    public boolean isAvailable() {
        try {
            api();
            return true;
        } catch (LinkageError | CredentialException e) {
            return false;
        }
    }

    @Override
    public void store(String key, Secret secret) throws CredentialException {
        char[] chars = secret.chars();
        byte[] blob = Keys.encode(chars).getBytes(StandardCharsets.US_ASCII);
        Arrays.fill(chars, '\0');
        try (Memory memory = new Memory(Math.max(1, blob.length))) {
            memory.write(0, blob, 0, blob.length);
            CredApi.Credential credential = new CredApi.Credential();
            credential.Type = CredApi.CRED_TYPE_GENERIC;
            credential.TargetName = new WString(target(key));
            credential.CredentialBlobSize = blob.length;
            credential.CredentialBlob = memory;
            credential.Persist = CredApi.CRED_PERSIST_LOCAL_MACHINE;
            credential.UserName = new WString(Keys.SERVICE);
            if (!api().CredWriteW(credential, 0)) {
                throw new ExplainedCredentialException(Explanation.of(PlatformProblem.WINDOWS_REFUSED,
                        Native.getLastError()));
            }
            memory.clear();
        } finally {
            Arrays.fill(blob, (byte) 0);
        }
    }

    @Override
    public Optional<Secret> read(String key) throws CredentialException {
        PointerByReference ref = new PointerByReference();
        if (!api().CredReadW(new WString(target(key)), CredApi.CRED_TYPE_GENERIC, 0, ref)) {
            int error = Native.getLastError();
            if (error == CredApi.ERROR_NOT_FOUND) {
                return Optional.empty();
            }
            throw new ExplainedCredentialException(Explanation.of(PlatformProblem.WINDOWS_NOT_READ, error));
        }
        try {
            CredApi.Credential credential = new CredApi.Credential(ref.getValue());
            byte[] blob = credential.CredentialBlob.getByteArray(0, credential.CredentialBlobSize);
            char[] chars = Keys.decode(new String(blob, StandardCharsets.US_ASCII));
            Arrays.fill(blob, (byte) 0);
            Secret secret = Secret.of(chars);
            Arrays.fill(chars, '\0');
            return Optional.of(secret);
        } finally {
            api().CredFree(ref.getValue());
        }
    }

    @Override
    public void delete(String key) throws CredentialException {
        if (!api().CredDeleteW(new WString(target(key)), CredApi.CRED_TYPE_GENERIC, 0)) {
            int error = Native.getLastError();
            if (error != CredApi.ERROR_NOT_FOUND) {
                throw new ExplainedCredentialException(Explanation.of(PlatformProblem.WINDOWS_NOT_DELETED, error));
            }
        }
    }

    private static String target(String key) {
        return Keys.SERVICE + "/" + Keys.check(key);
    }

    private synchronized CredApi api() throws CredentialException {
        if (api == null) {
            try {
                api = CredApi.load();
            } catch (UnsatisfiedLinkError e) {
                throw new ExplainedCredentialException(Explanation.of(PlatformProblem.WINDOWS_NO_LIBRARY), e);
            }
        }
        return api;
    }
}
