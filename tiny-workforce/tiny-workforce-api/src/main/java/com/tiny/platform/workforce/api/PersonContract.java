package com.tiny.platform.workforce.api;

import java.time.Instant;

public record PersonContract(Long id, String personNo, String displayName, String legalName,
                             PersonType personType, PersonStatus status, Long canonicalPersonId,
                             long version, Instant createdAt, Instant updatedAt) {
    public enum PersonType { NATURAL_PERSON, EXTERNAL_CONTACT }
    public enum PersonStatus { ACTIVE, INACTIVE, DECEASED, MERGED }

    public PersonContract {
        if (personNo == null || personNo.isBlank()) throw new IllegalArgumentException("personNo must not be blank");
        if (status == PersonStatus.MERGED && canonicalPersonId == null)
            throw new IllegalArgumentException("MERGED person requires canonicalPersonId");
        if (id != null && id.equals(canonicalPersonId)) throw new IllegalArgumentException("person cannot merge into itself");
    }
}
