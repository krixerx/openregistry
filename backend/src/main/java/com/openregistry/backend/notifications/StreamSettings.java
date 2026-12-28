package com.openregistry.backend.notifications;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The limits of the change streams. */
@ConfigurationProperties("app.notifications.stream")
public record StreamSettings(Duration heartbeat, Duration maxAge, int maxPerUser, int maxTotal) {}
