package com.captus.api.domain.collection.controller;

import com.captus.api.domain.collection.exception.ClipEditProjectStateException;
import com.captus.api.domain.collection.exception.CollectionActiveJobLimitExceededException;
import com.captus.api.domain.collection.exception.CollectionJobInProgressException;
import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import jakarta.persistence.EntityNotFoundException;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {CollectionController.class, CollectionV2Controller.class})
public class CollectionApiExceptionHandler {

    @ExceptionHandler(ClipEditProjectStateException.class)
    public ResponseEntity<Map<String, String>> editProjectState(
            ClipEditProjectStateException exception) {
        return ResponseEntity.status(exception.getStatus())
                .cacheControl(CacheControl.noStore())
                .body(Map.of("code", exception.getCode()));
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, String>> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", "not_found"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalidRequest() {
        return ResponseEntity.badRequest().body(Map.of("code", "invalid_request"));
    }

    @ExceptionHandler(InvalidClipEditProjectException.class)
    public ResponseEntity<Map<String, String>> invalidEditProject() {
        return ResponseEntity.badRequest().body(Map.of("code", "invalid_edit_project"));
    }

    @ExceptionHandler(CollectionActiveJobLimitExceededException.class)
    public ResponseEntity<Map<String, String>> activeJobLimitExceeded() {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("code", "active_job_limit_exceeded"));
    }

    @ExceptionHandler(CollectionJobInProgressException.class)
    public ResponseEntity<Map<String, String>> collectionJobInProgress() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore())
                .body(Map.of("code", "collection_job_in_progress"));
    }
}
