package kr.ac.cnu.lsrs.config;

import kr.ac.cnu.lsrs.service.ReservationLifecycleService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;

/**
 * US-13 / US-11: 주기적으로 만료·노쇼 대상 예약을 스캔해 생명주기 전환을 트리거하는 스케줄러.
 * 기본값 기준 최초 3초 지연 후 1초 간격으로 실행되며, app.lifecycle.enabled=false로 비활성화할 수 있다.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.lifecycle.enabled", havingValue = "true", matchIfMissing = true)
public class NoShowScheduler {
    private final ReservationLifecycleService lifecycle;

    public NoShowScheduler(ReservationLifecycleService lifecycle) {
        this.lifecycle = lifecycle;
    }

    @Scheduled(fixedDelayString = "${app.lifecycle.interval-ms:1000}", initialDelayString = "${app.lifecycle.initial-delay-ms:3000}")
    public void processDueReservations() {
        lifecycle.processDueReservations();
    }
}