package com.tiny.platform.core.dict.service.impl;

import com.tiny.platform.core.dict.dto.DictItemResponseDto;
import com.tiny.platform.core.dict.dto.DictTypeResponseDto;
import com.tiny.platform.core.dict.model.DictItem;
import com.tiny.platform.core.dict.model.DictType;

/** Maps persistence records to public response contracts at the adapter boundary. */
final class DictResponseMapper {
    private DictResponseMapper() {}

    static DictItemResponseDto item(DictItem source) {
        DictItemResponseDto target = new DictItemResponseDto();
        target.setId(source.getId());
        target.setDictTypeId(source.getDictTypeId());
        target.setBaselineItemId(source.getBaselineItemId());
        if (source.getDictType() != null) {
            target.setDictCode(source.getDictType().getDictCode());
        }
        target.setValue(source.getValue());
        target.setLabel(source.getLabel());
        target.setDescription(source.getDescription());
        target.setRecordTenantId(source.getTenantId());
        target.setIsBuiltin(source.getIsBuiltin());
        target.setEnabled(source.getEnabled());
        target.setSortOrder(source.getSortOrder());
        target.setExtAttrs(source.getExtAttrs());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
        target.setCreatedByUserId(source.getCreatedByUserId());
        target.setCreatedBy(source.getCreatedBy());
        target.setUpdatedBy(source.getUpdatedBy());
        return target;
    }

    static DictTypeResponseDto type(DictType source) {
        DictTypeResponseDto target = new DictTypeResponseDto();
        target.setId(source.getId());
        target.setDictCode(source.getDictCode());
        target.setDictName(source.getDictName());
        target.setDescription(source.getDescription());
        target.setRecordTenantId(source.getTenantId());
        target.setCategoryId(source.getCategoryId());
        target.setIsBuiltin(source.getIsBuiltin());
        target.setBuiltinLocked(source.getBuiltinLocked());
        target.setEnabled(source.getEnabled());
        target.setSortOrder(source.getSortOrder());
        target.setExtAttrs(source.getExtAttrs());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
        target.setCreatedByUserId(source.getCreatedByUserId());
        target.setCreatedBy(source.getCreatedBy());
        target.setUpdatedBy(source.getUpdatedBy());
        return target;
    }
}
