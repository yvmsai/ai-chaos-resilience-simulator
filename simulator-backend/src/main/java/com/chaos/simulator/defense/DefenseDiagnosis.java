package com.chaos.simulator.defense;

/**
 * The Defender agent's structured verdict. Spring AI maps the model's JSON reply onto
 * this record (BeanOutputConverter: schema from the components, Jackson via the
 * canonical constructor).
 *
 * @param rootCauseSummary   what broke and why, in a few sentences
 * @param severity           LOW, MEDIUM, HIGH or CRITICAL
 * @param suggestedPatchDiff unified diff / code / Resilience4j YAML that fixes it
 */
public record DefenseDiagnosis(String rootCauseSummary, String severity, String suggestedPatchDiff) {
}
