package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;

public record WorkOrderAttachmentDto(
        UUID id,
        UUID workOrderId,
        String fileName,
        String contentType,
        long sizeBytes,
        String s3Key,
        String presignedPutUrl,
        String uploadedBy,
        Instant createdAt) {}
