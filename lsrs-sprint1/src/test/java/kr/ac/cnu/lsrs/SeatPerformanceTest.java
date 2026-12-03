package kr.ac.cnu.lsrs;

import kr.ac.cnu.lsrs.domain.*;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Separate repeatable benchmark: real MVC/auth/JPA/H2; 48 seats and 336 bookings. */
class SeatPerformanceTest extends IntegrationSupport {
    @Test void US05_oneHundredRequestsEachUnder500msAndAlwaysFresh() throws Exception {
        var all=seats.findAllByOrderByCodeAsc();var policy=policyRows.findFirstByOrderByVersionNoDesc().orElseThrow();
        List<AppUser> people=new ArrayList<>();for(int i=0;i<48;i++)people.add(user("2027%04d".formatted(i),"perf"+i+"@example.test"));
        List<Reservation> rows=new ArrayList<>();
        for(int day=0;day<7;day++)for(int i=0;i<48;i++){
            Instant start=clock.instant().plusSeconds(day*86400L);
            rows.add(new Reservation(people.get(i),all.get(i),policy,start,start.plusSeconds(3600),clock.instant()));
        }
        reservations.saveAllAndFlush(rows);String jwt=token(people.getFirst());
        String endpoint="/api/seats?date=2026-11-14&start=10:00&end=11:00";
        for(int i=0;i<20;i++)read(endpoint,jwt).andExpect(status().isOk());
        List<Double> timings=new ArrayList<>();StringBuilder csv=new StringBuilder("request,milliseconds,available_count,pass\n");
        for(int i=0;i<100;i++) {
            if(i==25)checkInService.checkIn(people.getFirst().getId(),rows.getFirst().getId(),qr.token(all.getFirst().getCode()));
            if(i==50)reservationService.cancel(people.get(1).getId(),rows.get(1).getId());
            if(i==75)reservationService.checkOut(people.getFirst().getId(),rows.getFirst().getId());
            long start=System.nanoTime();var result=read(endpoint,jwt).andExpect(status().isOk());
            double ms=(System.nanoTime()-start)/1_000_000.0;timings.add(ms);
            int expected=i<50?0:i<75?1:2;
            result.andExpect(jsonPath("$.availableCount").value(expected))
                    .andExpect(jsonPath("$.seats[0].displayStatus").value(i<75?"MINE":"AVAILABLE"))
                    .andExpect(jsonPath("$.seats[1].displayStatus").value(i<50?"RESERVED":"AVAILABLE"));
            csv.append(String.format(Locale.ROOT,"%d,%.3f,%d,%s%n",i+1,ms,expected,ms<=500));
        }
        Files.createDirectories(Path.of("reports"));Files.writeString(Path.of("reports/sprint2-performance.csv"),csv);
        var sorted=timings.stream().sorted().toList();double max=sorted.getLast();
        String environment="Java="+System.getProperty("java.version")+"; OS="+System.getProperty("os.name")+" "+System.getProperty("os.arch")+
                "; processors="+Runtime.getRuntime().availableProcessors()+"; maxHeap="+Runtime.getRuntime().maxMemory()+
                "; data=48 seats/48 users/336 reservations; warmup=20; requests=100; real MVC/JWT/JPA/in-memory H2; sequential; scheduler disabled\n"+
                String.format(Locale.ROOT,"p50=%.3f ms; p95=%.3f ms; max=%.3f ms; threshold=500 ms EACH; freshness checks=100; pass=%s%n",sorted.get(49),sorted.get(94),max,max<=500);
        Files.writeString(Path.of("reports/sprint2-performance-environment.txt"),environment);System.out.println(environment);
        assertThat(timings).allSatisfy(ms->assertThat(ms).isLessThanOrEqualTo(500.0));
    }
}
