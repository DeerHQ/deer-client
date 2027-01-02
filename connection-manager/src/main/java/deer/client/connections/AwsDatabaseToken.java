package deer.client.connections;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Il gettone di accesso ai database gestiti di AWS: un indirizzo firmato con
 * Signature Version 4 (https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_sigv.html),
 * con le sole classi del JDK. Non provato contro un servizio vero.
 */
final class AwsDatabaseToken {
    private AwsDatabaseToken() {}

    /** Le credenziali temporanee dell'identità della macchina. */
    record Keys(String accessKey, String secretKey, String sessionToken) {
        @Override
        public String toString() {
            return "Keys[nascoste]";
        }
    }

    static String of(String host, int port, String user, String region, Keys keys, Instant now) {
        String query = signed("rds-db", host + ":" + port, "/", region, keys, now, 900,
                Map.of("Action", "connect", "DBUser", user),
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        return host + ":" + port + "/?" + query;
    }

    /** La query firmata di una richiesta GET, con le credenziali nella query. */
    static String signed(String service, String host, String path, String region, Keys keys, Instant now,
            int seconds, Map<String, String> parameters, String payloadHash) {
        String date = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(now);
        String scope = date.substring(0, 8) + "/" + region + "/" + service + "/aws4_request";
        Map<String, String> all = new TreeMap<>(parameters);
        all.put("X-Amz-Algorithm", "AWS4-HMAC-SHA256");
        all.put("X-Amz-Credential", keys.accessKey() + "/" + scope);
        all.put("X-Amz-Date", date);
        all.put("X-Amz-Expires", Integer.toString(seconds));
        if (!keys.sessionToken().isEmpty()) {
            all.put("X-Amz-Security-Token", keys.sessionToken());
        }
        all.put("X-Amz-SignedHeaders", "host");
        String query = all.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
        try {
            String request = "GET\n" + path + "\n" + query + "\nhost:" + host + "\n\nhost\n" + payloadHash;
            String toSign = "AWS4-HMAC-SHA256\n" + date + "\n" + scope + "\n" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(request.getBytes(StandardCharsets.UTF_8)));
            byte[] key = ("AWS4" + keys.secretKey()).getBytes(StandardCharsets.UTF_8);
            for (String part : scope.split("/")) {
                key = hmac(key, part);
            }
            return query + "&X-Amz-Signature=" + HexFormat.of().formatHex(hmac(key, toSign));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String text) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A")
                .replace("%7E", "~");
    }
}
