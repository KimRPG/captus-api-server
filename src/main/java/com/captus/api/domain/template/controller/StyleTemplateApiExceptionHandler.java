package com.captus.api.domain.template.controller;

import com.captus.api.domain.template.exception.StyleTemplateException;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice(assignableTypes = StyleTemplateController.class)
public class StyleTemplateApiExceptionHandler {

    @ExceptionHandler(StyleTemplateException.class)
    public ResponseEntity<Map<String, String>> styleTemplate(StyleTemplateException exception) {
        return error(exception.getStatus(), exception.getCode());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "invalid_style_template");
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, String>> missingImage() {
        return error(HttpStatus.BAD_REQUEST, "invalid_style_template_image");
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(Map.of("code", code));
    }
}
