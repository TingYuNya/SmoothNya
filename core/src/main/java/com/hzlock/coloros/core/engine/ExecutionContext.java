package com.hzlock.coloros.core.engine;

import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable execution context passed to strategies and verifiers during a {@link FallbackEngine}
 * run. Carries probed device capabilities, target parameters, scope, timeout budget, and state I/O.
 */
public final class ExecutionContext {
    private final String featureKey;
    private final String scope;
    private final DeviceCapabilities capabilities;
    private final RiskPreference riskPreference;
    private final long timeoutMs;
    private final Map<String, Object> parameters;
    private final SnapshotManager snapshotManager;
    private final StateAccess.StateReader stateReader;
    private final StateAccess.StateWriter stateWriter;
    private final StateAccess.DiagnosticLogger logger;

    private ExecutionContext(Builder builder) {
        this.featureKey = Objects.requireNonNull(builder.featureKey, "featureKey");
        this.scope = (builder.scope == null || builder.scope.trim().isEmpty())
                ? SnapshotValue.SCOPE_GLOBAL
                : builder.scope.trim();
        this.capabilities = Objects.requireNonNull(builder.capabilities, "capabilities");
        this.riskPreference = builder.riskPreference != null ? builder.riskPreference : RiskPreference.BALANCED;
        this.timeoutMs = builder.timeoutMs > 0 ? builder.timeoutMs : 3000L;
        this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(builder.parameters));
        this.snapshotManager = builder.snapshotManager;
        this.stateReader = builder.stateReader;
        this.stateWriter = builder.stateWriter;
        this.logger = builder.logger != null ? builder.logger : StateAccess.NOOP_LOGGER;
    }

    public static Builder builder(String featureKey, DeviceCapabilities capabilities) {
        return new Builder(featureKey, capabilities);
    }

    public String getFeatureKey() {
        return featureKey;
    }

    public String getScope() {
        return scope;
    }

    public DeviceCapabilities getCapabilities() {
        return capabilities;
    }

    public RiskPreference getRiskPreference() {
        return riskPreference;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public Map<String, Object> getParameters() {
        return parameters;
    }

    public Object getParameter(String key) {
        return parameters.get(key);
    }

    public String getStringParameter(String key, String defaultValue) {
        Object value = parameters.get(key);
        return value != null ? String.valueOf(value) : defaultValue;
    }

    public double getDoubleParameter(String key, double defaultValue) {
        Object value = parameters.get(key);
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof String) {
            try {
                return Double.parseDouble((String) value);
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    public SnapshotManager getSnapshotManager() {
        return snapshotManager;
    }

    public StateAccess.StateReader getStateReader() {
        return stateReader;
    }

    public StateAccess.StateWriter getStateWriter() {
        return stateWriter;
    }

    public StateAccess.DiagnosticLogger getLogger() {
        return logger;
    }

    public static final class Builder {
        private final String featureKey;
        private final DeviceCapabilities capabilities;
        private String scope = SnapshotValue.SCOPE_GLOBAL;
        private RiskPreference riskPreference = RiskPreference.BALANCED;
        private long timeoutMs = 3000L;
        private final Map<String, Object> parameters = new LinkedHashMap<>();
        private SnapshotManager snapshotManager;
        private StateAccess.StateReader stateReader;
        private StateAccess.StateWriter stateWriter;
        private StateAccess.DiagnosticLogger logger = StateAccess.NOOP_LOGGER;

        public Builder(String featureKey, DeviceCapabilities capabilities) {
            this.featureKey = Objects.requireNonNull(featureKey, "featureKey");
            this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
        }

        public Builder scope(String scope) {
            this.scope = scope;
            return this;
        }

        public Builder riskPreference(RiskPreference riskPreference) {
            this.riskPreference = riskPreference;
            return this;
        }

        public Builder timeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
            return this;
        }

        public Builder parameter(String key, Object value) {
            if (key != null) {
                this.parameters.put(key, value);
            }
            return this;
        }

        public Builder parameters(Map<String, Object> params) {
            if (params != null) {
                this.parameters.putAll(params);
            }
            return this;
        }

        public Builder snapshotManager(SnapshotManager snapshotManager) {
            this.snapshotManager = snapshotManager;
            return this;
        }

        public Builder stateReader(StateAccess.StateReader stateReader) {
            this.stateReader = stateReader;
            return this;
        }

        public Builder stateWriter(StateAccess.StateWriter stateWriter) {
            this.stateWriter = stateWriter;
            return this;
        }

        public Builder logger(StateAccess.DiagnosticLogger logger) {
            this.logger = logger;
            return this;
        }

        public ExecutionContext build() {
            return new ExecutionContext(this);
        }
    }
}
