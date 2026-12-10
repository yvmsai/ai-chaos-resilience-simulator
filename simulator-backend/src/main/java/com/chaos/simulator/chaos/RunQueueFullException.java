package com.chaos.simulator.chaos;

public class RunQueueFullException extends RuntimeException {

    public RunQueueFullException() {
        super("Too many chaos runs in progress; try again shortly");
    }
}
