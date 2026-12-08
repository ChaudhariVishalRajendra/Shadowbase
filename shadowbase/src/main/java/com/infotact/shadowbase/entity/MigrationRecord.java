package com.infotact.shadowbase.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "migration_record")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MigrationRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "raw_sql", nullable = false, columnDefinition = "TEXT")
    private String rawSql;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "execution_time_ms")
    private Integer executionTimeMs;

    @Column(name = "statements_executed")
    private Integer statementsExecuted;

    @Column(name = "target_port")
    private Integer targetPort;

    @Column(name = "checksum", length = 64)
    private String checksum;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "applied_at", nullable = false, updatable = false)
    private LocalDateTime appliedAt;

    @PrePersist
    protected void onCreate() {
        this.appliedAt = LocalDateTime.now();
        if (this.status == null) {
            this.status = "PENDING";
        }
    }
}
