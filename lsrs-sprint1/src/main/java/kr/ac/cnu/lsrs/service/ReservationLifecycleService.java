package kr.ac.cnu.lsrs.service;

import kr.ac.cnu.lsrs.repository.ReservationRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.slf4j.*;
import java.time.Clock;

@Service
public class ReservationLifecycleService {
    private static final Logger LOG = LoggerFactory.getLogger(ReservationLifecycleService.class);
    private final ReservationRepository reservations;
    private final ReservationLifecycleWorker worker;
    private final Clock clock;
    public ReservationLifecycleService(ReservationRepository reservations, ReservationLifecycleWorker worker, Clock clock) {
        this.reservations = reservations; this.worker = worker; this.clock = clock;
    }
    /** Bounded scan, independent transactions: a failed row cannot roll back other users. */
    public int processDueReservations() {
        int changed = 0;
        for (long id : reservations.findDueIds(clock.instant(), PageRequest.of(0, 200))) {
            try { if (worker.processOne(id)) changed++; }
            catch (RuntimeException error) { LOG.error("Reservation lifecycle failed for id={}; retry next cycle", id, error); }
        }
        return changed;
    }
}
