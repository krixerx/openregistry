package com.openregistry.backend.notifications;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on the settings and the scheduled jobs of the notifications. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(StreamSettings.class)
class NotificationsConfiguration {}
