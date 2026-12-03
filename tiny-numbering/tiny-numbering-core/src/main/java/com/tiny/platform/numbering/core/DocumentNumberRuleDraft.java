package com.tiny.platform.numbering.core;

public record DocumentNumberRuleDraft(
        DocumentNumberRule rule,
        long lockVersion) {
}
