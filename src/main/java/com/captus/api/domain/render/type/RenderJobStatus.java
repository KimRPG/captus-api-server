package com.captus.api.domain.render.type;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum RenderJobStatus {
    STARTING,
    RENDERING,
    SUBMISSION_UNKNOWN,
    SUCCEEDED,
    FAILED;

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    @JsonCreator
    public static RenderJobStatus from(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT).replace('-', '_'));
    }

    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED;
    }
}
