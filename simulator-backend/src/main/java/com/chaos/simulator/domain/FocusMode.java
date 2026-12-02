package com.chaos.simulator.domain;

/** Which failure class a chaos run concentrates its traffic on. */
public enum FocusMode {
    /** High-cardinality payloads that grow caches and heap. */
    MEMORY_LEAK,
    /** Concurrent spikes that exhaust request worker threads. */
    THREAD_SATURATION,
    /** Malformed and boundary-value inputs. */
    INPUT_FUZZING,
    /** A blend of all of the above. */
    MIXED
}
