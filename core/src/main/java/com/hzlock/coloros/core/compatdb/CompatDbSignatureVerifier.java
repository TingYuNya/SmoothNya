package com.hzlock.coloros.core.compatdb;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Cryptographic and structural security verifier for SmoothNya compatibility database updates.
 *
 * Enforces two non-negotiable security gates on every remote update:
 * 1. Real Ed25519 digital signature verification via JCA {@code KeyFactory.getInstance("Ed25519")}
 *    and {@code Signature.getInstance("Ed25519")} (failing closed with explicit error reporting if
 *    the runtime lacks an Ed25519 JCA provider).
 * 2. Strict data-only schema validation rejecting any forbidden executable, binary-download,
 *    SELinux-weakening, or permission-granting fields or payload strings.
 */
public final class CompatDbSignatureVerifier {

    public static final String ALGORITHM_ED25519 = "Ed25519";

    /**
     * Explicit blocklist of forbidden executable, code-loading, SELinux-bypass, and
     * privilege-escalation keys (checked case-insensitively at every JSON nesting depth).
     */
    private static final Set<String> FORBIDDEN_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "shell",
            "command",
            "commands",
            "cmd",
            "exec",
            "execute",
            "script",
            "scripts",
            "dex",
            "dexurl",
            "apkurl",
            "sourl",
            "so_url",
            "nativelib",
            "binaryurl",
            "payloadurl",
            "securitypolicy",
            "security_policy",
            "disableselinux",
            "disable_selinux",
            "selinux",
            "grantpermission",
            "grant_permission",
            "grantpermissions",
            "rootcommand",
            "su",
            "eval",
            "classname",
            "reflectiontarget"
    )));

    /**
     * Strict allowlist of top-level keys permitted in remote compat DB JSON payloads.
     */
    private static final Set<String> ALLOWED_TOP_LEVEL_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "schemaVersion",
            "databaseVersion",
            "generatedAt",
            "description",
            "entries"
    )));

    /**
     * Strict allowlist of keys permitted inside each compat DB entry object.
     */
    private static final Set<String> ALLOWED_ENTRY_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "id",
            "vendor",
            "model",
            "rom",
            "minApi",
            "maxApi",
            "firmwareFingerprint",
            "displayCapabilities",
            "verifiedRefreshInterfaces",
            "verifiedResolutionInterfaces",
            "binderDescriptor",
            "transactionIds",
            "applicableBackends",
            "graphicsApis",
            "gpuDriverLimits",
            "knownIssues",
            "fallbackPaths",
            "verifiedDate",
            "testSource",
            "successRecords",
            "failureRecords",
            "status"
    )));

    private static final Set<String> ALLOWED_DISPLAY_CAP_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ltpo",
            "vrr",
            "arr",
            "foldable",
            "supportedRatesHz",
            "notes"
    )));

    private static final Set<String> ALLOWED_TX_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "codes",
            "pendingReverify",
            "pending_reverify",
            "notes"
    )));

    private static final Pattern DANGEROUS_VALUE_PATTERN = Pattern.compile(
            "(?i)(setenforce\\s+0|\\bsh\\s+-c\\b|\\bsu\\s+-c\\b|\\brm\\s+-rf\\b|\\bchmod\\s+\\+x\\b|https?://[^\\s\"']+\\.(?:dex|so|apk|sh)\\b)");

    public static final class VerificationResult {
        private final boolean valid;
        private final String reason;
        private final boolean providerUnavailable;

        private VerificationResult(boolean valid, String reason, boolean providerUnavailable) {
            this.valid = valid;
            this.reason = reason != null ? reason : "";
            this.providerUnavailable = providerUnavailable;
        }

        public static VerificationResult ok(String reason) {
            return new VerificationResult(true, reason, false);
        }

        public static VerificationResult rejected(String reason) {
            return new VerificationResult(false, reason, false);
        }

        public static VerificationResult providerUnavailable(String reason) {
            return new VerificationResult(false, reason, true);
        }

        public boolean isValid() {
            return valid;
        }

        public String getReason() {
            return reason;
        }

        public boolean isProviderUnavailable() {
            return providerUnavailable;
        }
    }

    /**
     * Verifies an Ed25519 signature over {@code payloadBytes} using an X.509-encoded Ed25519
     * public key. Fails closed on invalid inputs, tampered bytes, or missing JCA provider.
     */
    public VerificationResult verifyEd25519(
            byte[] payloadBytes,
            byte[] signatureBytes,
            byte[] x509PublicKeyBytes) {
        if (payloadBytes == null || payloadBytes.length == 0) {
            return VerificationResult.rejected("empty_payload");
        }
        if (signatureBytes == null || signatureBytes.length == 0) {
            return VerificationResult.rejected("empty_signature");
        }
        if (x509PublicKeyBytes == null || x509PublicKeyBytes.length == 0) {
            return VerificationResult.rejected("empty_public_key");
        }
        try {
            KeyFactory keyFactory = KeyFactory.getInstance(ALGORITHM_ED25519);
            PublicKey publicKey = keyFactory.generatePublic(new X509EncodedKeySpec(x509PublicKeyBytes));
            Signature verifier = Signature.getInstance(ALGORITHM_ED25519);
            verifier.initVerify(publicKey);
            verifier.update(payloadBytes);
            boolean matched = verifier.verify(signatureBytes);
            return matched
                    ? VerificationResult.ok("ed25519_signature_verified")
                    : VerificationResult.rejected("ed25519_signature_mismatch");
        } catch (NoSuchAlgorithmException e) {
            return VerificationResult.providerUnavailable(
                    "Ed25519 JCA provider unavailable on this runtime: " + e.getMessage());
        } catch (GeneralSecurityException e) {
            return VerificationResult.rejected("ed25519_crypto_error:" + e.getMessage());
        }
    }

    /**
     * Convenience Base64 wrapper around {@link #verifyEd25519(byte[], byte[], byte[])}.
     */
    public VerificationResult verifyEd25519Base64(
            String payloadUtf8,
            String signatureBase64,
            String x509PublicKeyBase64) {
        if (payloadUtf8 == null || payloadUtf8.trim().isEmpty()) {
            return VerificationResult.rejected("empty_payload");
        }
        if (signatureBase64 == null || signatureBase64.trim().isEmpty()) {
            return VerificationResult.rejected("empty_signature");
        }
        if (x509PublicKeyBase64 == null || x509PublicKeyBase64.trim().isEmpty()) {
            return VerificationResult.rejected("empty_public_key");
        }
        try {
            byte[] sig = Base64.getDecoder().decode(signatureBase64.trim());
            byte[] pub = Base64.getDecoder().decode(x509PublicKeyBase64.trim());
            return verifyEd25519(payloadUtf8.getBytes(StandardCharsets.UTF_8), sig, pub);
        } catch (IllegalArgumentException e) {
            return VerificationResult.rejected("invalid_base64:" + e.getMessage());
        }
    }

    /**
     * Signs {@code payloadBytes} using a PKCS#8-encoded Ed25519 private key (used by tooling and
     * test suites).
     */
    public static byte[] signEd25519(byte[] payloadBytes, byte[] pkcs8PrivateKeyBytes)
            throws GeneralSecurityException {
        KeyFactory keyFactory = KeyFactory.getInstance(ALGORITHM_ED25519);
        PrivateKey privateKey = keyFactory.generatePrivate(new PKCS8EncodedKeySpec(pkcs8PrivateKeyBytes));
        Signature signer = Signature.getInstance(ALGORITHM_ED25519);
        signer.initSign(privateKey);
        signer.update(payloadBytes);
        return signer.sign();
    }

    /**
     * Strict data-only payload validator for remote compatibility database JSON documents.
     *
     * Rejects:
     * - Malformed JSON
     * - Any forbidden key ({@code shell}, {@code command}, {@code exec}, {@code script},
     *   {@code dex}, {@code soUrl}, {@code securityPolicy}, {@code disableSelinux},
     *   {@code grantPermission}, etc.) at ANY depth
     * - Any unexpected key outside the allowlisted data-only schema
     * - Dangerous executable/binary-download strings inside values
     */
    public VerificationResult validateSafeRemotePayload(String json) {
        if (json == null || json.trim().isEmpty()) {
            return VerificationResult.rejected("empty_json_payload");
        }
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (JSONException e) {
            return VerificationResult.rejected("malformed_json:" + e.getMessage());
        }

        // Recursive forbidden-key & dangerous-string sweep across entire JSON AST
        String forbiddenHit = scanObjectForForbiddenContent(root, "$");
        if (forbiddenHit != null) {
            return VerificationResult.rejected(forbiddenHit);
        }

        // Strict top-level allowlist enforcement
        Iterator<String> rootKeys = root.keys();
        while (rootKeys.hasNext()) {
            String key = rootKeys.next();
            if (!ALLOWED_TOP_LEVEL_KEYS.contains(key)) {
                return VerificationResult.rejected("disallowed_top_level_key:" + key);
            }
        }

        JSONArray entries = root.optJSONArray("entries");
        if (entries == null) {
            return VerificationResult.rejected("missing_entries_array");
        }
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) {
                return VerificationResult.rejected("non_object_entry_at_index:" + i);
            }
            Iterator<String> entryKeys = entry.keys();
            while (entryKeys.hasNext()) {
                String k = entryKeys.next();
                if (!ALLOWED_ENTRY_KEYS.contains(k)) {
                    return VerificationResult.rejected("disallowed_entry_key:" + k + "@entries[" + i + "]");
                }
            }
            JSONObject dispCaps = entry.optJSONObject("displayCapabilities");
            if (dispCaps != null) {
                Iterator<String> dcKeys = dispCaps.keys();
                while (dcKeys.hasNext()) {
                    String k = dcKeys.next();
                    if (!ALLOWED_DISPLAY_CAP_KEYS.contains(k)) {
                        return VerificationResult.rejected("disallowed_display_cap_key:" + k);
                    }
                }
            }
            JSONObject tx = entry.optJSONObject("transactionIds");
            if (tx != null) {
                Iterator<String> txKeys = tx.keys();
                while (txKeys.hasNext()) {
                    String k = txKeys.next();
                    if (!ALLOWED_TX_KEYS.contains(k)) {
                        return VerificationResult.rejected("disallowed_tx_key:" + k);
                    }
                }
                JSONObject codes = tx.optJSONObject("codes");
                if (codes != null) {
                    Iterator<String> codeKeys = codes.keys();
                    while (codeKeys.hasNext()) {
                        String ck = codeKeys.next();
                        Object val = codes.opt(ck);
                        if (!(val instanceof Integer || val instanceof Long)) {
                            return VerificationResult.rejected("non_integer_tx_code:" + ck);
                        }
                    }
                }
            }
        }

        return VerificationResult.ok("data_only_payload_valid");
    }

    private static String scanObjectForForbiddenContent(JSONObject obj, String path) {
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            String normalizedKey = key.trim().toLowerCase(Locale.US);
            if (FORBIDDEN_KEYS.contains(normalizedKey)) {
                return "forbidden_executable_key:" + key + " at " + path;
            }
            Object value = obj.opt(key);
            String childPath = path + "." + key;
            String nestedHit = scanValue(value, childPath);
            if (nestedHit != null) {
                return nestedHit;
            }
        }
        return null;
    }

    private static String scanArrayForForbiddenContent(JSONArray array, String path) {
        for (int i = 0; i < array.length(); i++) {
            String hit = scanValue(array.opt(i), path + "[" + i + "]");
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static String scanValue(Object value, String path) {
        if (value == null || value == JSONObject.NULL) {
            return null;
        }
        if (value instanceof JSONObject) {
            return scanObjectForForbiddenContent((JSONObject) value, path);
        }
        if (value instanceof JSONArray) {
            return scanArrayForForbiddenContent((JSONArray) value, path);
        }
        if (value instanceof String) {
            String str = (String) value;
            if (DANGEROUS_VALUE_PATTERN.matcher(str).find()) {
                return "forbidden_executable_pattern at " + path;
            }
        }
        return null;
    }
}
