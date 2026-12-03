package kr.ac.cnu.lsrs.domain;

import jakarta.persistence.*;
import java.time.Instant;

/** One immutable audit record per reservation; committed with the state and penalty. */
@Entity @Table(name = "no_show_event")
public class NoShowEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", unique = true) private Reservation reservation;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "policy_version_id") private PolicyVersion policy;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "cumulative_count", nullable = false) private int cumulativeCount;
    @Column(name = "restricted_until") private Instant restrictedUntil;
    protected NoShowEvent() { }
    public NoShowEvent(Reservation reservation, PolicyVersion policy, Instant now, AppUser user) {
        this.reservation = reservation; this.policy = policy; occurredAt = now;
        cumulativeCount = user.getNoShowCount(); restrictedUntil = user.getRestrictedUntil();
    }
    public Long getId() { return id; }
    public Reservation getReservation() { return reservation; }
    public PolicyVersion getPolicy() { return policy; }
    public Instant getOccurredAt() { return occurredAt; }
    public int getCumulativeCount() { return cumulativeCount; }
    public Instant getRestrictedUntil() { return restrictedUntil; }
}
