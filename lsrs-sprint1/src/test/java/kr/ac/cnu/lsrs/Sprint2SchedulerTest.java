package kr.ac.cnu.lsrs;

import kr.ac.cnu.lsrs.domain.Reservation;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import java.time.Duration;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"app.lifecycle.enabled=true", "app.lifecycle.interval-ms=50", "app.lifecycle.initial-delay-ms=100",
        "spring.datasource.url=jdbc:h2:mem:scheduler-tests;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class Sprint2SchedulerTest extends IntegrationSupport {
    private void awaitState(long id, Reservation.Status state) throws Exception {
        long deadline=System.nanoTime()+Duration.ofSeconds(5).toNanos();
        while(System.nanoTime()<deadline){
            if(reservations.findById(id).orElseThrow().getStatus()==state)return;
            Thread.sleep(20);
        }
        assertThat(reservations.findById(id).orElseThrow().getStatus()).isEqualTo(state);
    }
    @Test void US13_realScheduledJobCancelsWithoutManualTrigger() throws Exception {
        var u=firstUser();var r=reservationService.reserve(u.getId(),currentRequest(seat(0)));
        clock.advance(Duration.ofMinutes(16));awaitState(r.id(),Reservation.Status.AUTO_CANCELLED);
        assertThat(users.findById(u.getId()).orElseThrow().getNoShowCount()).isEqualTo(1);
        assertThat(noShowEvents.count()).isEqualTo(1);
    }
    @Test void US11_realScheduledJobCompletesWithoutManualTrigger() throws Exception {
        var u=firstUser();var seat=seat(0);var r=reservationService.reserve(u.getId(),currentRequest(seat));
        checkInService.checkIn(u.getId(),r.id(),qr.token(seat.getCode()));
        clock.set(r.endAt());awaitState(r.id(),Reservation.Status.COMPLETED);
        assertThat(users.findById(u.getId()).orElseThrow().getNoShowCount()).isZero();
    }
}
