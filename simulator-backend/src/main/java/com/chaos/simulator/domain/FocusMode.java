package com.chaos.simulator.domain;

/** Which failure class a chaos run concentrates its traffic on. */
public enum FocusMode {
    /** Malformed and boundary-value inputs: missing fields, oversized strings, extreme numbers. */
    EDGE_CASE_PAYLOADS,
    /** High-cardinality unique IDs and large bodies that grow caches and heap. */
    MEMORY_STRESS,
    /** Concurrent spikes that exhaust request worker threads. */
    TRAFFIC_BURST,
    /** A blend of all of the above. */
    MIXED
}
