package kr.ac.cnu.lsrs.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import kr.ac.cnu.lsrs.config.DemoClock;
import kr.ac.cnu.lsrs.service.ReservationLifecycleService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.Map;

@RestController
@Profile("demo")
@ConditionalOnProperty(name = "app.demo", havingValue = "true")
@RequestMapping("/api/admin/demo")
public class DemoClockController {
    public record AdvanceRequest(@NotNull @Min(1) @Max(10080) Integer additionalMinutes) { }
    private final Clock clock;
    private final ReservationLifecycleService lifecycle;
    public DemoClockController(Clock clock, ReservationLifecycleService lifecycle) { this.clock = clock; this.lifecycle = lifecycle; }
    @PostMapping("/clock")
    public Map<String, Object> advance(@Valid @RequestBody AdvanceRequest request) {
        if (!(clock instanceof DemoClock demo)) throw new IllegalStateException("Demo clock not configured");
        Instant now = demo.advance(request.additionalMinutes());
        int changed = lifecycle.processDueReservations();
        return Map.of("serverTime", now, "processedCount", changed);
    }
}
