package com.example.gmail;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

record Config(String jdbcUrl, String dbUser, String dbPassword, String apiKey,
              String model, Path clientSecrets, Path tokensDirectory, Duration pollInterval) {
    static Config fromEnvironment(Map<String, String> env) {
        long seconds = Long.parseLong(env.getOrDefault("POLL_SECONDS", "60"));
        if (seconds < 10) throw new IllegalArgumentException("POLL_SECONDS must be at least 10");
        return new Config(required(env, "DB_URL"), required(env, "DB_USER"),
                required(env, "DB_PASSWORD"), required(env, "OPENAI_API_KEY"),
                env.getOrDefault("OPENAI_MODEL", "gpt-4o-mini"),
                Path.of(env.getOrDefault("GOOGLE_CLIENT_SECRETS", "client_secret.json")),
                Path.of(env.getOrDefault("GOOGLE_TOKENS_DIR", ".credentials")),
                Duration.ofSeconds(seconds));
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }
}
