package io.github.shigella520.parrotbox.settings;

/** A cover channel as submitted by the admin UI. A blank id creates a new channel. */
public record ImageChannelInput(ImageChannel channel, boolean clearApiKey) {
}
