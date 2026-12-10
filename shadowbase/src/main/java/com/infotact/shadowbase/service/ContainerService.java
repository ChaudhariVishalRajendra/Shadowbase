package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.SandboxResponse;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.testcontainers.containers.MySQLContainer;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@Slf4j
public class ContainerService {

    private static final List<String> ACTIVE_SESSION_STATUSES = List.of("RUNNING", "INITIALIZING");

    private final SandboxSessionRepository sessionRepository;
    private final AtomicBoolean shutdownInProgress = new AtomicBoolean(false);

    private MySQLContainer<?> activeContainer;
    private SandboxSession currentSession;
    private Thread jvmShutdownHook;

    @Autowired
    public ContainerService(SandboxSessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    @PostConstruct
    void registerShutdownHook() {
        jvmShutdownHook = new Thread(() -> emergencyContainerCleanup("JVM shutdown hook"),
                "shadowbase-container-cleanup");
        try {
            Runtime.getRuntime().addShutdownHook(jvmShutdownHook);
        } catch (IllegalStateException ex) {
            log.debug("Skipping JVM shutdown hook registration while shutdown is active.");
        }
    }

    @PreDestroy
    public synchronized void onShutdown() {
        if (!shutdownInProgress.compareAndSet(false, true)) {
            return;
        }
        long startNs = System.nanoTime();
        String stoppedContainerId = stopActiveContainerQuietly("Spring @PreDestroy shutdown");
        int reconciledCount = reconcileActiveSessions("STOPPED");
        detachShutdownHook();

        long elapsedMs = Math.max(0L, Math.round((System.nanoTime() - startNs) / 1_000_000.0));
        log.info("Container shutdown cleanup completed in {} ms (container={}, reconciledSessions={})",
                elapsedMs, stoppedContainerId != null ? stoppedContainerId : "none", reconciledCount);
    }

    private synchronized void emergencyContainerCleanup(String reason) {
        if (!shutdownInProgress.compareAndSet(false, true)) {
            return;
        }
        stopActiveContainerQuietly(reason);
    }

    private void detachShutdownHook() {
        if (jvmShutdownHook == null) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(jvmShutdownHook);
        } catch (IllegalStateException ignored) {
            // Expected when @PreDestroy runs inside an ongoing JVM shutdown sequence.
        } finally {
            jvmShutdownHook = null;
        }
    }

    public SandboxResponse mapToResponseDto(SandboxSession session, String customMessage) {
        if (session == null) {
            return SandboxResponse.builder()
                    .sessionId(0L)
                    .sessionName("None")
                    .status("IDLE")
                    .containerId(null)
                    .mappedPort(null)
                    .message(customMessage != null ? customMessage : "No active session.")
                    .build();
        }

        return SandboxResponse.builder()
                .sessionId(session.getId() != null ? session.getId() : 0L)
                .sessionName(session.getSessionName())
                .status(session.getStatus())
                .containerId(session.getContainerId())
                .mappedPort(session.getMappedPort())
                .message(customMessage)
                .build();
    }

    public synchronized SandboxResponse startSandbox(String sessionName) {
        log.info("Starting new sandbox session: '{}'...", sessionName);

        if (activeContainer != null && activeContainer.isRunning()) {
            log.info("Stopping previously running container [{}]...", activeContainer.getContainerId());
            stopSandbox();
        }

        String safeSessionName = (sessionName != null && !sessionName.trim().isEmpty())
                ? sessionName
                : "Sandbox-Session-" + System.currentTimeMillis();

        SandboxSession session = SandboxSession.builder()
                .sessionName(safeSessionName)
                .status("INITIALIZING")
                .build();
        session = sessionRepository.save(session);
        this.currentSession = session;

        try {

            activeContainer = new MySQLContainer<>("mysql:8.0")
                    .withDatabaseName("sample_shop")
                    .withUsername("test")
                    .withPassword("test")
                    .withInitScript("db/init.sql");

            activeContainer.start();

            String containerId = activeContainer.getContainerId();
            Integer mappedPort = activeContainer.getFirstMappedPort();

            log.info("Docker container started! ContainerId: [{}], Mapped Port: [{}]", containerId, mappedPort);

            session.setContainerId(containerId);
            session.setMappedPort(mappedPort);
            session.setStatus("RUNNING");
            session = sessionRepository.save(session);
            this.currentSession = session;

            return mapToResponseDto(session, "Sandbox container started and seeded with baseline schema.");

        } catch (Exception ex) {
            log.error("Failed to start Testcontainers MySQL container: {}", ex.getMessage(), ex);
            session.setStatus("FAILED");
            session.setTerminatedAt(LocalDateTime.now());
            sessionRepository.save(session);

            return mapToResponseDto(session, "Error starting Docker container: " + ex.getMessage());
        }
    }

    public synchronized SandboxResponse stopSandbox() {
        boolean hadRunningContainer = activeContainer != null && activeContainer.isRunning();
        String stoppedId = stopActiveContainerQuietly("manual stop request");
        int reconciledCount = reconcileActiveSessions("STOPPED");

        if (hadRunningContainer || stoppedId != null) {
            return mapToResponseDto(currentSession, "Sandbox container stopped and cleaned up successfully.");
        }
        if (reconciledCount > 0) {
            return mapToResponseDto(currentSession,
                    "Cleaned up " + reconciledCount + " orphaned sandbox session record(s).");
        }
        return mapToResponseDto(null, "No active container was running.");
    }

    private String stopActiveContainerQuietly(String reason) {
        MySQLContainer<?> containerToStop = this.activeContainer;
        this.activeContainer = null;
        if (containerToStop == null) {
            return null;
        }

        String containerId = null;
        try {
            containerId = containerToStop.getContainerId();
            if (containerToStop.isRunning()) {
                log.info("Stopping ephemeral MySQL container [{}] ({})...", containerId, reason);
                containerToStop.stop();
            }
        } catch (Exception ex) {
            log.warn("Error stopping ephemeral MySQL container [{}] during {}: {}",
                    containerId, reason, ex.getMessage());
        }
        return containerId;
    }

    private int reconcileActiveSessions(String targetStatus) {
        LocalDateTime now = LocalDateTime.now();
        int updated = 0;

        try {
            List<SandboxSession> lingeringSessions = sessionRepository.findByStatusIn(ACTIVE_SESSION_STATUSES);
            for (SandboxSession session : lingeringSessions) {
                session.setStatus(targetStatus);
                if (session.getTerminatedAt() == null) {
                    session.setTerminatedAt(now);
                }
                sessionRepository.save(session);
                if (currentSession != null && session.getId() != null && session.getId().equals(currentSession.getId())) {
                    currentSession = session;
                }
                updated++;
            }
        } catch (Exception ex) {
            log.warn("Unable to reconcile sandbox session status during cleanup: {}", ex.getMessage());
        }

        if (currentSession != null && ACTIVE_SESSION_STATUSES.contains(currentSession.getStatus())) {
            currentSession.setStatus(targetStatus);
            if (currentSession.getTerminatedAt() == null) {
                currentSession.setTerminatedAt(now);
            }
            try {
                currentSession = sessionRepository.save(currentSession);
            } catch (Exception ignored) {
                // Repository may already be closed during abrupt JVM termination.
            }
        }
        return updated;
    }

    protected synchronized void bindContainerForTest(MySQLContainer<?> container, SandboxSession session) {
        this.activeContainer = container;
        this.currentSession = session;
        this.shutdownInProgress.set(false);
    }

    public SandboxResponse getStatus() {
        boolean isRunning = (activeContainer != null && activeContainer.isRunning());
        if (isRunning && currentSession != null) {
            return mapToResponseDto(currentSession, "Sandbox is active and receiving traffic.");
        }

        return mapToResponseDto(null, "Sandbox is idle.");
    }

    public String getJdbcUrl() {
        return (activeContainer != null && activeContainer.isRunning()) ? activeContainer.getJdbcUrl() : null;
    }

    public String getUsername() {
        return (activeContainer != null && activeContainer.isRunning()) ? activeContainer.getUsername() : null;
    }

    public String getPassword() {
        return (activeContainer != null && activeContainer.isRunning()) ? activeContainer.getPassword() : null;
    }

    public Long getCurrentSessionId() {
        return (currentSession != null) ? currentSession.getId() : null;
    }

    public Integer getMappedPort() {
        if (activeContainer != null && activeContainer.isRunning()) {
            return activeContainer.getFirstMappedPort();
        }
        return (currentSession != null) ? currentSession.getMappedPort() : null;
    }
}
