package com.tiny.platform.application.controller.role;

import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestResponseDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/platform/role-assignment-requests")
public class PlatformRoleAssignmentRequestController {

    private final PlatformRoleAssignmentRequestService platformRoleAssignmentRequestService;

    public PlatformRoleAssignmentRequestController(PlatformRoleAssignmentRequestService platformRoleAssignmentRequestService) {
        this.platformRoleAssignmentRequestService = platformRoleAssignmentRequestService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<PlatformRoleAssignmentRequestResponseDto>> list(
        @RequestParam(value = "targetUserId", required = false) Long targetUserId,
        @RequestParam(value = "status", required = false) String status,
        @PageableDefault(size = 20, sort = "requestedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(new PageResponse<>(
            platformRoleAssignmentRequestService.list(targetUserId, status, pageable)
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PlatformRoleAssignmentRequestResponseDto> detail(@PathVariable("id") Long id) {
        return ResponseEntity.ok(platformRoleAssignmentRequestService.detail(id));
    }

    @PostMapping("/precheck")
    public ResponseEntity<Void> precheck(@RequestBody PlatformRoleAssignmentRequestSubmitRequest body) {
        if (body == null) throw BusinessException.validationError("请求体不能为空");
        platformRoleAssignmentRequestService.precheckBatch(body.targetUserId(),body.roleIds(),body.actionType(),body.reason(),body.activationReviewDigest(),parseRequestedEndTime(body.requestedEndTime()),assignmentTargets(body.assignmentTargets()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping
    public ResponseEntity<java.util.List<PlatformRoleAssignmentRequestResponseDto>> submit(
        jakarta.servlet.http.HttpServletRequest request,
        @RequestBody PlatformRoleAssignmentRequestSubmitRequest body
    ) {
        if (body == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请求体不能为空");
        }
        return ResponseEntity.ok(platformRoleAssignmentRequestService.submitBatch(body.targetUserId(), body.roleIds(), body.actionType(), body.reason(),body.activationReviewDigest(),parseRequestedEndTime(body.requestedEndTime()),assignmentTargets(body.assignmentTargets())));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<PlatformRoleAssignmentRequestResponseDto> approve(
        jakarta.servlet.http.HttpServletRequest request,
        @PathVariable("id") Long id,
        @RequestBody(required = false) PlatformRoleAssignmentRequestReviewRequest body
    ) {
        return ResponseEntity.ok(platformRoleAssignmentRequestService.approve(id, toReviewDto(body)));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<PlatformRoleAssignmentRequestResponseDto> reject(
        jakarta.servlet.http.HttpServletRequest request,
        @PathVariable("id") Long id,
        @RequestBody(required = false) PlatformRoleAssignmentRequestReviewRequest body
    ) {
        return ResponseEntity.ok(platformRoleAssignmentRequestService.reject(id, toReviewDto(body)));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancel(
        jakarta.servlet.http.HttpServletRequest request,
        @PathVariable("id") Long id
    ) {
        platformRoleAssignmentRequestService.cancel(id);
        return ResponseEntity.noContent().build();
    }

    private static PlatformRoleAssignmentRequestReviewDto toReviewDto(PlatformRoleAssignmentRequestReviewRequest body) {
        if (body == null) {
            return new PlatformRoleAssignmentRequestReviewDto(null);
        }
        return new PlatformRoleAssignmentRequestReviewDto(body.comment(),body.activationReviewDigest());
    }

    public record PlatformRoleAssignmentRequestSubmitRequest(
        Long targetUserId,
        java.util.List<Long> roleIds,
        String actionType,
        String reason,
        String activationReviewDigest,
        String requestedEndTime,
        java.util.List<AssignmentTargetRequest> assignmentTargets
    ) {
        public PlatformRoleAssignmentRequestSubmitRequest(Long targetUserId,java.util.List<Long> roleIds,String actionType,String reason,String digest,String end){this(targetUserId,roleIds,actionType,reason,digest,end,null);}
        public PlatformRoleAssignmentRequestSubmitRequest { parseRequestedEndTime(requestedEndTime); }
        public PlatformRoleAssignmentRequestSubmitRequest(Long targetUserId,java.util.List<Long> roleIds,String actionType,String reason,String digest){this(targetUserId,roleIds,actionType,reason,digest,null);}
        public PlatformRoleAssignmentRequestSubmitRequest(Long targetUserId,java.util.List<Long> roleIds,String actionType,String reason){this(targetUserId,roleIds,actionType,reason,null,null);}
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void unknown(String field,Object value) { throw BusinessException.validationError("不支持的申请字段: " + field); }
    }

    public static final class ExactSourceStringDeserializer extends tools.jackson.databind.ValueDeserializer<String> {
        @Override public String deserialize(tools.jackson.core.JsonParser parser,tools.jackson.databind.DeserializationContext context) throws tools.jackson.core.JacksonException {
            if(parser.currentToken()!=tools.jackson.core.JsonToken.VALUE_STRING)return context.reportInputMismatch(String.class,"Exact source identity and revision require JSON strings");
            return parser.getString();
        }
    }
    public record AssignmentTargetRequest(Long roleId,
        @tools.jackson.databind.annotation.JsonDeserialize(using=ExactSourceStringDeserializer.class) String assignmentId,
        @tools.jackson.databind.annotation.JsonDeserialize(using=ExactSourceStringDeserializer.class) String expectedRevision) {
        public AssignmentTargetRequest { new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget(roleId,assignmentId,expectedRevision); }
        @com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String field,Object value){throw BusinessException.validationError("不支持的分配来源字段: "+field);}
    }
    private static java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> assignmentTargets(java.util.List<AssignmentTargetRequest> targets) {
        if(targets==null)return null;
        if(targets.stream().anyMatch(java.util.Objects::isNull))throw BusinessException.validationError("分配来源不能为空");
        return targets.stream().map(t->new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget(t.roleId(),t.assignmentId(),t.expectedRevision())).toList();
    }

    static java.time.Instant parseRequestedEndTime(String text) {
        if(text==null)return null;
        try {
            if(text.isBlank() || !text.equals(text.trim()))throw new IllegalArgumentException();
            return java.time.OffsetDateTime.parse(text,java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        } catch(java.time.DateTimeException | IllegalArgumentException invalid) {
            throw BusinessException.validationError("授权到期时间必须为带时区偏移的 ISO 时间");
        }
    }

    public record PlatformRoleAssignmentRequestReviewRequest(
        String comment,
        String activationReviewDigest
    ) {
        public PlatformRoleAssignmentRequestReviewRequest(String comment){this(comment,null);}
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void unknown(String field,Object value) { throw BusinessException.validationError("审批不得修改申请内容: " + field); }
    }
}
