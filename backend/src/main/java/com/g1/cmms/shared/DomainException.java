package com.g1.cmms.shared;

import java.net.URI;
import org.springframework.http.HttpStatus;

public abstract class DomainException extends RuntimeException {

    private final HttpStatus status;
    private final String title;
    private final URI type;

    protected DomainException(HttpStatus status, String title, String typeSlug, String message) {
        super(message);
        this.status = status;
        this.title = title;
        this.type = URI.create("https://g1-cmms.dev/problems/" + typeSlug);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public URI getType() {
        return type;
    }

    public static final class NotFoundException extends DomainException {
        public NotFoundException(String message) {
            super(HttpStatus.NOT_FOUND, "Resource Not Found", "not-found", message);
        }
    }

    public static final class ConflictException extends DomainException {
        public ConflictException(String message) {
            super(HttpStatus.CONFLICT, "Domain Conflict", "conflict", message);
        }
    }

    public static final class PreconditionFailedException extends DomainException {
        public PreconditionFailedException(String message) {
            super(HttpStatus.PRECONDITION_FAILED, "Precondition Failed", "precondition-failed", message);
        }
    }

    public static final class BadRequestException extends DomainException {
        public BadRequestException(String message) {
            super(HttpStatus.BAD_REQUEST, "Bad Request", "bad-request", message);
        }
    }

    public static final class ForbiddenException extends DomainException {
        public ForbiddenException(String message) {
            super(HttpStatus.FORBIDDEN, "Forbidden", "forbidden", message);
        }
    }
}
