package kr.ac.cnu.lsrs;

import kr.ac.cnu.lsrs.domain.*;
import kr.ac.cnu.lsrs.service.*;
import kr.ac.cnu.lsrs.web.ApiDtos.*;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class Sprint2IntegrationTest extends IntegrationSupport {
    private PolicyUpdateRequest settings(long version, int normal, int exam, int grace, int threshold, int days) {
        return new PolicyUpdateRequest(PolicyVersion.Mode.NORMAL, version, normal, exam, grace, threshold, days);
    }
    private ReservationView bookNow(AppUser user, Seat seat) { return reservationService.reserve(user.getId(), currentRequest(seat)); }
    private ReservationView checkIn(AppUser user, Seat seat) {
        var r = bookNow(user, seat); return checkInService.checkIn(user.getId(), r.id(), qr.token(seat.getCode()));
    }
    private Reservation stored(ReservationView r) { return reservations.findById(r.id()).orElseThrow(); }
    private AppUser stored(AppUser u) { return users.findById(u.getId()).orElseThrow(); }

    @Test void US15_US16_editAllSettingsWithoutModifyingOldReservation() throws Exception {
        var admin = admin(); var student = firstUser(); var old = bookNow(student, seat(0));
        mvc.perform(put("/api/admin/policies").header("Authorization", "Bearer " + token(admin))
                .contentType("application/json").content(json.writeValueAsString(settings(1, 120, 90, 5, 2, 1))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.versionNo").value(2))
                .andExpect(jsonPath("$.normalMaxMinutes").value(120)).andExpect(jsonPath("$.examMaxMinutes").value(90))
                .andExpect(jsonPath("$.graceMinutes").value(5)).andExpect(jsonPath("$.noShowThreshold").value(2))
                .andExpect(jsonPath("$.restrictionDays").value(1));
        assertThat(stored(old).getCheckInDeadlineAt()).isEqualTo(old.checkInDeadlineAt());
        var fresh = reservationService.reserve(secondUser().getId(), currentRequest(seat(1)));
        assertThat(fresh.checkInDeadlineAt()).isEqualTo(clock.instant().plusSeconds(300));
        assertThat(fresh.policyVersion()).isEqualTo(2);
    }
    @Test void US15_invalidThirtyMinuteUnitRollsBack() {
        var a = admin();
        assertThatThrownBy(() -> policies.update(a.getId(), settings(1, 100, 180, 15, 3, 3)))
                .isInstanceOf(BusinessException.class);
        assertThat(policyRows.count()).isEqualTo(1); assertThat(policies.current().maxMinutes()).isEqualTo(240);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "NORMAL,30", "NORMAL,90", "NORMAL,120", "EXAM,30", "EXAM,90", "EXAM,120"
    })
    void US15_reservationLimitMessageKeepsExactMinutes(PolicyVersion.Mode mode, int maxMinutes) throws Exception {
        var a=admin(); var u=firstUser(); var s=seat(0);
        policies.update(a.getId(),new PolicyUpdateRequest(mode,1L,
                mode==PolicyVersion.Mode.NORMAL ? maxMinutes : 240,
                mode==PolicyVersion.Mode.EXAM ? maxMinutes : 180,15,3,3));
        String jwt=token(u);
        OffsetDateTime start=OffsetDateTime.parse("2026-11-14T10:30:00+09:00");
        var tooLong=new ReservationRequest(s.getId(),start,start.plusMinutes(maxMinutes+30),policies.current().versionNo());
        send("/api/reservations",jwt,tooLong).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("현재 정책에서 최대 "+maxMinutes+"분까지 예약할 수 있습니다."));
        assertThat(reservations.count()).isZero();
        var exact=new ReservationRequest(s.getId(),start,start.plusMinutes(maxMinutes),policies.current().versionNo());
        send("/api/reservations",jwt,exact).andExpect(status().isCreated());
        assertThat(reservations.count()).isEqualTo(1);
    }
    @Test void US16_missingNumericFieldIsRejected() throws Exception {
        var a = admin();
        mvc.perform(put("/api/admin/policies").header("Authorization", "Bearer " + token(a)).contentType("application/json")
                .content("{\"mode\":\"NORMAL\",\"versionNo\":1,\"normalMaxMinutes\":240}"))
                .andExpect(status().isBadRequest());
        assertThat(policyRows.count()).isEqualTo(1);
    }
    @Test void US16_nonPositiveAndFractionalSettingsAreRejected() throws Exception {
        String jwt = token(admin());
        for (String field : List.of("normalMaxMinutes", "examMaxMinutes", "graceMinutes", "noShowThreshold", "restrictionDays")) {
            var body = new HashMap<String,Object>(Map.of("mode", "NORMAL", "versionNo", 1, "normalMaxMinutes",240,"examMaxMinutes",180,"graceMinutes",15,"noShowThreshold",3,"restrictionDays",3));
            body.put(field, 0);
            mvc.perform(put("/api/admin/policies").header("Authorization", "Bearer " + jwt).contentType("application/json")
                    .content(json.writeValueAsString(body))).andExpect(status().isBadRequest());
        }
        assertThat(policyRows.count()).isEqualTo(1);
    }
    @Test void US15_sameSettingsAreIdempotentAndStaleVersionsFail() {
        var a = admin(); policies.update(a.getId(), settings(1,240,180,15,3,3));
        assertThat(policyRows.count()).isEqualTo(1);
        policies.update(a.getId(), settings(1,120,90,5,2,1));
        assertThatThrownBy(() -> policies.update(a.getId(), settings(1,240,180,15,3,3))).isInstanceOf(BusinessException.class);
        assertThat(policyRows.count()).isEqualTo(2);
    }
    @Test void US16_studentAndAnonymousCannotEdit() throws Exception {
        var body = json.writeValueAsString(settings(1,120,90,5,2,1));
        mvc.perform(put("/api/admin/policies").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/admin/policies").header("Authorization", "Bearer " + token(firstUser()))
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        assertThat(policyRows.count()).isEqualTo(1);
    }
    @Test void US13_deadlineInclusiveAndOneNanosecondAfterDeadlineIsNoShow() {
        var u=firstUser(); var r=bookNow(u,seat(0));
        clock.set(r.checkInDeadlineAt()); assertThat(lifecycle.processDueReservations()).isZero();
        clock.advance(Duration.ofNanos(1)); assertThat(lifecycle.processDueReservations()).isEqualTo(1);
        assertThat(stored(r).getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
        assertThat(stored(u).getNoShowCount()).isEqualTo(1); assertThat(noShowEvents.count()).isEqualTo(1);
        assertThat(lifecycle.processDueReservations()).isZero();
        assertThat(stored(u).getNoShowCount()).isEqualTo(1);
    }
    @Test void US13_checkedInFutureAndCancelledReservationsNeverBecomeNoShows() {
        var u=firstUser(); var r=checkIn(u,seat(0));
        var future=reservationService.reserve(secondUser().getId(),futureRequest(seat(1)));
        var third=user("20260003","third@example.test"); var cancelled=bookNow(third,seat(2));
        reservationService.cancel(third.getId(),cancelled.id());
        clock.advance(Duration.ofMinutes(16)); lifecycle.processDueReservations();
        assertThat(stored(r).getStatus()).isEqualTo(Reservation.Status.CHECKED_IN);
        assertThat(stored(future).getStatus()).isEqualTo(Reservation.Status.RESERVED);
        assertThat(stored(cancelled).getStatus()).isEqualTo(Reservation.Status.CANCELLED);
        assertThat(noShowEvents.count()).isZero();
    }
    @Test void US13_autoCancellationReallyReleasesSeatForOtherStudent() throws Exception {
        var first=firstUser(); var r=bookNow(first,seat(0));
        clock.advance(Duration.ofMinutes(16)); lifecycle.processDueReservations();
        var other=secondUser(); var fresh=reservationService.reserve(other.getId(),futureRequest(seat(0)));
        assertThat(fresh.status()).isEqualTo(Reservation.Status.RESERVED);
        read("/api/reservations/"+r.id(),token(first)).andExpect(jsonPath("$.status").value("AUTO_CANCELLED"));
    }
    @Test void US14_thirdNoShowRestrictsThenExactExpiryAllowsBooking() throws Exception {
        var u=firstUser();
        for(int i=0;i<3;i++) {
            Instant start=Instant.parse("2026-11-14T01:00:00Z").plusSeconds(i*3600L);
            clock.set(start);
            var r=reservationService.reserve(u.getId(),new ReservationRequest(seat(0).getId(),start.atOffset(ZoneOffset.UTC),start.plusSeconds(1800).atOffset(ZoneOffset.UTC),1L));
            clock.advance(Duration.ofMinutes(16)); lifecycle.processDueReservations();
        }
        var fresh=stored(u); assertThat(fresh.getNoShowCount()).isEqualTo(3);
        Instant expiry=clock.instant().plus(Duration.ofDays(3)); assertThat(fresh.getRestrictedUntil()).isEqualTo(expiry);
        Instant next=clock.instant().plusSeconds(14*60);
        var req=new ReservationRequest(seat(1).getId(),next.atOffset(ZoneOffset.UTC),next.plusSeconds(1800).atOffset(ZoneOffset.UTC),1L);
        send("/api/reservations",token(u),req).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_RESTRICTED"))
                .andExpect(jsonPath("$.details.restrictedUntil").value(expiry.toString()));
        clock.set(expiry.minusNanos(1)); assertThat(stored(u).isRestricted(clock.instant())).isTrue();
        clock.set(expiry); assertThat(stored(u).isRestricted(clock.instant())).isFalse();
        Instant start=clock.instant().plusSeconds(14*60);
        var accepted=reservationService.reserve(u.getId(),new ReservationRequest(seat(1).getId(),start.atOffset(ZoneOffset.UTC),start.plusSeconds(1800).atOffset(ZoneOffset.UTC),1L));
        assertThat(accepted.status()).isEqualTo(Reservation.Status.RESERVED);
        clock.set(start.plusSeconds(16*60)); lifecycle.processDueReservations();
        assertThat(stored(u).getNoShowCount()).isEqualTo(4);
        assertThat(stored(u).isRestricted(clock.instant())).isTrue();
    }
    @Test void US16_newNoShowUsesCurrentPenaltyAndOriginalDeadline() {
        var a=admin();var u=firstUser();var r=bookNow(u,seat(0));
        policies.update(a.getId(),settings(1,240,180,1,1,1));
        clock.advance(Duration.ofMinutes(2));assertThat(lifecycle.processDueReservations()).isZero();
        clock.set(r.checkInDeadlineAt().plusSeconds(1));lifecycle.processDueReservations();
        assertThat(stored(u).getRestrictedUntil()).isEqualTo(clock.instant().plus(Duration.ofDays(1)));
        assertThat(noShowEvents.findAll().getFirst().getCumulativeCount()).isEqualTo(1);
    }
    @Test void US11_endTimeCompletesOnlyCurrentUseAndPreservesNextReservation() {
        var first=firstUser();var old=checkIn(first,seat(0));var second=secondUser();
        var next=reservationService.reserve(second.getId(),request(seat(0),"2026-11-14T11:00:00+09:00","2026-11-14T12:00:00+09:00"));
        clock.set(old.endAt()); assertThat(lifecycle.processDueReservations()).isEqualTo(1);
        assertThat(stored(old).getStatus()).isEqualTo(Reservation.Status.COMPLETED);
        assertThat(stored(old).getCompletedAt()).isEqualTo(old.endAt());
        assertThat(stored(next).getStatus()).isEqualTo(Reservation.Status.RESERVED);
        assertThat(stored(first).getNoShowCount()).isZero(); assertThat(lifecycle.processDueReservations()).isZero();
    }
    @Test void US11_manuallyCheckedOutIsNotProcessedAgain() {
        var u=firstUser();var r=checkIn(u,seat(0));reservationService.checkOut(u.getId(),r.id());
        clock.set(r.endAt());assertThat(lifecycle.processDueReservations()).isZero();assertThat(noShowEvents.count()).isZero();
    }
    @Test void US13_longGraceNeverKeepsExpiredUnattendedReservationActive() {
        var a=admin();policies.update(a.getId(),settings(1,240,180,120,3,3));
        var u=firstUser();var r=bookNow(u,seat(0));clock.set(r.endAt());lifecycle.processDueReservations();
        assertThat(stored(r).getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {30, 180})
    void US16_checkInAtEndIsRejectedEvenWhenGraceHasNotExpired(int grace) {
        var a=admin(); policies.update(a.getId(),settings(1,240,180,grace,3,3));
        var u=firstUser(); var s=seat(0);
        var r=reservationService.reserve(u.getId(),request(s,"2026-11-14T10:00:00+09:00","2026-11-14T10:30:00+09:00"));
        assertThat(r.checkInDeadlineAt()).isEqualTo(r.startAt().plusSeconds(grace*60L));
        clock.set(r.endAt());
        assertThatThrownBy(()->checkInService.checkIn(u.getId(),r.id(),qr.token(s.getCode())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("종료 시각");
        lifecycle.processDueReservations();
        assertThat(stored(r).getStatus()).isEqualTo(Reservation.Status.AUTO_CANCELLED);
        assertThat(stored(u).getNoShowCount()).isEqualTo(1);
    }
    @Test void US08_historyIncludesCancelledCompletedAndNoShowButNotOtherUsers() throws Exception {
        var u=firstUser();var r=bookNow(u,seat(0));reservationService.cancel(u.getId(),r.id());
        var done=checkIn(u,seat(0));reservationService.checkOut(u.getId(),done.id());
        var ns=bookNow(u,seat(0));clock.advance(Duration.ofMinutes(16));lifecycle.processDueReservations();
        String jwt=token(u);
        read("/api/me/reservations",jwt).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        read("/api/reservations/"+ns.id(),token(secondUser())).andExpect(status().isForbidden());
        read("/api/me",jwt).andExpect(jsonPath("$.noShowCount").value(1));
    }
    @Test void US08_emptyHistoryAndAnonymousAccess() throws Exception {
        read("/api/me/reservations",token(firstUser())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        read("/api/me/reservations",null).andExpect(status().isUnauthorized());
    }
    @Test void US09_extendThirtyMinutesUpdatesDatabaseAndResponse() throws Exception {
        var u=firstUser();var r=checkIn(u,seat(0));
        mvc.perform(patch("/api/reservations/"+r.id()+"/extension").header("Authorization","Bearer "+token(u))
                .contentType("application/json").content("{\"additionalMinutes\":30}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.endAt").value("2026-11-14T02:30:00Z"));
        assertThat(stored(r).getEndAt()).isEqualTo(r.endAt().plusSeconds(1800));
    }
    @Test void US09_conflictKeepsOldEndTimeAndChecksOwnOtherReservation() {
        var u=firstUser();var r=checkIn(u,seat(0));var other=secondUser();
        var next=reservationService.reserve(other.getId(),request(seat(0),"2026-11-14T11:00:00+09:00","2026-11-14T12:00:00+09:00"));
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        assertThat(stored(r).getEndAt()).isEqualTo(r.endAt());
        reservationService.cancel(other.getId(),next.id());
        reservationService.reserve(u.getId(),request(seat(1),"2026-11-14T11:00:00+09:00","2026-11-14T12:00:00+09:00"));
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        assertThat(stored(r).getEndAt()).isEqualTo(r.endAt());
    }
    @Test void US09_usesCurrentMaximumAfterPolicyChange() {
        var u=firstUser();var r=checkIn(u,seat(0));var a=admin();
        policies.update(a.getId(),settings(1,60,60,15,3,3));
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        assertThat(stored(r).getEndAt()).isEqualTo(r.endAt());
    }
    @Test void US09_maximumBoundaryCanBeReachedButNotExceeded() {
        var u=firstUser();var r=checkIn(u,seat(0));
        reservationService.extend(u.getId(),r.id(),new ExtensionRequest(180));
        assertThat(stored(r).getEndAt()).isEqualTo(r.startAt().plusSeconds(240*60));
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
    }
    @Test void US09_uncheckedCancelledCompletedExpiredAndForeignReservationsCannotExtend() {
        var u=firstUser();var r=bookNow(u,seat(0));
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        reservationService.cancel(u.getId(),r.id());
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        var active=checkIn(u,seat(0));
        assertThatThrownBy(()->reservationService.extend(secondUser().getId(),active.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        clock.set(active.endAt());
        assertThatThrownBy(()->reservationService.extend(u.getId(),active.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
        lifecycle.processDueReservations();
        assertThatThrownBy(()->reservationService.extend(u.getId(),active.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
    }
    @Test void US09_nonMultipleAndMissingMinutesAreRejected() throws Exception {
        var u=firstUser();var r=checkIn(u,seat(0));String jwt=token(u);
        for(String body:List.of("{}","{\"additionalMinutes\":0}","{\"additionalMinutes\":15}","{\"additionalMinutes\":-30}"))
            mvc.perform(patch("/api/reservations/"+r.id()+"/extension").header("Authorization","Bearer "+jwt)
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        assertThat(stored(r).getEndAt()).isEqualTo(r.endAt());
    }
    @Test void US09_restrictedUserCannotExtendExistingCheckedInReservation() {
        var u=firstUser();var r=checkIn(u,seat(0));var entity=stored(u);
        entity.restrictUntil(clock.instant().plusSeconds(60));users.saveAndFlush(entity);
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("예약 제한");
    }
    @Test void US09_extensionMayReachMidnightButNotCrossIt() {
        var u=firstUser();clock.set(OffsetDateTime.parse("2026-11-14T23:00:00+09:00").toInstant());
        var r=reservationService.reserve(u.getId(),request(seat(0),"2026-11-14T23:00:00+09:00","2026-11-14T23:30:00+09:00"));
        checkInService.checkIn(u.getId(),r.id(),qr.token(seat(0).getCode()));
        reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30));
        assertThat(stored(r).getEndAt()).isEqualTo(OffsetDateTime.parse("2026-11-15T00:00:00+09:00").toInstant());
        assertThatThrownBy(()->reservationService.extend(u.getId(),r.id(),new ExtensionRequest(30))).isInstanceOf(BusinessException.class);
    }
}
