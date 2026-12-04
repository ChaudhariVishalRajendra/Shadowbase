package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.MetricResponse;
import com.infotact.shadowbase.entity.MetricSnapshot;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.MetricSnapshotRepository;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
@Slf4j
public class MetricService {

    private final MetricSnapshotRepository metricSnapshotRepository;
    private final SandboxSessionRepository sessionRepository;

    @Autowired
    public MetricService(MetricSnapshotRepository metricSnapshotRepository, SandboxSessionRepository sessionRepository) {
        this.metricSnapshotRepository = metricSnapshotRepository;
        this.sessionRepository = sessionRepository;
    }

    public MetricResponse getMetricsForSession(Long sessionId) {
        log.info("Fetching metrics for session ID: {}", sessionId);

        try {
            Optional<MetricSnapshot> snapshotOpt = metricSnapshotRepository.findFirstBySessionIdOrderByIdDesc(sessionId);
            Optional<SandboxSession> sessionOpt = sessionRepository.findById(sessionId);

            String sessionStatus = sessionOpt.map(SandboxSession::getStatus).orElse("IDLE");

            if (snapshotOpt.isPresent()) {
                MetricSnapshot snapshot = snapshotOpt.get();
                long total = snapshot.getTotalReplayed() != null ? snapshot.getTotalReplayed() : 0L;
                long errors = snapshot.getTotalErrors() != null ? snapshot.getTotalErrors() : 0L;
                double errorRate = total > 0 ? ((double) errors / total) * 100.0 : 0.0;

                return MetricResponse.builder()
                        .sessionId(sessionId)
                        .totalQueriesReplayed(total)
                        .totalErrors(errors)
                        .errorRatePercentage(Math.round(errorRate * 100.0) / 100.0)
                        .status(sessionStatus)
                        .build();
            }

            return MetricResponse.builder()
                    .sessionId(sessionId)
                    .totalQueriesReplayed(0L)
                    .totalErrors(0L)
                    .errorRatePercentage(0.0)
                    .status(sessionStatus)
                    .build();
        } catch (Exception e) {
            log.error("Error retrieving metrics for session {}: {}", sessionId, e.getMessage());
            return MetricResponse.builder()
                    .sessionId(sessionId != null ? sessionId : 0L)
                    .totalQueriesReplayed(0L)
                    .totalErrors(0L)
                    .errorRatePercentage(0.0)
                    .status("IDLE")
                    .build();
        }
    }

    public MetricResponse getLatestMetrics() {
        try {
            Optional<SandboxSession> latestSession = sessionRepository.findFirstByOrderByIdDesc();

            if (latestSession.isPresent()) {
                return getMetricsForSession(latestSession.get().getId());
            }
        } catch (Exception e) {
            log.error("Error finding latest session: {}", e.getMessage());
        }

        return MetricResponse.builder()
                .sessionId(0L)
                .totalQueriesReplayed(0L)
                .totalErrors(0L)
                .errorRatePercentage(0.0)
                .status("IDLE")
                .build();
    }

    public synchronized MetricResponse recordReplayOutcome(Long sessionId, boolean success) {
        Long effectiveSessionId = sessionId != null ? sessionId : 1L;
        MetricSnapshot snapshot = metricSnapshotRepository
                .findFirstBySessionIdOrderByIdDesc(effectiveSessionId)
                .orElseGet(() -> MetricSnapshot.builder()
                        .sessionId(effectiveSessionId)
                        .totalReplayed(0L)
                        .totalErrors(0L)
                        .build());

        long nextTotal = (snapshot.getTotalReplayed() != null ? snapshot.getTotalReplayed() : 0L) + 1L;
        long nextErrors = (snapshot.getTotalErrors() != null ? snapshot.getTotalErrors() : 0L) + (success ? 0L : 1L);

        snapshot.setTotalReplayed(nextTotal);
        snapshot.setTotalErrors(nextErrors);
        metricSnapshotRepository.save(snapshot);

        double errorRate = nextTotal > 0 ? ((double) nextErrors / nextTotal) * 100.0 : 0.0;
        String sessionStatus = sessionRepository.findById(effectiveSessionId)
                .map(SandboxSession::getStatus)
                .orElse("RUNNING");

        return MetricResponse.builder()
                .sessionId(effectiveSessionId)
                .totalQueriesReplayed(nextTotal)
                .totalErrors(nextErrors)
                .errorRatePercentage(Math.round(errorRate * 100.0) / 100.0)
                .status(sessionStatus)
                .build();
    }
}
