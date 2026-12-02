package com.chaos.simulator.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.chaos.simulator.domain.DefenseReport;

/** Spring Data derives the SQL for each method from its name at startup. */
public interface DefenseReportRepository extends JpaRepository<DefenseReport, Long> {

    List<DefenseReport> findByChaosRunIdOrderByCreatedAtDesc(Long chaosRunId);
}
