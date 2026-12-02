package com.chaos.simulator.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.chaos.simulator.domain.ChaosRun;

/** Spring Data derives the SQL for each method from its name at startup. */
public interface ChaosRunRepository extends JpaRepository<ChaosRun, Long> {

    List<ChaosRun> findByTargetServiceIdOrderByCreatedAtDesc(Long targetServiceId);
}
