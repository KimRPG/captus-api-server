package com.captus.api.domain.collection.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class ClipEditProjectStateException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ClipEditProjectStateException(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public static ClipEditProjectStateException versionUnavailable() {
        return new ClipEditProjectStateException(
                HttpStatus.CONFLICT, "edit_project_version_unavailable");
    }
}
