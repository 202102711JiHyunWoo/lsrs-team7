package kr.ac.cnu.lsrs.service;

import kr.ac.cnu.lsrs.domain.*;
import kr.ac.cnu.lsrs.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;

@Service
public class ReservationLifecycleWorker {
    private final AppUserRepository users;
    private final SeatRepository seats;
    private final ReservationRepository reservations;
    private final NoShowEventRepository events;
    private final PolicyService policies;
    private final Clock clock;

    public ReservationLifecycleWorker(AppUserRepository users, SeatRepository seats,
            ReservationRepository reservations, NoShowEventRepository events, PolicyService policies, Clock clock) {
        this.users = users; this.seats = seats; this.reservations = reservations;
        this.events = events; this.policies = policies; this.clock = clock;
    }

    /**
     * 단건 REQUIRES_NEW 트랜잭션으로 예약 상태를 전환한다.
     * 예약·체크인·연장과 동일한 잠금 순서(User -> Seat -> Reservation)를 유지해 교착 상태와 경합을 방지한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean processOne(long id) {
        var ref = reservations.ownerReference(id).orElse(null);
        if (ref == null) return false;
        AppUser user = users.findLockedById(ref.getUserId()).orElseThrow();
        seats.findLockedById(ref.getSeatId()).orElseThrow();
        Reservation reservation = reservations.findLockedById(id).orElseThrow();
        Instant now = clock.instant();

        // US-13: 입실 기한 초과 또는(유예시간이 예약 길이보다 긴 경우 포함) 종료 시각 도달 시 미입실 예약을 노쇼 자동 취소한다.
        if (reservation.getStatus() == Reservation.Status.RESERVED &&
                (now.isAfter(reservation.getCheckInDeadlineAt()) || !now.isBefore(reservation.getEndAt()))) {
            PolicyVersion policy = policies.currentEntity();
            reservation.autoCancel();
            user.recordNoShow(now, policy.getNoShowThreshold(), policy.getRestrictionDays());
            events.saveAndFlush(new NoShowEvent(reservation, policy, now, user));
            return true;
        }

        // US-11: 입실 완료 상태에서 종료 시각 도달 시 원래 종료 시각(endAt) 기준으로 이용 완료 처리한다.
        if (reservation.getStatus() == Reservation.Status.CHECKED_IN && !now.isBefore(reservation.getEndAt())) {
            reservation.complete(reservation.getEndAt());
            return true;
        }
        return false;
    }
}