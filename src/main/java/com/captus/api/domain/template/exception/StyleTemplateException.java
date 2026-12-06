package com.captus.api.domain.template.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class StyleTemplateException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public StyleTemplateException(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public static StyleTemplateException invalid() {
        return new StyleTemplateException(HttpStatus.BAD_REQUEST, "invalid_style_template");
    }

    public static StyleTemplateException notFound() {
        return new StyleTemplateException(HttpStatus.NOT_FOUND, "style_template_not_found");
    }

    public static StyleTemplateException limitExceeded() {
        return new StyleTemplateException(HttpStatus.CONFLICT, "style_template_limit_exceeded");
    }

    public static StyleTemplateException versionExhausted() {
        return new StyleTemplateException(HttpStatus.CONFLICT, "style_template_version_exhausted");
    }
}
