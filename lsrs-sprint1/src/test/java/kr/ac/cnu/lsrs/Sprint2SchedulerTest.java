package kr.ac.cnu.lsrs;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import kr.ac.cnu.lsrs.domain.Reservation;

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

    @Test void US13_realScheduledJobRemainsIdempotentOnRepeatedTicks() throws Exception {
        var u=firstUser();var r=reservationService.reserve(u.getId(),currentRequest(seat(0)));
        clock.advance(Duration.ofMinutes(16));
        awaitState(r.id(),Reservation.Status.AUTO_CANCELLED);

        // 스케줄러가 여러 번 재실행되어도 노쇼 횟수와 이벤트가 중복 적재되지 않아야 한다.
        Thread.sleep(200);
        assertThat(reservations.findById(r.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
        assertThat(users.findById(u.getId()).orElseThrow().getNoShowCount()).isEqualTo(1);
        assertThat(noShowEvents.count()).isEqualTo(1);
    }

    @Test void US11_realScheduledJobCompletesWithoutManualTrigger() throws Exception {
        var u=firstUser();var seat=seat(0);var r=reservationService.reserve(u.getId(),currentRequest(seat));
        checkInService.checkIn(u.getId(),r.id(),qr.token(seat.getCode()));
        clock.set(r.endAt());awaitState(r.id(),Reservation.Status.COMPLETED);
        assertThat(users.findById(u.getId()).orElseThrow().getNoShowCount()).isZero();
    }

    @Test
    void US11_expiryPreservesNextStudentsReservation() throws Exception {
        var firstStudent = firstUser();
        var nextStudent = secondUser();
        var targetSeat = seat(0);

        // 첫 학생: 10:00~11:00 예약 후 체크인
        var firstReservation = reservationService.reserve(
                firstStudent.getId(),
                currentRequest(targetSeat)
        );

        checkInService.checkIn(
                firstStudent.getId(),
                firstReservation.id(),
                qr.token(targetSeat.getCode())
        );

        // 다음 학생: 같은 좌석을 11:00~12:00 예약
        var nextReservation = reservationService.reserve(
                nextStudent.getId(),
                request(
                        targetSeat,
                        "2026-11-14T11:00:00+09:00",
                        "2026-11-14T12:00:00+09:00"
                )
        );

        // 테스트 시각을 첫 예약의 종료 시각으로 이동
        clock.set(firstReservation.endAt());

        // 실제 스케줄러가 자동 종료할 때까지 대기
        awaitState(firstReservation.id(), Reservation.Status.COMPLETED);

        var completed = reservations.findById(firstReservation.id())
                .orElseThrow();

        var following = reservations.findById(nextReservation.id())
                .orElseThrow();

        // 첫 예약은 예정된 종료 시각에 완료
        assertThat(completed.getCompletedAt())
                .isEqualTo(firstReservation.endAt());

        // 다음 예약의 상태와 시간은 유지
        assertThat(following.getStatus())
                .isEqualTo(Reservation.Status.RESERVED);

        assertThat(following.getStartAt())
                .isEqualTo(nextReservation.startAt());

        assertThat(following.getEndAt())
                .isEqualTo(nextReservation.endAt());

        // 정상 이용 종료로 노쇼가 증가하지 않아야 함
        assertThat(users.findById(firstStudent.getId())
                .orElseThrow().getNoShowCount()).isZero();

        assertThat(users.findById(nextStudent.getId())
                .orElseThrow().getNoShowCount()).isZero();

        assertThat(noShowEvents.count()).isZero();

        // 다음 시간대의 좌석도 '예약 가능'이 아닌 '내 예약'으로 표시
        var response = read(
                "/api/seats?date=2026-11-14&start=11:00&end=12:00",
                token(nextStudent)
        );

        assertThat(response.andReturn().getResponse().getStatus())
                .isEqualTo(200);

        var body = content(response);

        assertThat(value(body, "$.seats[0].displayStatus"))
                .isEqualTo("MINE");

        assertThat(value(body, "$.seats[0].available"))
                .isEqualTo("false");
    }

}