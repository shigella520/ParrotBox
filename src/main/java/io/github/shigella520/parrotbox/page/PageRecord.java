package io.github.shigella520.parrotbox.page;

public record PageRecord(
        long id,
        String token,
        Long clientId,
        String title,
        String subtitle,
        String markdown,
        String sourceName,
        String sourceUrl,
        String imageStyle,
        String status,
        AssetStatus coverStatus,
        long coverJob,
        String coverKey,
        long coverVersion,
        String coverError,
        AssetStatus audioStatus,
        long audioJob,
        String audioKey,
        String audioFormat,
        long audioVersion,
        String audioError,
        boolean audioTruncated,
        long viewCount,
        Long expiresAt,
        long createdAt,
        long updatedAt,
        Long revokedAt
) {
    public static final String ACTIVE = "ACTIVE";
    public static final String REVOKED = "REVOKED";

    public boolean revoked() {
        return REVOKED.equals(status);
    }

    public boolean expired(long now) {
        return expiresAt != null && expiresAt <= now;
    }

    /** Public pages are those neither revoked nor expired. */
    public boolean publiclyVisible(long now) {
        return !revoked() && !expired(now);
    }

    public boolean generating() {
        return coverStatus.inProgress() || audioStatus.inProgress();
    }

    public String lifecycle(long now) {
        if (revoked()) {
            return "revoked";
        }
        return expired(now) ? "expired" : "active";
    }
}
