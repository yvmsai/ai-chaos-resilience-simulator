package com.chaos.simulator.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.chaos.simulator.domain.TargetService;

/** Spring Data derives the SQL for each method from its name at startup. */
public interface TargetServiceRepository extends JpaRepository<TargetService, Long> {

    List<TargetService> findAllByOrderByCreatedAtDesc();
}
