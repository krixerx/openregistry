package com.openregistry.backend.notifications;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits of the change streams ({@code app.notifications.stream} in application.yaml). */
@ConfigurationProperties("app.notifications.stream")
public record StreamSettings(Duration heartbeat, Duration maxAge, int maxPerUser, int maxTotal) {}
