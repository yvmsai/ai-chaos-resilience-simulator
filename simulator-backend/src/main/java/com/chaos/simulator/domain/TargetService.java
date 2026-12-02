package com.chaos.simulator.domain;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A microservice registered for chaos testing.
 *
 * <p>Lombok: @Getter/@Setter rather than @Data, because @Data's field-based
 * equals/hashCode breaks for JPA entities whose id is assigned on save.
 * Hibernate needs the no-args constructor; @Builder needs the all-args one.
 */
@Entity
@Table(name = "target_service")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetService {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 2048)
    private String baseUrl;

    @Column(nullable = false, length = 2048)
    private String openApiUrl;

    @Column(length = 2048)
    private String actuatorUrl;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
