package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.DuplicatePolicy;
import com.tiny.platform.numbering.api.EncodingMode;
import com.tiny.platform.numbering.api.GapPolicy;

public record RuntimeNumberingPolicy(
        EncodingMode encodingMode, DuplicatePolicy duplicatePolicy,
        GapPolicy gapPolicy, boolean identifier) {
}
