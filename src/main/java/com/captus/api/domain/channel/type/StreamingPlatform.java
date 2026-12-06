package com.captus.api.domain.channel.type;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Locale;

public enum StreamingPlatform {
    CHZZK,
    SOOP;

    @JsonCreator
    public static StreamingPlatform fromJson(String value) {
        return value == null ? null : valueOf(value.toUpperCase(Locale.ROOT));
    }
}
