package com.chaos.simulator.domain;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One chaos experiment against a {@link TargetService}, with its aggregate results. */
@Entity
@Table(name = "chaos_run", indexes = @Index(name = "idx_chaos_run_target", columnList = "targetServiceId"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChaosRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Plain FK column (no @ManyToOne) so the entity serializes without lazy proxies. */
    @Column(nullable = false)
    private Long targetServiceId;

    // STRING, not ORDINAL: reordering enum constants must not silently remap stored rows.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RunStatus status;

    private int concurrencyLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private FocusMode focusMode;

    private long totalRequests;

    private long failedRequests;

    private long peakLatencyMs;

    private double memoryDeltaMb;

    /** Why the run ended in FAILED (e.g. target unreachable); null otherwise. */
    @Column(columnDefinition = "TEXT")
    private String failureReason;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
