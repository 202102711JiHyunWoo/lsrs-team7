package kr.ac.cnu.lsrs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;

class PerformanceRunReportTest {
    @TempDir Path directory;
    private String summary() throws Exception { return Files.readString(directory.resolve("sprint2-performance-environment.txt")); }
    private String csv() throws Exception { return Files.readString(directory.resolve("sprint2-performance.csv")); }
    @Test void stateFailureReplacesPreviousSuccessAndKeepsFailedRequest() throws Exception {
        Files.writeString(directory.resolve("sprint2-performance-environment.txt"), "old pass=true");
        Files.writeString(directory.resolve("sprint2-performance.csv"), "old successful rows");
        var report = new PerformanceRunReport(directory, 100, "test environment");
        assertThatThrownBy(() -> report.run(() -> {
            assertThat(summary()).contains("status=RUNNING", "pass=false").doesNotContain("old pass");
            report.stage("query", 1); report.sample(10, "0", "RESERVED", "RESERVED", true, "");
            report.stage("query", 2); report.sample(12, "1", "IN_USE", "AVAILABLE", false, "wrong state");
            throw new AssertionError("wrong state");
        })).isInstanceOf(AssertionError.class);
        assertThat(summary()).contains("status=FAILED", "pass=false", "measured_requests=2", "request=2", "wrong state", "started_at=", "finished_at=", "revision=");
        assertThat(csv()).contains("IN_USE", "AVAILABLE", "false", "wrong state").doesNotContain("old successful");
    }
    @Test void warmupFailureProducesFreshEmptyFailureReport() throws Exception {
        var report = new PerformanceRunReport(directory, 100, "test environment");
        assertThatThrownBy(() -> report.run(() -> {
            report.stage("warmup", 3); throw new IllegalStateException("HTTP 500");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(summary()).contains("status=FAILED", "stage=warmup", "request=3", "measured_requests=0", "HTTP 500", "max=n/a");
        assertThat(csv().lines()).hasSize(1);
    }
    @Test void timingFailureIsNotReportedAsSuccess() throws Exception {
        var report = new PerformanceRunReport(directory, 1, "test environment");
        assertThatThrownBy(() -> report.run(() -> {
            report.stage("query", 1); report.sample(501, "0", "RESERVED", "RESERVED", false, "over 500ms");
            throw new AssertionError("over 500ms");
        })).isInstanceOf(AssertionError.class);
        assertThat(summary()).contains("status=FAILED", "pass=false", "max=501.000 ms");
    }
    @Test void completeRunRecordsSuccessAndRejectsIncompleteRun() throws Exception {
        var report = new PerformanceRunReport(directory, 1, "test environment");
        report.run(() -> { report.stage("query", 1); report.sample(12, "0", "RESERVED", "RESERVED", true, ""); });
        assertThat(summary()).contains("status=PASSED", "pass=true", "measured_requests=1", "max=12.000 ms");
        var incomplete = new PerformanceRunReport(directory, 100, "test environment");
        assertThatThrownBy(() -> incomplete.run(() -> {})).isInstanceOf(AssertionError.class);
        assertThat(summary()).contains("status=FAILED", "pass=false", "Incomplete measurement");
    }
    @Test void failedSampleCannotPassEvenWithoutAnExceptionFromTheCaller() throws Exception {
        var report = new PerformanceRunReport(directory, 1, "test environment");
        assertThatThrownBy(() -> report.run(() -> {
            report.stage("query", 1); report.sample(12, "1", "IN_USE", "AVAILABLE", false, "wrong state");
        })).isInstanceOf(AssertionError.class);
        assertThat(summary()).contains("status=FAILED", "pass=false", "Failed performance measurement");
    }
}
