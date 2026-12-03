package com.tiny.platform.application.controller.dict;

import com.tiny.platform.core.dict.dto.*;
import com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 字典管理控制器
 */
@RestController
@RequestMapping("/dict")
public class DictController {

    private final PbacTenantDictionaryService dictionary;

    public DictController(PbacTenantDictionaryService dictionary) { this.dictionary = dictionary; }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<org.springframework.http.ProblemDetail> invalidCommand() {
        return ResponseEntity.badRequest().body(org.springframework.http.ProblemDetail.forStatusAndDetail(
            org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid tenant dictionary request"));
    }

    // ==================== 字典类型管理 ====================

    /**
     * 分页查询字典类型
     */
    @GetMapping("/types")
    public ResponseEntity<PageResponse<DictTypeResponseDto>> getDictTypes(
            @Valid DictTypeQueryDto query,
            @PageableDefault(size = 10, sort = "sortOrder", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        Page<DictTypeResponseDto> page = dictionary.queryTypes(query, pageable);
        return ResponseEntity.ok(new PageResponse<>(page));
    }

    /**
     * 根据ID获取字典类型详情
     */
    @GetMapping("/types/{id}")
    public ResponseEntity<DictTypeResponseDto> getDictType(@PathVariable("id") Long id) {
        return dictionary.findTypeById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 根据字典编码获取字典类型
     */
    @GetMapping("/types/code/{dictCode}")
    public ResponseEntity<DictTypeResponseDto> getDictTypeByCode(@PathVariable("dictCode") String dictCode) {
        return dictionary.findTypeByCode(dictCode)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 创建字典类型
     */
    @PostMapping("/types")
    public ResponseEntity<Map<String,Long>> createDictType(@Valid @RequestBody TenantDictionaryCommands.Type dto) {
        return ResponseEntity.status(201).body(Map.of("id", dictionary.createType(dto)));
    }

    /**
     * 更新字典类型
     */
    @PutMapping("/types/{id}")
    public ResponseEntity<Void> updateDictType(
            @PathVariable("id") Long id,
            @Valid @RequestBody TenantDictionaryCommands.Type dto
    ) {
        dictionary.updateType(id, dto);
        return ResponseEntity.noContent().build();
    }

    /**
     * 删除字典类型
     */
    @DeleteMapping("/types/{id}")
    public ResponseEntity<Void> deleteDictType(@PathVariable("id") Long id) {
        dictionary.deleteType(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 批量删除字典类型
     */
    @PostMapping("/types/batch/delete")
    public ResponseEntity<Void> batchDeleteDictTypes(@RequestBody TenantDictionaryCommands.Batch ids) {
        dictionary.batchDeleteTypes(ids);
        return ResponseEntity.noContent().build();
    }

    /**
     * 查询当前租户可见的字典类型（平台 + 当前租户）
     */
    @GetMapping("/types/current")
    public ResponseEntity<List<DictTypeResponseDto>> getVisibleDictTypes() {
        List<DictTypeResponseDto> dictTypes = dictionary.currentTypes();
        return ResponseEntity.ok(dictTypes);
    }

    // ==================== 字典项管理 ====================

    /**
     * 分页查询字典项
     */
    @GetMapping("/items")
    public ResponseEntity<PageResponse<DictItemResponseDto>> getDictItems(
            @Valid DictItemQueryDto query,
            @PageableDefault(size = 10, sort = "sortOrder", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        Page<DictItemResponseDto> page = dictionary.queryItems(query, pageable);
        return ResponseEntity.ok(new PageResponse<>(page));
    }

    /**
     * 根据ID获取字典项详情
     */
    @GetMapping("/items/{id}")
    public ResponseEntity<DictItemResponseDto> getDictItem(@PathVariable("id") Long id) {
        return dictionary.findItemById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 根据字典类型ID获取字典项列表
     */
    @GetMapping("/items/type/{dictTypeId}")
    public ResponseEntity<List<DictItemResponseDto>> getDictItemsByType(@PathVariable("dictTypeId") Long dictTypeId) {
        List<DictItemResponseDto> items = dictionary.findItemsByType(dictTypeId);
        return ResponseEntity.ok(items);
    }

    /**
     * 根据字典编码获取字典项列表（支持多租户）
     */
    @GetMapping("/items/code/{dictCode}")
    public ResponseEntity<List<DictItemResponseDto>> getDictItemsByCode(@PathVariable("dictCode") String dictCode) {
        List<DictItemResponseDto> items = dictionary.findItemsByCode(dictCode);
        return ResponseEntity.ok(items);
    }

    /**
     * 根据字典编码获取字典映射（value -> label）
     */
    @GetMapping("/items/map/{dictCode}")
    public ResponseEntity<Map<String, String>> getDictMap(@PathVariable("dictCode") String dictCode) {
        Map<String, String> map = dictionary.getDictMap(dictCode);
        return ResponseEntity.ok(map);
    }

    /**
     * 根据字典编码和值获取标签
     */
    @GetMapping("/items/label/{dictCode}/{value}")
    public ResponseEntity<String> getLabel(
            @PathVariable("dictCode") String dictCode,
            @PathVariable("value") String value
    ) {
        String label = dictionary.getLabel(dictCode, value);
        return ResponseEntity.ok(label);
    }

    /**
     * 创建字典项
     */
    @PostMapping("/items")
    public ResponseEntity<Map<String,Long>> createDictItem(@Valid @RequestBody TenantDictionaryCommands.Item dto) {
        return ResponseEntity.status(201).body(Map.of("id", dictionary.createItem(dto)));
    }

    /**
     * 更新字典项
     */
    @PutMapping("/items/{id}")
    public ResponseEntity<Void> updateDictItem(
            @PathVariable("id") Long id,
            @Valid @RequestBody TenantDictionaryCommands.Item dto
    ) {
        dictionary.updateItem(id, dto);
        return ResponseEntity.noContent().build();
    }

    /**
     * 删除字典项
     */
    @DeleteMapping("/items/{id}")
    public ResponseEntity<Void> deleteDictItem(@PathVariable("id") Long id) {
        dictionary.deleteItem(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 批量删除字典项
     */
    @PostMapping("/items/batch/delete")
    public ResponseEntity<Void> batchDeleteDictItems(@RequestBody TenantDictionaryCommands.Batch ids) {
        dictionary.batchDeleteItems(ids);
        return ResponseEntity.noContent().build();
    }
    @GetMapping("/types/{dictTypeId}/overlay-candidates")
    public ResponseEntity<List<DictItemResponseDto>> overlayCandidates(@PathVariable("dictTypeId") long type) {
        return ResponseEntity.ok(dictionary.overlayCandidates(type));
    }
    @GetMapping("/overlays/{id}")
    public ResponseEntity<DictItemResponseDto> overlayDetail(@PathVariable("id") long id) {
        return dictionary.overlayDetail(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
    @PostMapping("/overlays")
    public ResponseEntity<Map<String,Long>> createOverlay(@RequestBody TenantDictionaryCommands.OverlayCreate command) {
        return ResponseEntity.status(201).body(Map.of("id",dictionary.createOverlay(command)));
    }
    @PutMapping("/overlays/{id}")
    public ResponseEntity<Void> updateOverlay(@PathVariable("id") long id,@RequestBody TenantDictionaryCommands.OverlayUpdate command) {
        dictionary.updateOverlay(id,command);return ResponseEntity.noContent().build();
    }
    @DeleteMapping("/overlays/{id}")
    public ResponseEntity<Void> deleteOverlay(@PathVariable("id") long id) {
        dictionary.deleteOverlay(id);return ResponseEntity.noContent().build();
    }
}
