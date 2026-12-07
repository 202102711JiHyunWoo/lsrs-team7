package kr.ac.cnu.lsrs;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Invalidate old results before setup; persist failures without hiding the test error. */
final class PerformanceRunReport {
    interface Work { void run() throws Exception; }
    private final Path directory;
    private final int expectedRequests;
    private final String environment;
    private final String startedAt = Instant.now().toString();
    private final String revision = revision();
    private final List<Double> timings = new ArrayList<>();
    private final StringBuilder csv = new StringBuilder("request,milliseconds,available_count,expected_state,actual_state,pass,error\n");
    private String status = "RUNNING", stage = "setup", finishedAt = "", failure = "";
    private int request;
    private boolean allPassed = true;
    PerformanceRunReport(Path directory, int expectedRequests, String environment) {
        this.directory = directory; this.expectedRequests = expectedRequests; this.environment = environment;
    }
    void stage(String stage, int request) { this.stage = stage; this.request = request; }
    void sample(double ms, String available, String expected, String actual, boolean pass, String error) {
        timings.add(ms);
        allPassed &= pass && Double.isFinite(ms) && ms <= 500;
        csv.append(String.format(Locale.ROOT, "%d,%.3f,%s,%s,%s,%s,%s%n", request, ms,
                cell(available), cell(expected), cell(actual), pass, cell(error)));
    }
    void run(Work work) throws Exception {
        write();
        try {
            work.run();
            if (timings.size() != expectedRequests) throw new AssertionError("Incomplete measurement: " + timings.size());
            if (!allPassed) throw new AssertionError("Failed performance measurement");
            status = "PASSED"; stage = "complete";
        } catch (Exception | AssertionError error) {
            status = "FAILED"; failure = error.toString(); throw error;
        } finally {
            finishedAt = Instant.now().toString(); write();
        }
    }
    private void write() throws Exception {
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("sprint2-performance.csv"), csv);
        var sorted = timings.stream().sorted().toList();
        String statistics = sorted.isEmpty() ? "p50=n/a; p95=n/a; max=n/a" : String.format(Locale.ROOT,
                "p50=%.3f ms; p95=%.3f ms; max=%.3f ms", sorted.get((int)Math.ceil(sorted.size()*.5)-1),
                sorted.get((int)Math.ceil(sorted.size()*.95)-1), sorted.getLast());
        Files.writeString(directory.resolve("sprint2-performance-environment.txt"),
                "started_at="+startedAt+"; finished_at="+finishedAt+"; revision="+revision+"\n"+environment+"\n"+
                "status="+status+"; pass="+status.equals("PASSED")+"; planned_requests="+expectedRequests+
                "; measured_requests="+timings.size()+"; stage="+stage+"; request="+request+"\n"+
                statistics+"; threshold=500 ms EACH\nfailure="+failure.replace('\n',' ').replace('\r',' ')+"\n");
    }
    private static String cell(String value) { return "\""+value.replace("\"","\"\"")+"\""; }
    private static String revision() {
        try {
            Process process = new ProcessBuilder("git", "rev-parse", "HEAD").redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) { process.destroyForcibly(); return "unknown"; }
            return process.exitValue() == 0 ? new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip() : "unknown";
        } catch (Exception error) { return "unknown"; }
    }
}
