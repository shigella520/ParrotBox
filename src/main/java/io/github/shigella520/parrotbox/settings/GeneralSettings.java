package io.github.shigella520.parrotbox.settings;

/**
 * @param defaultExpireDays days until a new page expires when the caller does not say; 0 keeps pages forever
 */
public record GeneralSettings(int defaultExpireDays) {
    public static GeneralSettings defaults() {
        return new GeneralSettings(0);
    }

    public GeneralSettings normalized() {
        if (defaultExpireDays < 0 || defaultExpireDays > 3650) {
            throw new IllegalArgumentException("Default expiry must be between 0 and 3650 days.");
        }
        return this;
    }
}
