package com.captus.api.domain.template.controller;

import com.captus.api.domain.template.dto.StyleTemplateGenerationJobResponse;
import com.captus.api.domain.template.service.StyleTemplateGenerationJobService;
import com.captus.api.domain.template.service.StyleTemplateService;
import com.captus.api.global.security.AuthenticatedUser;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/style-templates")
@RequiredArgsConstructor
public class StyleTemplateController {

    private final StyleTemplateService service;
    private final StyleTemplateGenerationJobService generationJobs;

    @PostMapping(value = "/generate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<StyleTemplateGenerationJobResponse> generate(
            @RequestPart("image") MultipartFile image, @AuthenticationPrincipal AuthenticatedUser user) {
        var job = generationJobs.submit(user.id(), image);
        return ResponseEntity.accepted().location(URI.create("/api/style-templates/generations/" + job.jobId()))
                .cacheControl(CacheControl.noStore()).body(job);
    }

    @GetMapping("/generations/{jobId}")
    public ResponseEntity<StyleTemplateGenerationJobResponse> generation(
            @PathVariable UUID jobId, @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(generationJobs.find(user.id(), jobId));
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(user.id()));
    }

    @GetMapping("/{templateId}")
    public ResponseEntity<Map<String, Object>> template(
            @PathVariable String templateId, @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.find(user.id(), templateId));
    }

    @PutMapping("/{templateId}")
    public ResponseEntity<Map<String, Object>> save(
            @PathVariable String templateId,
            @RequestBody Map<String, Object> template,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.save(user.id(), templateId, template));
    }

    @DeleteMapping("/{templateId}")
    public ResponseEntity<Void> delete(
            @PathVariable String templateId, @AuthenticationPrincipal AuthenticatedUser user) {
        service.delete(user.id(), templateId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
