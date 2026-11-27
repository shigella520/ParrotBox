package io.github.shigella520.parrotbox.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class AppConfig {
    public static final int GENERATION_QUEUE_CAPACITY = 200;

    @Bean
    public Path dataDirectory(ParrotBoxProperties properties) {
        Path root = Path.of(properties.getDataDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root.resolve("assets"));
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot create data directory " + root, exception);
        }
        return root;
    }

    @Bean(destroyMethod = "close")
    public DataSource dataSource(Path dataDirectory) {
        HikariConfig config = new HikariConfig();
        config.setDriverClassName("org.sqlite.JDBC");
        config.setJdbcUrl("jdbc:sqlite:" + dataDirectory.resolve("parrotbox.db")
                + "?journal_mode=WAL&busy_timeout=10000&synchronous=NORMAL");
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        config.setPoolName("parrotbox-sqlite");
        return new HikariDataSource(config);
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** Upstream calls never follow redirects automatically; downloads validate each hop themselves. */
    @Bean
    public HttpClient httpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ExecutorService generationExecutor(ParrotBoxProperties properties) {
        int threads = Math.max(1, properties.getWorkerThreads());
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(GENERATION_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "generation-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
    }
}
