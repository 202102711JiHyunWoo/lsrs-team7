package kr.ac.cnu.lsrs;

import kr.ac.cnu.lsrs.domain.*;
import kr.ac.cnu.lsrs.service.*;
import kr.ac.cnu.lsrs.web.ApiDtos.*;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import static org.assertj.core.api.Assertions.*;

@Timeout(60)
class Sprint2ConcurrencyTest extends IntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired ReservationLifecycleWorker worker;
    private List<Boolean> compete(int count, IntFunction<Object> action) throws Exception {
        var pool=Executors.newFixedThreadPool(count);var ready=new CountDownLatch(count);var start=new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures=new ArrayList<>();
            for(int i=0;i<count;i++){final int index=i;futures.add(pool.submit(()->{
                ready.countDown();if(!start.await(10,TimeUnit.SECONDS))throw new IllegalStateException("barrier");
                try{action.apply(index);return true;}catch(BusinessException expected){return false;}
            }));}
            assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();start.countDown();
            var result=new ArrayList<Boolean>();for(var f:futures)result.add(f.get(30,TimeUnit.SECONDS));return result;
        } finally {start.countDown();pool.shutdownNow();pool.awaitTermination(10,TimeUnit.SECONDS);}
    }
    @RepeatedTest(3) void US13_tenWorkersProduceExactlyOneEventAndPenalty() throws Exception {
        var u=firstUser();var r=reservationService.reserve(u.getId(),currentRequest(seat(0)));
        clock.set(r.checkInDeadlineAt().plusSeconds(1));compete(10,i->worker.processOne(r.id()));
        assertThat(noShowEvents.count()).isEqualTo(1);assertThat(users.findById(u.getId()).orElseThrow().getNoShowCount()).isEqualTo(1);
        assertThat(reservations.findById(r.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
    }
    @RepeatedTest(3) void US13_checkInAndWorkerAtDeadlineKeepOneConsistentState() throws Exception {
        var u=firstUser();var seat=seat(0);var r=reservationService.reserve(u.getId(),currentRequest(seat));
        clock.set(r.checkInDeadlineAt());compete(2,i->i==0?worker.processOne(r.id()):checkInService.checkIn(u.getId(),r.id(),qr.token(seat.getCode())));
        assertThat(reservations.findById(r.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.CHECKED_IN);
        assertThat(noShowEvents.count()).isZero();
    }
    @RepeatedTest(3) void US13_checkInAndWorkerAfterDeadlineCannotBothSucceed() throws Exception {
        var u=firstUser();var seat=seat(0);var r=reservationService.reserve(u.getId(),currentRequest(seat));
        clock.set(r.checkInDeadlineAt().plusNanos(1));compete(2,i->i==0?worker.processOne(r.id()):checkInService.checkIn(u.getId(),r.id(),qr.token(seat.getCode())));
        assertThat(reservations.findById(r.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
        assertThat(noShowEvents.count()).isEqualTo(1);
    }
    @Test void US14_cumulativeNoShowTriggersRestrictionAndReleasesAtBoundary() {
        Instant base = Instant.parse("2026-11-14T01:00:00Z");
        AppUser student = new AppUser("202202580", "student-boundary@cnu.ac.kr", "hash", AppUser.Role.STUDENT, base);

        // 기준 횟수(3회) 미만 누적 시에는 예약 제한이 적용되지 않는다.
        student.recordNoShow(base, 3, 3);
        student.recordNoShow(base.plusSeconds(60), 3, 3);
        assertThat(student.getNoShowCount()).isEqualTo(2);
        assertThat(student.isRestricted(base.plusSeconds(60))).isFalse();

        // 3회 도달 시 3일(259200초) 제한이 설정되고, 해제 시각 직전까지 제한 상태가 유지된다.
        Instant thirdNoShowAt = base.plusSeconds(120);
        student.recordNoShow(thirdNoShowAt, 3, 3);
        Instant expectedUntil = thirdNoShowAt.plusSeconds(3 * 86400L);
        assertThat(student.getNoShowCount()).isEqualTo(3);
        assertThat(student.getRestrictedUntil()).isEqualTo(expectedUntil);
        assertThat(student.isRestricted(expectedUntil.minusSeconds(1))).isTrue();

        // 해제 시각(now >= restrictedUntil) 도달 시 즉시 해제된다.
        assertThat(student.isRestricted(expectedUntil)).isFalse();

        // 해제 후 재노쇼 발생 시 제한 기간이 새로 갱신된다.
        Instant reNoShowAt = expectedUntil.plusSeconds(60);
        student.recordNoShow(reNoShowAt, 3, 3);
        assertThat(student.getNoShowCount()).isEqualTo(4);
        assertThat(student.getRestrictedUntil()).isEqualTo(reNoShowAt.plusSeconds(3 * 86400L));
        assertThat(student.isRestricted(reNoShowAt)).isTrue();
    }
    @RepeatedTest(3) void US09_extensionAndNextReservationCannotOverlap() throws Exception {
        var first=firstUser();var second=secondUser();var seat=seat(0);
        var r=reservationService.reserve(first.getId(),currentRequest(seat));checkInService.checkIn(first.getId(),r.id(),qr.token(seat.getCode()));
        var next=request(seat,"2026-11-14T11:00:00+09:00","2026-11-14T12:00:00+09:00");
        var result=compete(2,i->i==0?reservationService.extend(first.getId(),r.id(),new ExtensionRequest(30)):reservationService.reserve(second.getId(),next));
        assertThat(result.stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
        var rows=reservations.findAll();
        if(rows.size()==2)assertThat(reservations.findById(r.id()).orElseThrow().getEndAt()).isEqualTo(r.endAt());
        else assertThat(rows.getFirst().getEndAt()).isEqualTo(r.endAt().plusSeconds(1800));
    }
    @RepeatedTest(3) void US11_expiryAndExtensionCannotResurrectFinishedUse() throws Exception {
        var u=firstUser();var seat=seat(0);var r=reservationService.reserve(u.getId(),currentRequest(seat));
        checkInService.checkIn(u.getId(),r.id(),qr.token(seat.getCode()));clock.set(r.endAt());
        compete(2,i->i==0?worker.processOne(r.id()):reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30)));
        assertThat(reservations.findById(r.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.COMPLETED);
        assertThat(noShowEvents.count()).isZero();
    }
    @Test void US15_twoAdministratorsCannotSaveSameVersionTwice() throws Exception {
        var first=admin();var second=user(null,"another-admin@example.test",AppUser.Role.ADMIN);
        var req=new PolicyUpdateRequest(PolicyVersion.Mode.NORMAL,1L,120,90,5,2,1);
        var result=compete(2,i->policies.update(i==0?first.getId():second.getId(),req));
        assertThat(result.stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
        assertThat(policyRows.count()).isEqualTo(2);
    }
}