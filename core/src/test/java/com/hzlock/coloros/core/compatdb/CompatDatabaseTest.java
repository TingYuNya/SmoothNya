package com.hzlock.coloros.core.compatdb;

import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.VerificationStatus;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CompatDatabaseTest {

    private static String loadBundledCompatDbJson() throws IOException {
        File assetFile = new File("src/main/assets/compat_db_v1.json");
        if (!assetFile.exists()) {
            assetFile = new File("core/src/main/assets/compat_db_v1.json");
        }
        assertTrue("Expected bundled compat_db_v1.json at " + assetFile.getAbsolutePath(), assetFile.exists());
        try (FileInputStream fis = new FileInputStream(assetFile);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void testLoadBundledDbMatchesFindN6FindX8UltraTheoreticalAndUnsupportedPlatforms() throws Exception {
        String rawJson = loadBundledCompatDbJson();
        CompatDbSignatureVerifier verifier = new CompatDbSignatureVerifier();
        // Bundled baseline itself must pass strict data-only security validation
        CompatDbSignatureVerifier.VerificationResult baselineSafe = verifier.validateSafeRemotePayload(rawJson);
        assertTrue("Bundled DB failed data-only validation: " + baselineSafe.getReason(), baselineSafe.isValid());

        CompatDatabase db = CompatDatabase.fromJson(rawJson);
        assertEquals(1, db.getSchemaVersion());
        assertTrue(db.size() >= 12);

        // 1. OPPO Find N6 PLP120, ColorOS 17.0.1, API 37 -> VERIFIED + pendingReverify=true
        DeviceCapabilities findN6 = DeviceCapabilities.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .romFamily("coloros")
                .romVersion("17.0.1")
                .apiLevel(37)
                .build();
        CompatDatabase.MatchResult findN6Match = db.match(findN6);
        assertTrue(findN6Match.isMatched());
        assertEquals(CompatDatabase.MatchTier.MODEL_ROM, findN6Match.getTier());
        assertEquals("oppo_find_n6_plp120_cos17", findN6Match.getEntry().getId());
        assertEquals(VerificationStatus.VERIFIED, findN6Match.getEntry().getStatus());
        assertEquals("com.oplus.screenmode.IOplusScreenMode", findN6Match.getEntry().getBinderDescriptor());
        assertTrue(findN6Match.getEntry().getTransactionIds().isPendingReverify());
        assertEquals(Integer.valueOf(4), findN6Match.getEntry().getTransactionIds().getCodes().get("requestRefreshRate"));
        boolean mentionsNorm70Caveat = false;
        for (String issue : findN6Match.getEntry().getKnownIssues()) {
            if (issue.contains("norm70_null:ok")) {
                mentionsNorm70Caveat = true;
                break;
            }
        }
        assertTrue("Find N6 record must document norm70_null:ok verification rule", mentionsNorm70Caveat);

        // 2. OPPO Find X8 Ultra, ColorOS 16.1, API 36 -> PARTIAL
        DeviceCapabilities findX8Ultra = DeviceCapabilities.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("Find X8 Ultra")
                .romFamily("coloros")
                .romVersion("16.1")
                .apiLevel(36)
                .build();
        CompatDatabase.MatchResult x8Match = db.match(findX8Ultra);
        assertTrue(x8Match.isMatched());
        assertEquals("oppo_find_x8_ultra_cos161", x8Match.getEntry().getId());
        assertEquals(VerificationStatus.PARTIAL, x8Match.getEntry().getStatus());

        // 3. Theoretical OEM baselines
        CompatDatabase.MatchResult samsungMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("Samsung").brand("samsung").model("SM-S928B")
                .romFamily("oneui").romVersion("7.0").apiLevel(35).build());
        assertEquals("samsung_oneui_generic", samsungMatch.getEntry().getId());
        assertEquals(VerificationStatus.THEORETICAL, samsungMatch.getEntry().getStatus());

        CompatDatabase.MatchResult xiaomiMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("Xiaomi").brand("POCO").model("24117RK2CG")
                .romFamily("hyperos").romVersion("2.0").apiLevel(35).build());
        assertEquals("xiaomi_hyperos_generic", xiaomiMatch.getEntry().getId());
        assertEquals(VerificationStatus.THEORETICAL, xiaomiMatch.getEntry().getStatus());

        CompatDatabase.MatchResult vivoMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("vivo").brand("iQOO").model("V2408A")
                .romFamily("originos").romVersion("5").apiLevel(35).build());
        assertEquals("vivo_originos_generic", vivoMatch.getEntry().getId());
        assertEquals(VerificationStatus.THEORETICAL, vivoMatch.getEntry().getStatus());
        assertTrue(vivoMatch.getEntry().getTransactionIds().isPendingReverify());

        // 4. Explicitly UNSUPPORTED platforms
        CompatDatabase.MatchResult harmonyMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("Huawei").brand("HUAWEI").model("ALN-AL00")
                .romFamily("harmonyos_next").romVersion("5.0").apiLevel(35).build());
        assertEquals("harmonyos_next_native", harmonyMatch.getEntry().getId());
        assertEquals(VerificationStatus.UNSUPPORTED, harmonyMatch.getEntry().getStatus());

        CompatDatabase.MatchResult oos11Match = db.match(DeviceCapabilities.builder()
                .manufacturer("OnePlus").brand("OnePlus").model("LE2120")
                .romFamily("oxygenos").romVersion("11.2").apiLevel(30).build());
        assertEquals("oxygenos_11_legacy", oos11Match.getEntry().getId());
        assertEquals(VerificationStatus.UNSUPPORTED, oos11Match.getEntry().getStatus());

        CompatDatabase.MatchResult realmeGoMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("realme").brand("realme").model("RMX3511")
                .romFamily("realmeui_lite").romVersion("realme UI Go Edition").apiLevel(33).build());
        assertEquals("realme_ui_go_lite", realmeGoMatch.getEntry().getId());
        assertEquals(VerificationStatus.UNSUPPORTED, realmeGoMatch.getEntry().getStatus());

        // 5. Runtime telemetry updates
        assertTrue(db.recordSuccess("oppo_find_n6_plp120_cos17"));
        assertTrue(db.recordFailure("oppo_find_x8_ultra_cos161"));
        assertEquals(2, db.getById("oppo_find_n6_plp120_cos17").getSuccessRecords());
        assertEquals(2, db.getById("oppo_find_x8_ultra_cos161").getFailureRecords());
    }

    @Test
    public void testSchemaMigrationV0ToV1AndRejectsFutureSchema() throws Exception {
        String legacyV0Json = "{\n"
                + "  \"schemaVersion\": 0,\n"
                + "  \"version\": \"0.9.0\",\n"
                + "  \"devices\": [\n"
                + "    {\n"
                + "      \"id\": \"legacy_find_x7\",\n"
                + "      \"vendor\": \"OPPO\",\n"
                + "      \"model\": \"PHZ110\",\n"
                + "      \"rom\": \"ColorOS 14\",\n"
                + "      \"min_api\": 34,\n"
                + "      \"max_api\": 34,\n"
                + "      \"verified\": false,\n"
                + "      \"binder_descriptor\": \"com.oplus.screenmode.IOplusScreenMode\",\n"
                + "      \"txIds\": { \"requestRefreshRate\": 4, \"requestNearFlashWithToken\": 31 }\n"
                + "    }\n"
                + "  ]\n"
                + "}";

        CompatDatabase migrated = CompatDatabase.fromJson(legacyV0Json);
        assertEquals(1, migrated.getSchemaVersion());
        assertEquals(1, migrated.size());
        CompatDbEntry entry = migrated.getById("legacy_find_x7");
        assertNotNull(entry);
        assertEquals(34, entry.getMinApi());
        assertEquals(34, entry.getMaxApi());
        assertEquals(VerificationStatus.THEORETICAL, entry.getStatus());
        assertTrue("Migrated v0 flat txIds must be marked pendingReverify=true",
                entry.getTransactionIds().isPendingReverify());
        assertEquals(Integer.valueOf(31), entry.getTransactionIds().getCodes().get("requestNearFlashWithToken"));

        // Future schema version must be rejected cleanly
        CompatDbMigrator migrator = new CompatDbMigrator();
        try {
            migrator.migrate(new JSONObject("{\"schemaVersion\": 99, \"entries\": []}"));
            fail("Expected UnsupportedSchemaVersionException for schemaVersion=99");
        } catch (CompatDbMigrator.UnsupportedSchemaVersionException expected) {
            assertEquals(99, expected.getFoundVersion());
        }
    }

    @Test
    public void testEd25519SignedRemoteUpdatePassTamperFailAndForbiddenPayloadReject() throws Exception {
        CompatDatabase db = CompatDatabase.fromJson(loadBundledCompatDbJson());
        int initialCount = db.size();

        // Generate a real Ed25519 keypair using JDK 17 SunEC provider
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair keyPair = kpg.generateKeyPair();
        String pubKeyBase64 = Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
        byte[] privKeyPkcs8 = keyPair.getPrivate().getEncoded();

        String safeRemotePayload = "{\n"
                + "  \"schemaVersion\": 1,\n"
                + "  \"databaseVersion\": \"2026.12.11-v1\",\n"
                + "  \"entries\": [\n"
                + "    {\n"
                + "      \"id\": \"oneplus_13_cos15_verified\",\n"
                + "      \"vendor\": \"OnePlus\",\n"
                + "      \"model\": \"PJZ110\",\n"
                + "      \"rom\": \"ColorOS 15\",\n"
                + "      \"minApi\": 35,\n"
                + "      \"maxApi\": 35,\n"
                + "      \"firmwareFingerprint\": \"OnePlus/PJZ110/OP5CF9L1:15\",\n"
                + "      \"displayCapabilities\": {\n"
                + "        \"ltpo\": true, \"vrr\": true, \"arr\": true, \"foldable\": false,\n"
                + "        \"supportedRatesHz\": [60, 90, 120], \"notes\": \"signed test entry\"\n"
                + "      },\n"
                + "      \"verifiedRefreshInterfaces\": [\"oplusscreenmode:ps140_null\"],\n"
                + "      \"verifiedResolutionInterfaces\": [],\n"
                + "      \"binderDescriptor\": \"com.oplus.screenmode.IOplusScreenMode\",\n"
                + "      \"transactionIds\": { \"codes\": { \"requestRefreshRate\": 4 }, \"pendingReverify\": true, \"notes\": \"\" },\n"
                + "      \"applicableBackends\": [\"normal_sdk\", \"shizuku\"],\n"
                + "      \"graphicsApis\": [\"vulkan_1.3\", \"gles_3.2\"],\n"
                + "      \"gpuDriverLimits\": [],\n"
                + "      \"knownIssues\": [],\n"
                + "      \"fallbackPaths\": [\"oplusscreenmode:ps140_null\"],\n"
                + "      \"verifiedDate\": \"2026-12-11\",\n"
                + "      \"testSource\": \"signed_remote_test\",\n"
                + "      \"successRecords\": 1,\n"
                + "      \"failureRecords\": 0,\n"
                + "      \"status\": \"VERIFIED\"\n"
                + "    }\n"
                + "  ]\n"
                + "}";

        byte[] sigBytes = CompatDbSignatureVerifier.signEd25519(
                safeRemotePayload.getBytes(StandardCharsets.UTF_8),
                privKeyPkcs8);
        String sigBase64 = Base64.getEncoder().encodeToString(sigBytes);

        // 1. Valid Ed25519 signature + safe data-only payload -> PASS and MERGE!
        CompatDatabase.RemoteMergeResult okMerge = db.mergeSignedRemoteUpdate(safeRemotePayload, sigBase64, pubKeyBase64);
        assertTrue("Expected valid signed remote update to succeed: " + okMerge.getReason(), okMerge.isMerged());
        assertEquals(1, okMerge.getAddedCount());
        assertEquals(initialCount + 1, db.size());
        assertNotNull(db.getById("oneplus_13_cos15_verified"));

        // Fingerprint tier match check on newly merged record
        CompatDatabase.MatchResult fpMatch = db.match(DeviceCapabilities.builder()
                .manufacturer("OnePlus").model("PJZ110").romFamily("coloros").apiLevel(35)
                .fingerprint("OnePlus/PJZ110/OP5CF9L1:15/UKQ1/15.0.0:user/release-keys")
                .build());
        assertEquals(CompatDatabase.MatchTier.FINGERPRINT, fpMatch.getTier());
        assertEquals("oneplus_13_cos15_verified", fpMatch.getEntry().getId());

        // 2. Tamper with 1 character in payload -> Ed25519 verify MUST FAIL!
        String tamperedPayload = safeRemotePayload.replace("PJZ110", "PJZ111");
        CompatDatabase.RemoteMergeResult tamperedMerge =
                db.mergeSignedRemoteUpdate(tamperedPayload, sigBase64, pubKeyBase64);
        assertFalse(tamperedMerge.isMerged());
        assertTrue(tamperedMerge.getReason().contains("ed25519_signature_mismatch"));

        // 3. Forbidden executable/security-bypass keys (EVEN IF validly Ed25519-signed!) MUST BE REJECTED!
        String[] forbiddenKeys = {
                "shell", "command", "exec", "script", "dex", "soUrl",
                "securityPolicy", "disableSelinux", "grantPermission"
        };
        for (String forbiddenKey : forbiddenKeys) {
            String maliciousPayload = "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"entries\": [\n"
                    + "    {\n"
                    + "      \"id\": \"evil_" + forbiddenKey + "\",\n"
                    + "      \"" + forbiddenKey + "\": \"malicious_value\"\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}";
            byte[] validSigOnEvil = CompatDbSignatureVerifier.signEd25519(
                    maliciousPayload.getBytes(StandardCharsets.UTF_8),
                    privKeyPkcs8);
            String evilSigB64 = Base64.getEncoder().encodeToString(validSigOnEvil);

            CompatDatabase.RemoteMergeResult rejected =
                    db.mergeSignedRemoteUpdate(maliciousPayload, evilSigB64, pubKeyBase64);
            assertFalse("Payload with forbidden key '" + forbiddenKey + "' MUST be rejected", rejected.isMerged());
            assertTrue("Expected unsafe_payload_rejected for " + forbiddenKey + ", got: " + rejected.getReason(),
                    rejected.getReason().contains("unsafe_payload_rejected"));
            assertTrue("Forbidden key must not be merged into DB", db.getById("evil_" + forbiddenKey) == null);
        }
    }
}
