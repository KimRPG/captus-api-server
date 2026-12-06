package com.captus.api.domain.render.exception;

import lombok.Getter;

@Getter
public class RenderJobException extends RuntimeException {

    private final int status;
    private final String code;

    public RenderJobException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
