package io.github.shigella520.parrotbox.page;

public enum AssetStatus {
    /** Not requested, or the provider is not configured. */
    SKIPPED,
    PENDING,
    GENERATING,
    READY,
    FAILED;

    public boolean inProgress() {
        return this == PENDING || this == GENERATING;
    }
}
