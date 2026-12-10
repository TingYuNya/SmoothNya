package com.hzlock.coloros.core.vendor;

/**
 * Clean decoupling bridge allowing {@code :app} to plug SmoothNya's preserved legacy Oplus
 * {@code RefreshController} and {@code DeviceProfile} implementations into {@link OplusVendorAdapter}
 * inside {@code :core} without introducing any circular module dependency.
 */
public interface LegacyOplusHostBridge {

    /**
     * Explicit Oplus display framework lock paths preserved from SmoothNya v1.4.4.
     */
    enum OplusPath {
        PS140_NULL("ps140_null"),
        PS140_TOKEN("ps140_token"),
        NEARFLASH_150("nearflash150"),
        FOD_130("fod130"),
        NORM70_NULL("norm70_null"),
        NORM70_TOKEN("norm70_token"),
        MEMC_21("memc70"),
        LEGACY_11("ps140_legacy"),
        AUTO_RELEASE("auto");

        private final String tag;

        OplusPath(String tag) {
            this.tag = tag;
        }

        public String getTag() {
            return tag;
        }
    }

    /**
     * Structured outcome returned by a single legacy Oplus Binder path invocation.
     */
    final class BridgeOutcome {
        private final boolean invoked;
        private final String rawPathTag;
        private final String detail;
        private final long elapsedMs;
        private final boolean adfrUpdated;
        private final int pwmOrSystemCeilingHz;
        private final boolean exitCodeOnly;

        public BridgeOutcome(
                boolean invoked,
                String rawPathTag,
                String detail,
                long elapsedMs,
                boolean adfrUpdated,
                int pwmOrSystemCeilingHz,
                boolean exitCodeOnly) {
            this.invoked = invoked;
            this.rawPathTag = rawPathTag != null ? rawPathTag : "";
            this.detail = detail != null ? detail : "";
            this.elapsedMs = Math.max(0L, elapsedMs);
            this.adfrUpdated = adfrUpdated;
            this.pwmOrSystemCeilingHz = Math.max(0, pwmOrSystemCeilingHz);
            this.exitCodeOnly = exitCodeOnly;
        }

        public static BridgeOutcome ok(String rawPathTag, String detail, long elapsedMs) {
            return new BridgeOutcome(true, rawPathTag, detail, elapsedMs, false, 0, false);
        }

        public static BridgeOutcome okWithDetails(
                String rawPathTag,
                String detail,
                long elapsedMs,
                boolean adfrUpdated,
                int pwmOrSystemCeilingHz,
                boolean exitCodeOnly) {
            return new BridgeOutcome(
                    true, rawPathTag, detail, elapsedMs, adfrUpdated, pwmOrSystemCeilingHz, exitCodeOnly);
        }

        public static BridgeOutcome failed(String rawPathTag, String error, long elapsedMs) {
            return new BridgeOutcome(false, rawPathTag, error, elapsedMs, false, 0, false);
        }

        public boolean isInvoked() {
            return invoked;
        }

        public String getRawPathTag() {
            return rawPathTag;
        }

        public String getDetail() {
            return detail;
        }

        public long getElapsedMs() {
            return elapsedMs;
        }

        public boolean isAdfrUpdated() {
            return adfrUpdated;
        }

        public int getPwmOrSystemCeilingHz() {
            return pwmOrSystemCeilingHz;
        }

        public boolean isExitCodeOnly() {
            return exitCodeOnly;
        }
    }

    boolean isOplusScreenModeAvailable();

    boolean hasVrrService();

    /**
     * Invokes a specific preserved Oplus Binder path (Strong 140, NearFlash 150, FOD 130,
     * Normal 70, MEMC 21, Legacy 11, or Auto release) along with optional ADFR anti-1Hz handling.
     */
    BridgeOutcome invokePath(
            OplusPath path,
            int displayId,
            float targetHz,
            boolean strongLock,
            boolean disableAdfr);

    /**
     * Releases any active Oplus Binder lock / dirty NearFlash/FOD/ADFR state and returns to Auto.
     */
    BridgeOutcome releaseAllOplusLocks(int displayId);

    /**
     * Returns true when ColorOS single-pulse DC dimming / PWM switch imposes a 120Hz ceiling on 144Hz panels.
     */
    default boolean isSinglePulseDcDimmingOrPwmActive() {
        return false;
    }

    /**
     * Returns any detected system ceiling Hz (e.g., 60, 90, 120) below {@code targetHz}, or {@code 0} if uncapped.
     */
    default int getSystemCeilingHz(float targetHz) {
        return 0;
    }

    /**
     * No-op unavailable bridge used when {@code :core} runs standalone without an injected {@code :app} host.
     */
    LegacyOplusHostBridge UNAVAILABLE = new LegacyOplusHostBridge() {
        @Override
        public boolean isOplusScreenModeAvailable() {
            return false;
        }

        @Override
        public boolean hasVrrService() {
            return false;
        }

        @Override
        public BridgeOutcome invokePath(
                OplusPath path,
                int displayId,
                float targetHz,
                boolean strongLock,
                boolean disableAdfr) {
            return BridgeOutcome.failed(
                    path != null ? path.getTag() : "oplus_unavailable",
                    "LegacyOplusHostBridge is not bound",
                    0L);
        }

        @Override
        public BridgeOutcome releaseAllOplusLocks(int displayId) {
            return BridgeOutcome.failed("auto", "LegacyOplusHostBridge is not bound", 0L);
        }
    };
}
