package com.tiny.platform.accesscontrol.adapter.web.dto;

import java.util.List;

/** Current authorized query page and its matching filtered total. */
public record CarrierPage(List<CarrierView> content, long totalElements) {
    public CarrierPage { content = List.copyOf(content); }
}
