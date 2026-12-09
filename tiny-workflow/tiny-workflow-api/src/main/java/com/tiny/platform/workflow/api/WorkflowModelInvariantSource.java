package com.tiny.platform.workflow.api;

import java.util.List;
import org.w3c.dom.Document;

/**
 * Publishes the structural invariants that one process definition's deployed BPMN must satisfy.
 *
 * <p>Generic deployment validation (roles, permission expressions, form keys, delegate
 * expressions) is owned by {@code ProcessModelBusinessValidationService}. This SPI carries only
 * the invariants that belong to a single process: the node ids, gateway conditions, message names,
 * listener bindings and topology edges that the owning adapter addresses by string literal.
 * Keeping them out of the adapter is deliberate: the adapter is the process implementation, not a
 * model validator.
 *
 * <p>The DOM passed to {@link #validate(Document)} is namespace-aware and has already been parsed
 * with external entities disabled by the caller. Implementations must not re-parse untrusted XML.
 * Processes that publish no declaration are checked by the generic rules only.
 */
public interface WorkflowModelInvariantSource {

    /** Process definition key (BPMN {@code process@id}) this declaration applies to. */
    String processDefinitionKey();

    /** @return error messages; an empty list means the skeleton is intact. */
    List<String> validate(Document bpmn);
}
