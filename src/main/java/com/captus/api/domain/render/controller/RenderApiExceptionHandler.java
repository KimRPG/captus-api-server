package com.captus.api.domain.render.controller;

import com.captus.api.domain.render.exception.RenderJobException;
import jakarta.persistence.EntityNotFoundException;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {RenderController.class, RenderInternalController.class})
public class RenderApiExceptionHandler {

    @ExceptionHandler(RenderJobException.class)
    public ResponseEntity<Map<String, String>> render(RenderJobException exception) {
        return error(exception.getStatus(), exception.getCode(), exception.getMessage());
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, String>> notFound() {
        return error(404, "RENDER_NOT_FOUND", "내보내기 작업을 찾을 수 없어요.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalid() {
        return error(400, "INVALID_RENDER_REQUEST", "내보내기 요청 형식을 확인해 주세요.");
    }

    private ResponseEntity<Map<String, String>> error(int status, String code, String message) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .body(Map.of("code", code, "message", message));
    }
}
