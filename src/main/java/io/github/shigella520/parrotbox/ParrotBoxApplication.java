package io.github.shigella520.parrotbox;

import io.github.shigella520.parrotbox.config.ParrotBoxProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(ParrotBoxProperties.class)
public class ParrotBoxApplication {
    public static void main(String[] args) {
        SpringApplication.run(ParrotBoxApplication.class, args);
    }
}
