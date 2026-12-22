package io.github.shigella520.parrotbox.settings;

/** A channel as submitted by the admin UI. A blank id creates a new channel. */
public record AudioChannelInput(String id, String name, AudioSettings settings, boolean clearApiKey) {
}
