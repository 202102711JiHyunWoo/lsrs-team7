package kr.ac.cnu.lsrs.config;

import kr.ac.cnu.lsrs.service.ReservationLifecycleService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.lifecycle.enabled", havingValue = "true", matchIfMissing = true)
public class NoShowScheduler {
    private final ReservationLifecycleService lifecycle;
    public NoShowScheduler(ReservationLifecycleService lifecycle) { this.lifecycle = lifecycle; }
    @Scheduled(fixedDelayString = "${app.lifecycle.interval-ms:1000}", initialDelayString = "${app.lifecycle.initial-delay-ms:3000}")
    public void processDueReservations() { lifecycle.processDueReservations(); }
}
