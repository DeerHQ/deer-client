package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClearSecretsTest {
    @Test
    void lUrlConLaPasswordSiRiconosceInOgniForma() {
        for (String url : List.of(
                "jdbc:esempio:thin:utente/parola@//db.local:1521/svc",
                "jdbc:esempio:thin:utente/parola@db.local:1521:sid",
                "jdbc:esempio:file:/dati/x;USER=sa;PASSWORD=parola",
                "jdbc:esempio:file:/dati/x;Password=parola",
                "jdbc:esempio://db.local/negozio?user=a&password=parola",
                "jdbc:esempio://db.local/negozio?user=a&PassWord=parola",
                "jdbc:esempio://db.local/negozio?sslpassword=parola",
                "jdbc:esempio://db.local;trustStorePassword=parola",
                "jdbc:esempio://db.local;javax.net.ssl.keyStorePassword=parola",
                "jdbc:esempio://db.local;pwd=parola",
                "jdbc:esempio://db.local;wallet_password = parola",
                "jdbc:esempio://utente:parola@db.local:5432/negozio",
                "jdbc:esempio:utente:parola@db.local",
                "jdbc:esempio://db.local/negozio?accessToken=abc")) {
            assertTrue(ClearSecrets.inUrl(url), url);
        }
    }

    @Test
    void unUrlSenzaPasswordPassa() {
        for (String url : List.of("", "jdbc:esempio://db.local:5432/negozio",
                "jdbc:esempio:thin:@//db.local:1521/svc", "jdbc:esempio:thin:@db.local:1521:sid",
                "jdbc:esempio://db.local:5432/negozio?user=ada&ssl=true",
                "jdbc:esempio://[::1]:5432/negozio", "jdbc:esempio:file:/dati/x;USER=sa",
                "jdbc:esempio://db.local;password=", "jdbc:esempio://utente@db.local/negozio",
                "jdbc:esempio:mem:prova;MODE=altro", "jdbc:esempio:C:/dati/negozio.db")) {
            assertFalse(ClearSecrets.inUrl(url), url);
        }
        assertFalse(ClearSecrets.inUrl(null));
    }

    @Test
    void lePropriètaSegreteSiRiconosconoESiTolgono() {
        for (String key : List.of("password", "PASSWORD", "sslpassword", "trustStorePassword", "keyStorePassword",
                "javax.net.ssl.keyStorePassword", "oracle.net.wallet_password", "pwd", "passphrase", "clientSecret",
                "access_token", "apiKey")) {
            assertTrue(ClearSecrets.isSecretProperty(key), key);
        }
        for (String key : List.of("user", "ssl", "sslmode", "applicationName", "loginTimeout")) {
            assertFalse(ClearSecrets.isSecretProperty(key), key);
        }
        Map<String, String> props = new LinkedHashMap<>();
        props.put("ssl", "true");
        props.put("trustStorePassword", "parola");
        props.put("sslpassword", "");
        assertEquals(List.of("trustStorePassword"), ClearSecrets.secretProperties(props), "una vuota non è un segreto");
        assertEquals(Map.of("ssl", "true"), ClearSecrets.withoutSecretProperties(props));
    }

    @Test
    void ilProfiloRipulitoNonHaPiuSegreti() {
        ConnectionProfile p = new ConnectionProfile("id", "Prova", "esempio", "db.local", 0, "negozio", "ada",
                "jdbc:esempio://db.local/negozio?password=parola", Map.of("keyStorePassword", "parola", "ssl", "true"),
                Environment.DEV, "", false, true, false);
        assertTrue(ClearSecrets.in(p));
        ConnectionProfile clean = ClearSecrets.strip(p);
        assertFalse(ClearSecrets.in(clean));
        assertEquals("", clean.customUrl());
        assertEquals(Map.of("ssl", "true"), clean.properties());
        assertEquals("negozio", clean.database(), "il resto del profilo non cambia");
    }

    @Test
    void iPercorsiRemotiSiRiconoscono() {
        for (String path : List.of("\\\\server\\condivisione\\x.jar", "//server/condivisione/x.jar",
                "\\\\?\\UNC\\server\\x.jar", "http://esempio.invalid/x.jar", "file://server/x.jar", "jar:file:/x.jar!/",
                "ftp://esempio.invalid/x.jar", " \\\\server\\x.jar")) {
            assertTrue(RemotePaths.isRemote(path), path);
        }
        for (String path : List.of("/opt/driver/x.jar", "C:\\driver\\x.jar", "C:/driver/x.jar", "driver/x.jar",
                "x.jar", "")) {
            assertFalse(RemotePaths.isRemote(path), path);
        }
    }

    @Test
    void unIndirizzoRipetutoInUnMessaggioNonPortaCredenziali() {
        assertEquals("http://***@host:1/v1", ClearSecrets.hide("http://utente:fin/ta@host:1/v1"));
        assertEquals("http://host/v1?…", ClearSecrets.hide("http://host/v1?key=finta"));
        assertEquals("***@host", ClearSecrets.hide("utente:finta@host"));
        assertEquals("https://host/percorso", ClearSecrets.hide("https://host/percorso"));
        assertEquals("", ClearSecrets.hide(null));
    }
}
