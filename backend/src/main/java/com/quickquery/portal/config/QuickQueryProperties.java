package com.quickquery.portal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "quickquery")
public record QuickQueryProperties(
    String jwtSecret,
    long tokenTtlSeconds,
    String uploadDir,
    String geminiApiKey,
    String geminiModel,
    String ollamaUrl,
    String ollamaModel,
    String geminiEmbeddingModel,
    String ollamaEmbeddingModel,
    String corsOrigins
) {}
