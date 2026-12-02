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

/** The Healer agent's diagnosis and proposed fix for one {@link ChaosRun}. */
@Entity
@Table(name = "defense_report", indexes = @Index(name = "idx_defense_report_run", columnList = "chaosRunId"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DefenseReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long chaosRunId;

    // TEXT rather than @Lob: on PostgreSQL @Lob String maps to an `oid` large object,
    // which needs a transaction to read; TEXT is an ordinary unbounded column.
    @Column(columnDefinition = "TEXT")
    private String rootCauseSummary;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Severity severity;

    @Column(columnDefinition = "TEXT")
    private String suggestedPatchDiff;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
