package com.tiny.platform.infrastructure.export.pbac;

import java.util.UUID;

/** Explicit original actor audit, flushed in the actual mutation transaction. */
interface NativeExportMutationAudit {
    void record(long originalActor,String scopeType,Long scopeId,UUID job,String event,String detail);
}
