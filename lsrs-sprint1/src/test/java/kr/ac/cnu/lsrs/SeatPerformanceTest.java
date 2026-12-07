package kr.ac.cnu.lsrs;

import kr.ac.cnu.lsrs.domain.*;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real MVC/auth/JPA/H2; changes are observed by another student. */
class SeatPerformanceTest extends IntegrationSupport {
    @Test void US05_oneHundredRequestsEachUnder500msAndAlwaysFresh() throws Exception {
        String environment="Java="+System.getProperty("java.version")+"; OS="+System.getProperty("os.name")+" "+System.getProperty("os.arch")+
                "; processors="+Runtime.getRuntime().availableProcessors()+"; maxHeap="+Runtime.getRuntime().maxMemory()+
                "; initial data=48 seats/48 users/336 reservations; warmup=20; requests=100; real MVC/JWT/JPA/in-memory H2; sequential; scheduler disabled";
        var report=new PerformanceRunReport(Path.of("reports"),100,environment);
        report.run(() -> {
            var all=seats.findAllByOrderByCodeAsc();var policy=policyRows.findFirstByOrderByVersionNoDesc().orElseThrow();
            List<AppUser> people=new ArrayList<>();for(int i=0;i<48;i++)people.add(user("2027%04d".formatted(i),"perf"+i+"@example.test"));
            List<Reservation> rows=new ArrayList<>();
            for(int day=0;day<7;day++)for(int i=0;i<48;i++){
                Instant start=clock.instant().plusSeconds(day*86400L);
                rows.add(new Reservation(people.get(i),all.get(i),policy,start,start.plusSeconds(3600),clock.instant()));
            }
            reservations.saveAllAndFlush(rows);
            String jwt=token(people.getLast());
            String endpoint="/api/seats?date=2026-11-14&start=10:00&end=11:00";
            for(int i=0;i<20;i++) { report.stage("warmup",i+1);read(endpoint,jwt).andExpect(status().isOk()); }
            for(int i=0;i<100;i++) {
                report.stage("mutation",i+1);
                if(i==25)checkInService.checkIn(people.getFirst().getId(),rows.getFirst().getId(),qr.token(all.getFirst().getCode()));
                if(i==50)reservationService.cancel(people.get(1).getId(),rows.get(1).getId());
                if(i==75)reservationService.checkOut(people.getFirst().getId(),rows.getFirst().getId());
                if(i==90)reservationService.reserve(people.getFirst().getId(),currentRequest(all.getFirst()));
                int expectedCount=i<50?0:i<75?1:i<90?2:1;
                String expectedState=i<25?"RESERVED":i<75?"IN_USE":i<90?"AVAILABLE":"RESERVED";
                String actualCount="",actualState="";double ms=0;
                report.stage("query",i+1);
                long start=System.nanoTime();
                try {
                    var result=read(endpoint,jwt);
                    ms=(System.nanoTime()-start)/1_000_000.0;
                    result.andExpect(status().isOk());
                    String body=content(result);actualCount=value(body,"$.availableCount");actualState=value(body,"$.seats[0].displayStatus");
                    result.andExpect(jsonPath("$.availableCount").value(expectedCount))
                            .andExpect(jsonPath("$.seats[0].displayStatus").value(expectedState))
                            .andExpect(jsonPath("$.seats[0].available").value(i>=75&&i<90))
                            .andExpect(jsonPath("$.seats[1].displayStatus").value(i<50?"RESERVED":"AVAILABLE"))
                            .andExpect(jsonPath("$.seats[1].available").value(i>=50))
                            .andExpect(jsonPath("$.seats[47].displayStatus").value("MINE"))
                            .andExpect(jsonPath("$.seats[47].available").value(false));
                    assertThat(ms).isLessThanOrEqualTo(500.0);
                    report.sample(ms,actualCount,expectedState,actualState,true,"");
                } catch(Exception|AssertionError failure) {
                    if(ms==0)ms=(System.nanoTime()-start)/1_000_000.0;
                    report.sample(ms,actualCount,expectedState,actualState,false,failure.toString());throw failure;
                }
            }
        });
        System.out.println(Files.readString(Path.of("reports/sprint2-performance-environment.txt")));
    }
}
