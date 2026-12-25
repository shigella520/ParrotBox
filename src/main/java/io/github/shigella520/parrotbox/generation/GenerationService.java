package io.github.shigella520.parrotbox.generation;

import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageRepository;
import io.github.shigella520.parrotbox.render.MarkdownRenderer;
import io.github.shigella520.parrotbox.settings.AudioChannel;
import io.github.shigella520.parrotbox.settings.AudioSettings;
import io.github.shigella520.parrotbox.settings.ImageChannel;
import io.github.shigella520.parrotbox.settings.ImageSettings;
import io.github.shigella520.parrotbox.settings.SettingsService;
import io.github.shigella520.parrotbox.settings.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/** Runs cover and narration jobs in the background. Results are recorded only while the job is current. */
@Service
public class GenerationService {
    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);
    private static final int PROMPT_EXCERPT_CHARS = 1500;

    private final PageRepository pages;
    private final SettingsService settings;
    private final ImageGenerator images;
    private final AudioGenerator audios;
    private final AssetStorage storage;
    private final ExecutorService executor;
    private final Clock clock;

    public GenerationService(PageRepository pages, SettingsService settings, ImageGenerator images,
                             AudioGenerator audios, AssetStorage storage, ExecutorService generationExecutor,
                             Clock clock) {
        this.pages = pages;
        this.settings = settings;
        this.images = images;
        this.audios = audios;
        this.storage = storage;
        this.executor = generationExecutor;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedJobs() {
        int count = pages.failInterruptedJobs(clock.millis());
        if (count > 0) {
            log.warn("generation_jobs_interrupted count={}", count);
        }
    }

    public void startCover(PageRecord page) {
        long job = pages.queueCover(page.id(), clock.millis());
        submit(() -> runCover(page.id(), job), () -> pages.failCover(page.id(), job, "Generation queue is full; try again later.", clock.millis()));
    }

    public void startAudio(PageRecord page) {
        long job = pages.queueAudio(page.id(), clock.millis());
        submit(() -> runAudio(page.id(), job), () -> pages.failAudio(page.id(), job, "Generation queue is full; try again later.", clock.millis()));
    }

    private void submit(Runnable task, Runnable rejected) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException exception) {
            log.warn("generation_queue_full");
            rejected.run();
        }
    }

    void runCover(long pageId, long job) {
        if (!pages.markCoverGenerating(pageId, job, clock.millis())) {
            return;
        }
        PageRecord page = pages.findById(pageId).orElse(null);
        if (page == null) {
            return;
        }
        // Channels in priority order: the first enabled channel that succeeds produces the cover.
        ImageSettings shared = settings.image();
        List<ImageChannel> channels = settings.enabledImageChannels();
        List<String> failures = new ArrayList<>();
        if (!shared.enabled()) {
            failures.add("Cover generation is disabled.");
        } else if (channels.isEmpty()) {
            failures.add("No cover channel is enabled.");
        }
        for (ImageChannel channel : channels) {
            ImageSettings config = shared.forChannel(channel);
            String key = null;
            try {
                String problem = config.readinessProblem();
                if (problem != null) {
                    throw new UpstreamException(problem);
                }
                ImageGenerator.GeneratedImage image = images.generate(config, coverPrompt(page, config));
                key = storage.save(page.token(), "cover-" + job + "." + image.format(), image.bytes());
                String previous = page.coverKey();
                if (pages.completeCover(pageId, job, key, clock.millis())) {
                    if (previous != null && !previous.equals(key)) {
                        storage.delete(previous);
                    }
                    log.info("cover_ready page={} job={} channel={} durationMs={}", pageId, job, channel.id(),
                            image.durationMs());
                } else {
                    storage.delete(key);
                }
                return;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                pages.failCover(pageId, job, "Generation was interrupted.", clock.millis());
                storage.delete(key);
                return;
            } catch (Exception exception) {
                String message = safeMessage(exception, "Cover generation failed.");
                log.warn("cover_channel_failed page={} job={} channel={} error={}", pageId, job, channel.id(), message);
                failures.add(channel.name() + ": " + message);
                storage.delete(key);
            }
        }
        String message = Text.truncate(String.join("；", failures), 500);
        log.warn("cover_failed page={} job={} error={}", pageId, job, message);
        pages.failCover(pageId, job, message, clock.millis());
    }

    void runAudio(long pageId, long job) {
        if (!pages.markAudioGenerating(pageId, job, clock.millis())) {
            return;
        }
        PageRecord page = pages.findById(pageId).orElse(null);
        if (page == null) {
            return;
        }
        // Channels in priority order: the first enabled channel that succeeds produces the narration.
        List<AudioChannel> channels = settings.enabledAudioChannels();
        List<String> failures = new ArrayList<>();
        if (channels.isEmpty()) {
            failures.add("Narration is disabled.");
        }
        for (AudioChannel channel : channels) {
            AudioSettings config = channel.settings();
            String key = null;
            try {
                String problem = config.readinessProblem();
                if (problem != null) {
                    throw new UpstreamException(problem);
                }
                Narration narration = narration(page, config.maxChars());
                AudioGenerator.GeneratedAudio audio = audios.generate(config, narration.text());
                key = storage.save(page.token(), "audio-" + job + "." + audio.format(), audio.bytes());
                String previous = page.audioKey();
                if (pages.completeAudio(pageId, job, key, audio.format(), narration.truncated(), clock.millis())) {
                    if (previous != null && !previous.equals(key)) {
                        storage.delete(previous);
                    }
                    log.info("audio_ready page={} job={} channel={} durationMs={} chars={}", pageId, job, channel.id(),
                            audio.durationMs(), narration.text().length());
                } else {
                    storage.delete(key);
                }
                return;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                pages.failAudio(pageId, job, "Generation was interrupted.", clock.millis());
                storage.delete(key);
                return;
            } catch (Exception exception) {
                String message = safeMessage(exception, "Narration failed.");
                log.warn("audio_channel_failed page={} job={} channel={} error={}", pageId, job, channel.id(), message);
                failures.add(channel.name() + ": " + message);
                storage.delete(key);
            }
        }
        String message = Text.truncate(String.join("；", failures), 500);
        log.warn("audio_failed page={} job={} error={}", pageId, job, message);
        pages.failAudio(pageId, job, message, clock.millis());
    }

    public static String coverPrompt(PageRecord page, ImageSettings config) {
        String excerpt = Text.truncate(MarkdownRenderer.toPlainText(page.markdown()), PROMPT_EXCERPT_CHARS);
        String style = config.stylePrompt();
        if (!Text.isBlank(page.imageStyle())) {
            style = style + "\n本篇额外要求：" + page.imageStyle().strip();
        }
        // Single pass so placeholder-like text inside values is never expanded.
        java.util.Map<String, String> values = java.util.Map.of(
                "title", page.title(),
                "subtitle", Text.isBlank(page.subtitle()) ? "（无）" : page.subtitle().strip(),
                "excerpt", excerpt,
                "style", style);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\{\\{(\\w+)}}").matcher(config.promptTemplate());
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(value == null ? matcher.group() : value));
        }
        matcher.appendTail(out);
        return out.toString().strip();
    }

    /** Title, subtitle and body as plain text, cut at a sentence boundary when over the limit. */
    public static Narration narration(PageRecord page, int maxChars) {
        StringBuilder text = new StringBuilder(page.title().strip());
        appendSentenceEnd(text);
        if (!Text.isBlank(page.subtitle())) {
            text.append('\n').append(page.subtitle().strip());
            appendSentenceEnd(text);
        }
        String body = MarkdownRenderer.toPlainText(page.markdown());
        if (!body.isEmpty()) {
            text.append('\n').append(body);
        }
        String full = text.toString().strip();
        if (full.length() <= maxChars) {
            return new Narration(full, false);
        }
        String cut = full.substring(0, maxChars);
        int boundary = -1;
        for (int i = cut.length() - 1; i >= maxChars / 2; i--) {
            if ("。！？!?；;\n".indexOf(cut.charAt(i)) >= 0) {
                boundary = i + 1;
                break;
            }
        }
        if (boundary > 0) {
            cut = cut.substring(0, boundary);
        }
        return new Narration(cut.strip(), true);
    }

    private static void appendSentenceEnd(StringBuilder text) {
        char last = text.length() == 0 ? '。' : text.charAt(text.length() - 1);
        if ("。！？!?.；;：:".indexOf(last) < 0) {
            text.append('。');
        }
    }

    private static String safeMessage(Exception exception, String fallback) {
        if (exception instanceof UpstreamException || exception instanceof IllegalArgumentException) {
            return Text.truncate(Text.orDefault(exception.getMessage(), fallback), 500);
        }
        return fallback + " (" + exception.getClass().getSimpleName() + ")";
    }

    public record Narration(String text, boolean truncated) {
    }
}
