package io.github.akbyk.morningprint.game.source;

import io.github.akbyk.morningprint.game.Json;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A Google service account key (the JSON file from Google Cloud Console), and the signed JWT
 * that trades it for an access token. Done by hand with java.security, so no Google library.
 */
public record ServiceAccount(String clientEmail, PrivateKey privateKey, String tokenUri) {

    public static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";

    /** Accepts the key file's JSON as is, or base64 of it (handier in an environment variable). */
    public static ServiceAccount parse(String jsonOrBase64) {
        String text = jsonOrBase64.strip();
        if (!text.startsWith("{")) text = new String(Base64.getMimeDecoder().decode(text), StandardCharsets.UTF_8);
        Json.Node n = Json.parse(text);
        String email = n.get("client_email").text();
        String pem = n.get("private_key").text();
        if (email == null || pem == null) {
            throw new IllegalArgumentException("The service account JSON needs client_email and private_key");
        }
        return new ServiceAccount(email, readKey(pem), n.get("token_uri").text(DEFAULT_TOKEN_URI));
    }

    static PrivateKey readKey(String pem) {
        String body = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (Exception e) {
            throw new IllegalArgumentException("The service account private key can't be read", e);
        }
    }

    /** A signed JWT asking for the given scope, valid for an hour. */
    public String assertion(String scope, Instant now) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", clientEmail);
        claims.put("scope", scope);
        claims.put("aud", tokenUri);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.getEpochSecond() + 3600);
        String head = b64.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String body = b64.encodeToString(Json.write(claims).getBytes(StandardCharsets.UTF_8));
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(privateKey);
            sig.update((head + "." + body).getBytes(StandardCharsets.US_ASCII));
            return head + "." + body + "." + b64.encodeToString(sig.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Couldn't sign the Google token request", e);
        }
    }
}
