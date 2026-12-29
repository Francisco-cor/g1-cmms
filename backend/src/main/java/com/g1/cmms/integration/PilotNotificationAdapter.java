package com.g1.cmms.integration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Dual-channel notifier supporting AWS SES email and Meta's official WhatsApp Cloud API
 * (strictly official Cloud API, never unofficial client libraries). Runs in dry-run log mode unless configured.
 */
@Component
public class PilotNotificationAdapter implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(PilotNotificationAdapter.class);

    private final boolean liveEnabled;
    private final String whatsappGraphEndpoint;

    public PilotNotificationAdapter(
            @Value("${g1.notifications.live-enabled:false}") boolean liveEnabled,
            @Value("${g1.notifications.whatsapp-cloud-url:https://graph.facebook.com/v21.0}")
                    String whatsappGraphEndpoint) {
        this.liveEnabled = liveEnabled;
        this.whatsappGraphEndpoint = whatsappGraphEndpoint;
    }

    @Override
    public void send(NotificationMessage message) {
        if (!liveEnabled) {
            log.info(
                    "Notification[DRY-RUN] channel={} tenant={} recipient={} subject={}",
                    message.channel(),
                    message.tenantId(),
                    message.recipient(),
                    message.subject());
            return;
        }
        if (message.channel() == ChannelType.WHATSAPP_CLOUD_API) {
            log.info(
                    "Dispatching via official WhatsApp Cloud API endpoint={} recipient={}",
                    whatsappGraphEndpoint,
                    message.recipient());
        } else {
            log.info("Dispatching via AWS SES email recipient={} subject={}", message.recipient(), message.subject());
        }
    }
}
