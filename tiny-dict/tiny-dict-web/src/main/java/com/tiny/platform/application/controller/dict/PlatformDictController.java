package com.tiny.platform.application.controller.dict;

import com.tiny.platform.core.dict.dto.PlatformDictionaryCommands;
import com.tiny.platform.core.dict.dto.DictItemQueryDto;
import com.tiny.platform.core.dict.dto.DictItemResponseDto;
import com.tiny.platform.core.dict.dto.DictTypeQueryDto;
import com.tiny.platform.core.dict.dto.DictTypeResponseDto;
import com.tiny.platform.core.dict.dto.PlatformDictOverrideDetailDto;
import com.tiny.platform.core.dict.dto.PlatformDictOverrideSummaryDto;
import com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 平台字典管理控制器。
 */
@RestController
@RequestMapping("/platform/dict")
public class PlatformDictController {

    private final PbacPlatformDictionaryService dictPlatformAdminService;

    public PlatformDictController(PbacPlatformDictionaryService dictPlatformAdminService) {
        this.dictPlatformAdminService = dictPlatformAdminService;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<org.springframework.http.ProblemDetail> invalidCommand() {
        return ResponseEntity.badRequest().body(org.springframework.http.ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatus.BAD_REQUEST,"Invalid platform dictionary request"));
    }

    @GetMapping("/types")
    public ResponseEntity<PageResponse<DictTypeResponseDto>> getDictTypes(
            @Valid DictTypeQueryDto query,
            @PageableDefault(size = 10, sort = "sortOrder", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        Page<DictTypeResponseDto> page = dictPlatformAdminService.queryTypes(query, pageable);
        return ResponseEntity.ok(new PageResponse<>(page));
    }

    @GetMapping("/types/{id}")
    public ResponseEntity<DictTypeResponseDto> getDictType(@PathVariable("id") Long id) {
        return dictPlatformAdminService.findTypeById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/types/code/{dictCode}")
    public ResponseEntity<DictTypeResponseDto> getDictTypeByCode(@PathVariable("dictCode") String dictCode) {
        return dictPlatformAdminService.findTypeByCode(dictCode)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/types")
    public ResponseEntity<Map<String,Long>> createDictType(@Valid @RequestBody PlatformDictionaryCommands.Type dto) {
        return ResponseEntity.status(201).body(Map.of("id",dictPlatformAdminService.createType(dto)));
    }

    @PutMapping("/types/{id}")
    public ResponseEntity<Void> updateDictType(
            @PathVariable("id") Long id,
            @Valid @RequestBody PlatformDictionaryCommands.Type dto
    ) {
        dictPlatformAdminService.updateType(id, dto);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/types/{id}")
    public ResponseEntity<Void> deleteDictType(@PathVariable("id") Long id) {
        dictPlatformAdminService.deleteType(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/types/batch/delete")
    public ResponseEntity<Void> batchDeleteDictTypes(@RequestBody PlatformDictionaryCommands.Batch ids) {
        dictPlatformAdminService.batchDeleteTypes(ids);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/items")
    public ResponseEntity<PageResponse<DictItemResponseDto>> getDictItems(
            @Valid DictItemQueryDto query,
            @PageableDefault(size = 10, sort = "sortOrder", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        Page<DictItemResponseDto> page = dictPlatformAdminService.queryItems(query, pageable);
        return ResponseEntity.ok(new PageResponse<>(page));
    }

    @GetMapping("/items/{id}")
    public ResponseEntity<DictItemResponseDto> getDictItem(@PathVariable("id") Long id) {
        return dictPlatformAdminService.findItemById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/items/type/{dictTypeId}")
    public ResponseEntity<List<DictItemResponseDto>> getDictItemsByType(@PathVariable("dictTypeId") Long dictTypeId) {
        return ResponseEntity.ok(dictPlatformAdminService.findItemsByType(dictTypeId));
    }

    @GetMapping("/items/code/{dictCode}")
    public ResponseEntity<List<DictItemResponseDto>> getDictItemsByCode(@PathVariable("dictCode") String dictCode) {
        return ResponseEntity.ok(dictPlatformAdminService.findItemsByCode(dictCode));
    }

    @GetMapping("/types/{dictTypeId}/overrides")
    public ResponseEntity<List<PlatformDictOverrideSummaryDto>> getTypeOverrideSummaries(
            @PathVariable("dictTypeId") Long dictTypeId
    ) {
        return ResponseEntity.ok(dictPlatformAdminService.findTypeOverrideSummaries(dictTypeId));
    }

    @GetMapping("/types/{dictTypeId}/overrides/{tenantId}")
    public ResponseEntity<List<PlatformDictOverrideDetailDto>> getTypeOverrideDetails(
            @PathVariable("dictTypeId") Long dictTypeId,
            @PathVariable("tenantId") Long tenantId
    ) {
        return ResponseEntity.ok(dictPlatformAdminService.findTypeOverrideDetails(dictTypeId, tenantId));
    }

    @GetMapping("/items/map/{dictCode}")
    public ResponseEntity<Map<String, String>> getDictMap(@PathVariable("dictCode") String dictCode) {
        return ResponseEntity.ok(dictPlatformAdminService.getDictMap(dictCode));
    }

    @GetMapping("/items/label/{dictCode}/{value}")
    public ResponseEntity<String> getLabel(
            @PathVariable("dictCode") String dictCode,
            @PathVariable("value") String value
    ) {
        return ResponseEntity.ok(dictPlatformAdminService.getLabel(dictCode, value));
    }

    @PostMapping("/items")
    public ResponseEntity<Map<String,Long>> createDictItem(@Valid @RequestBody PlatformDictionaryCommands.Item dto) {
        return ResponseEntity.status(201).body(Map.of("id",dictPlatformAdminService.createItem(dto)));
    }

    @PutMapping("/items/{id}")
    public ResponseEntity<Void> updateDictItem(
            @PathVariable("id") Long id,
            @Valid @RequestBody PlatformDictionaryCommands.Item dto
    ) {
        dictPlatformAdminService.updateItem(id, dto);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/items/{id}")
    public ResponseEntity<Void> deleteDictItem(@PathVariable("id") Long id) {
        dictPlatformAdminService.deleteItem(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/items/batch/delete")
    public ResponseEntity<Void> batchDeleteDictItems(@RequestBody PlatformDictionaryCommands.Batch ids) {
        dictPlatformAdminService.batchDeleteItems(ids);
        return ResponseEntity.noContent().build();
    }
}
