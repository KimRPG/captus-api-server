package com.captus.api.domain.template.service;

import com.captus.api.domain.template.exception.StyleTemplateException;
import com.captus.api.domain.template.repository.StyleTemplateGenerationJobRepository;
import com.captus.api.domain.template.repository.StyleTemplateGenerationJobRepository.Work;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class StyleTemplateGenerationWorker {

    private final StyleTemplateGenerationJobRepository jobs;
    private final StyleTemplateGenerationService generator;
    private final Clock clock;
    private final ThreadPoolTaskExecutor executor;

    public StyleTemplateGenerationWorker(StyleTemplateGenerationJobRepository jobs,
            StyleTemplateGenerationService generator, Clock clock,
            @Qualifier("styleTemplateGenerationExecutor") ThreadPoolTaskExecutor executor) {
        this.jobs = jobs;
        this.generator = generator;
        this.clock = clock;
        this.executor = executor;
    }

    @Scheduled(fixedDelayString = "${app.style-template.generation.poll-interval:2s}",
            initialDelayString = "${app.style-template.generation.poll-interval:2s}",
            scheduler = "styleTemplateGenerationScheduler")
    public void dispatch() {
        jobs.expire(clock.instant());
        int idle = executor.getMaxPoolSize() - executor.getActiveCount();
        for (Work work : jobs.claim(idle, clock.instant())) {
            try {
                executor.execute(() -> run(work));
            } catch (TaskRejectedException exception) {
                jobs.release(work.jobId(), clock.instant());
            }
        }
    }

    private void run(Work work) {
        try {
            jobs.complete(work.jobId(), generator.generate(work.image()), clock.instant());
        } catch (StyleTemplateException exception) {
            jobs.fail(work.jobId(), exception.getCode(), clock.instant());
        } catch (RuntimeException exception) {
            // Never log provider payloads or image data.
            log.warn("Style template generation failed: jobId={}, error={}",
                    work.jobId(), exception.getClass().getSimpleName());
            jobs.fail(work.jobId(), "style_template_generation_failed", clock.instant());
        }
    }
}
