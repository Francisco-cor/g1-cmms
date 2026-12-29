package com.g1.cmms.integration;

import java.util.UUID;

/** Outbound notification port for F5 pilot alerts (AWS SES email + official WhatsApp Cloud API). */
public interface NotificationChannel {

    record NotificationMessage(UUID tenantId, String recipient, String subject, String body, ChannelType channel) {}

    enum ChannelType {
        EMAIL_SES,
        WHATSAPP_CLOUD_API
    }

    void send(NotificationMessage message);
}
