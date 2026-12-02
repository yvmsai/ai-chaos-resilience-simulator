package com.chaos.simulator.registry;

public class TargetServiceNotFoundException extends RuntimeException {

    public TargetServiceNotFoundException(Long id) {
        super("Target service " + id + " not found");
    }
}
