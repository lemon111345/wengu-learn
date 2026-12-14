package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.knowledge.entity.AdoptionStatus;
import com.wengu.knowledge.entity.TemplateAdoption;
import com.wengu.knowledge.mapper.TemplateAdoptionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * 服务启动时，把上次运行留下的、还在判断官方题的标为失败，由用户重新发起（#144）。
 * 不自动重跑的原因、只部署一个实例的前提、关掉它的配置，都和 {@link ExtractionRecovery} 相同。
 */
@Component
@ConditionalOnBooleanProperty(name = "wengu.extraction.recover-on-startup", matchIfMissing = true)
public class TemplateAdoptionRecovery {

    private static final Logger log = LoggerFactory.getLogger(TemplateAdoptionRecovery.class);

    static final String INTERRUPTED = "服务重启，判断中断了，可以重试";

    private final TemplateAdoptionMapper adoptionMapper;
    private final Clock clock;

    public TemplateAdoptionRecovery(TemplateAdoptionMapper adoptionMapper, Clock clock) {
        this.adoptionMapper = adoptionMapper;
        this.clock = clock;
    }

    /** @return 标为失败的数量 */
    @EventListener(ApplicationReadyEvent.class)
    public int failInterrupted() {
        int count = adoptionMapper.update(new LambdaUpdateWrapper<TemplateAdoption>()
                .eq(TemplateAdoption::getStatus, AdoptionStatus.RUNNING)
                .set(TemplateAdoption::getStatus, AdoptionStatus.FAILED)
                .set(TemplateAdoption::getError, INTERRUPTED)
                .set(TemplateAdoption::getFinishedAt, Instant.now(clock)));
        if (count > 0) {
            log.warn("服务重启，{} 次未完成的官方题判断已标为失败", count);
        }
        return count;
    }
}
