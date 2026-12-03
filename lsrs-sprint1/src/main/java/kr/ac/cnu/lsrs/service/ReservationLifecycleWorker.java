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
    /** Same lock order as booking/check-in/extension: user -> seat -> reservation. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean processOne(long id) {
        var ref = reservations.ownerReference(id).orElse(null);
        if (ref == null) return false;
        AppUser user = users.findLockedById(ref.getUserId()).orElseThrow();
        seats.findLockedById(ref.getSeatId()).orElseThrow();
        Reservation reservation = reservations.findLockedById(id).orElseThrow();
        Instant now = clock.instant();
        if (reservation.getStatus() == Reservation.Status.RESERVED &&
                (now.isAfter(reservation.getCheckInDeadlineAt()) || !now.isBefore(reservation.getEndAt()))) {
            PolicyVersion policy = policies.currentEntity();
            reservation.autoCancel();
            user.recordNoShow(now, policy.getNoShowThreshold(), policy.getRestrictionDays());
            events.saveAndFlush(new NoShowEvent(reservation, policy, now, user));
            return true;
        }
        if (reservation.getStatus() == Reservation.Status.CHECKED_IN && !now.isBefore(reservation.getEndAt())) {
            reservation.complete(reservation.getEndAt());
            return true;
        }
        return false;
    }
}
