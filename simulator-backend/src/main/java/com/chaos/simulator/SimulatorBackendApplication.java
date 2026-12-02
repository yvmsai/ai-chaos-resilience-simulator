package com.chaos.simulator;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan // binds every @ConfigurationProperties record under this package
public class SimulatorBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(SimulatorBackendApplication.class, args);
    }
}
