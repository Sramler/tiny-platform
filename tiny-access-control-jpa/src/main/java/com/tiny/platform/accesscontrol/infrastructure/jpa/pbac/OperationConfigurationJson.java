package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import tools.jackson.databind.json.JsonMapper;

/** Immutable reusable codec for definition attributes; never enables polymorphic Java typing. */
final class OperationConfigurationJson {
    private OperationConfigurationJson() {}
    static final JsonMapper MAPPER=JsonMapper.builder().build();
}
