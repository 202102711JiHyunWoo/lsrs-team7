package kr.ac.cnu.lsrs.config;

import java.time.*;
import java.util.concurrent.atomic.AtomicReference;

/** Fixed demo time advances only by an authenticated demo administrator action. */
public final class DemoClock extends Clock {
    private final AtomicReference<Instant> current;
    public DemoClock(Instant initial) { current = new AtomicReference<>(initial); }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    @Override public Instant instant() { return current.get(); }
    public Instant advance(int minutes) { return current.updateAndGet(value -> value.plusSeconds(minutes * 60L)); }
}
