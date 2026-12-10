package com.chaos.simulator.run;

public class ChaosRunNotFoundException extends RuntimeException {

    public ChaosRunNotFoundException(Long id) {
        super("Chaos run " + id + " not found");
    }
}
