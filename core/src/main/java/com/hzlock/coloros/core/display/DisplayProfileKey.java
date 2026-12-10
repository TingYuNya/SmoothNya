package com.hzlock.coloros.core.display;

import java.util.Objects;

/**
 * Immutable composite key uniquely identifying a physical display panel and fold posture.
 *
 * <p>Combining {@code (displayId, uniqueId, foldPosture)} guarantees strict profile isolation even
 * on book-style foldables (such as OPPO Find N6) where the outer cover screen and inner unfolded
 * panel may both present as {@code displayId = 0} ({@code Display.DEFAULT_DISPLAY}).
 */
public final class DisplayProfileKey {

    private final int displayId;
    private final String uniqueId;
    private final FoldPosture foldPosture;

    public DisplayProfileKey(int displayId, String uniqueId, FoldPosture foldPosture) {
        this.displayId = displayId;
        String trimmed = uniqueId != null ? uniqueId.trim() : "";
        this.uniqueId = trimmed.isEmpty() ? ("display-" + displayId) : trimmed;
        this.foldPosture = Objects.requireNonNull(foldPosture, "foldPosture");
    }

    public int getDisplayId() {
        return displayId;
    }

    public String getUniqueId() {
        return uniqueId;
    }

    public FoldPosture getFoldPosture() {
        return foldPosture;
    }

    /**
     * Stable serialization key suitable for preferences or compatibility logs.
     */
    public String toStorageKey() {
        return displayId + "|" + uniqueId + "|" + foldPosture.name();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DisplayProfileKey that)) return false;
        return displayId == that.displayId
                && uniqueId.equals(that.uniqueId)
                && foldPosture == that.foldPosture;
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayId, uniqueId, foldPosture);
    }

    @Override
    public String toString() {
        return "DisplayProfileKey{displayId=" + displayId
                + ", uniqueId='" + uniqueId + '\''
                + ", posture=" + foldPosture + '}';
    }
}
