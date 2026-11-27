package io.github.shigella520.parrotbox;

/** A requested page, client or asset does not exist (or is not visible to the caller). */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String message) {
        super(message);
    }
}
