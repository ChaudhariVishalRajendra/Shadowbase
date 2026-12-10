package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.SandboxResponse;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.containers.MySQLContainer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class ContainerLifecycleTest {

    @Autowired
    private SandboxSessionRepository sessionRepository;

    private ContainerService containerService;

    @BeforeEach
    void setUp() {
        sessionRepository.deleteAll();
        containerService = new ContainerService(sessionRepository);
    }

    @Test
    @DisplayName("PreDestroy shutdown hook stops running container, reconciles sessions, and stays idempotent")
    void testOnShutdownStopsActiveContainerAndReconcilesSessions() {
        SandboxSession activeSession = sessionRepository.save(SandboxSession.builder()
                .sessionName("Active-Shutdown-Test")
                .status("RUNNING")
                .containerId("cid-shutdown-123")
                .mappedPort(55123)
                .build());

        SandboxSession orphanedInit = sessionRepository.save(SandboxSession.builder()
                .sessionName("Orphaned-Init-Session")
                .status("INITIALIZING")
                .build());

        @SuppressWarnings("unchecked")
        MySQLContainer<?> mockContainer = Mockito.mock(MySQLContainer.class);
        when(mockContainer.getContainerId()).thenReturn("cid-shutdown-123");
        when(mockContainer.isRunning()).thenReturn(true);

        containerService.bindContainerForTest(mockContainer, activeSession);
        containerService.onShutdown();
        // Verify idempotency on repeated shutdown calls
        containerService.onShutdown();

        verify(mockContainer, times(1)).stop();
        assertNull(containerService.getJdbcUrl());

        SandboxSession reloadedActive = sessionRepository.findById(activeSession.getId()).orElseThrow();
        SandboxSession reloadedOrphan = sessionRepository.findById(orphanedInit.getId()).orElseThrow();
        assertEquals("STOPPED", reloadedActive.getStatus());
        assertNotNull(reloadedActive.getTerminatedAt());
        assertEquals("STOPPED", reloadedOrphan.getStatus());
        assertNotNull(reloadedOrphan.getTerminatedAt());
    }

    @Test
    @DisplayName("stopSandbox cleans up orphaned RUNNING sessions even without an active container")
    void testStopSandboxCleansUpOrphanedSessions() {
        SandboxSession staleSession = sessionRepository.save(SandboxSession.builder()
                .sessionName("Stale-Session")
                .status("RUNNING")
                .build());

        SandboxResponse response = containerService.stopSandbox();
        assertTrue(response.getMessage().contains("Cleaned up 1 orphaned sandbox session record(s)"));

        List<SandboxSession> remainingActive = sessionRepository.findByStatusIn(List.of("RUNNING", "INITIALIZING"));
        assertTrue(remainingActive.isEmpty());
        assertEquals("STOPPED", sessionRepository.findById(staleSession.getId()).orElseThrow().getStatus());
    }
}
