package io.github.shigella520.parrotbox.generation;

import java.io.IOException;

/** A provider call failed. The message is safe to show to admins and callers (no keys, no prompt text). */
public class UpstreamException extends IOException {
    public UpstreamException(String message) {
        super(message);
    }

    public UpstreamException(String message, Throwable cause) {
        super(message, cause);
    }
}
