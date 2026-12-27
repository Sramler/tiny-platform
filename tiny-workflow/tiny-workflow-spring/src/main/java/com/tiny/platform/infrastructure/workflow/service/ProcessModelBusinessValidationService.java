package com.tiny.platform.infrastructure.workflow.service;

import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import com.tiny.platform.workflow.api.WorkflowModelInvariantResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ProcessModelBusinessValidationService {

    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String TP_BUSINESS_MODULE = "tp:businessModule";
    private static final String TP_START_PERMISSION = "tp:startPermission";
    private static final String TP_APPROVE_PERMISSION = "tp:approvePermission";
    private static final String TP_MANAGE_PERMISSION = "tp:managePermission";
    private static final String TP_ROLE_CODES = "tp:roleCodes";
    private static final Pattern FORM_KEY_PATTERN = Pattern.compile("[A-Za-z0-9_./:-]+");
    private static final Pattern CONNECTOR_EXPRESSION_PATTERN = Pattern.compile("\\$\\{[a-z][A-Za-z0-9]*Connector}");
    /** PBAC direct-assignment candidate group: platform-role:&lt;numeric roleId&gt;. */
    private static final Pattern PLATFORM_ROLE_REF = Pattern.compile("platform-role:([1-9][0-9]{0,18})");
    private static final Pattern SIMPLE_EXPRESSION = Pattern.compile("\\$\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}");

    private final RoleRepository roleRepository;
    private final WorkflowModelInvariantResolver invariantResolver;

    /** Used by unit tests and by callers that publish no process-specific skeleton. */
    public ProcessModelBusinessValidationService(RoleRepository roleRepository) {
        this(roleRepository, new WorkflowModelInvariantResolver(List.of()));
    }

    /**
     * Spring entry point: the shared resolver bean carries every process-owned skeleton
     * declaration, so deployment validation and the runtime trust root enforce one rule set.
     * The explicit form is retained for unit tests that supply their own declaration.
     */
    @Autowired
    public ProcessModelBusinessValidationService(RoleRepository roleRepository,
                                                 WorkflowModelInvariantResolver invariantResolver) {
        this.roleRepository = roleRepository;
        this.invariantResolver = invariantResolver;
    }

    public BusinessValidationResult validate(String bpmnXml, ProcessModelScopeType scopeType, Long tenantId) {
        if (bpmnXml == null || bpmnXml.isBlank()) {
            return new BusinessValidationResult(List.of("BPMN XML 不能为空"), List.of());
        }

        try {
            Document document = parseXml(bpmnXml);
            String processId = readProcessId(document);
            Map<String, String> processProperties = readCamundaProperties(document);
            List<UserTaskReference> userTasks = readUserTasks(document);
            List<ServiceTaskReference> serviceTasks = readServiceTasks(document);
            Set<String> initiatorVariables = readInitiatorVariables(document);
            BusinessValidationResult result = validateReferences(processProperties, userTasks, serviceTasks,
                initiatorVariables, scopeType, tenantId);
            // Process-specific skeleton rules are additive: generic errors/warnings stay untouched.
            List<String> skeletonErrors = invariantResolver.validate(processId, document);
            if (skeletonErrors.isEmpty()) {
                return result;
            }
            List<String> errors = new ArrayList<>(result.errors());
            errors.addAll(skeletonErrors);
            return new BusinessValidationResult(List.copyOf(errors), result.warnings());
        } catch (Exception ex) {
            return new BusinessValidationResult(
                List.of("业务引用校验无法解析 BPMN XML: " + ex.getMessage()),
                List.of()
            );
        }
    }

    private BusinessValidationResult validateReferences(
        Map<String, String> processProperties,
        List<UserTaskReference> userTasks,
        List<ServiceTaskReference> serviceTasks,
        Set<String> initiatorVariables,
        ProcessModelScopeType scopeType,
        Long tenantId
    ) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean hasTpMetadata = processProperties.keySet().stream().anyMatch(key -> key.startsWith("tp:"));
        Long lookupTenantId = ProcessModelScopeType.PLATFORM.equals(scopeType) ? null : tenantId;

        if (hasTpMetadata) {
            requireProperty(processProperties, TP_BUSINESS_MODULE, errors);
            requireProperty(processProperties, TP_ROLE_CODES, errors);
        } else {
            warnings.add("流程未声明 tp:* 业务元数据，当前仅完成 BPMN 结构校验与节点基础检查");
        }

        for (String key : List.of(TP_START_PERMISSION, TP_APPROVE_PERMISSION, TP_MANAGE_PERMISSION)) {
            if (processProperties.containsKey(key)) errors.add("BPMN 不再承载权限表达式，请迁移到 PBAC 策略: " + key);
        }

        Set<String> declaredRoleCodes = new LinkedHashSet<>(splitCsv(processProperties.get(TP_ROLE_CODES)));
        Set<String> candidateRoleCodes = new LinkedHashSet<>();
        Set<Long> platformRoleIds = new LinkedHashSet<>();
        for (UserTaskReference task : userTasks) {
            String label = task.label();
            boolean assigned = task.assignee() != null;

            // Camunda 引擎的唯一指派硬约束（官方文档 Constraints）。
            if (task.humanPerformer() && assigned) {
                errors.add("用户任务 " + label + " 同时声明 camunda:assignee 与 humanPerformer（Camunda 引擎禁止）");
            }
            // 拍板 A：第一版只放开 assignee 与 candidateGroups，明确拒绝 candidateUsers，
            // 避免「不解析也不校验」留下静默的校验盲区。
            if (!task.candidateUsers().isEmpty()) {
                errors.add("用户任务 " + label + " 声明了 camunda:candidateUsers，第一版不支持，"
                    + "请改用 camunda:assignee 或 camunda:candidateGroups");
            }
            // 官方 ${starter} 范式会把任务派回发起人，本项目防自审下必须禁用。
            if (assigned && referencesInitiator(task.assignee(), initiatorVariables)) {
                errors.add("用户任务 " + label + " 的 camunda:assignee 引用了流程发起人 " + task.assignee()
                    + "，违反防自审约束（禁止 camunda:initiator + ${starter} 范式）");
            }
            // 已声明 assignee 时不再要求候选组；否则仍按原分级检查。
            if (!assigned && task.candidateGroups().isEmpty()) {
                if (hasTpMetadata) {
                    errors.add("用户任务 " + label + " 未配置 camunda:candidateGroups");
                } else {
                    warnings.add("用户任务 " + label + " 未配置候选组");
                }
            }
            // assignee 与候选组共存引擎允许，但候选组会被语义遮蔽 —— 定为 warning 而非 error。
            if (assigned && !task.candidateGroups().isEmpty()) {
                warnings.add("用户任务 " + label + " 同时声明 camunda:assignee 与 camunda:candidateGroups；"
                    + "有 assignee 的任务只进入该人的个人任务列表，候选组将被遮蔽");
            }
            if (task.formKey() == null || task.formKey().isBlank()) {
                if (hasTpMetadata) {
                    errors.add("用户任务 " + label + " 未配置 camunda:formKey");
                } else {
                    warnings.add("用户任务 " + label + " 未配置表单 Key");
                }
            } else if (!FORM_KEY_PATTERN.matcher(task.formKey()).matches()) {
                errors.add("用户任务 " + label + " 的 formKey 格式非法: " + task.formKey());
            }
            for (String group : task.candidateGroups()) {
                Matcher platformRole = PLATFORM_ROLE_REF.matcher(group.trim());
                if (platformRole.matches()) {
                    // PBAC 直指派用的是数字 roleId，不走 tp:roleCodes（那是业务编码）。
                    platformRoleIds.add(Long.parseLong(platformRole.group(1)));
                    continue;
                }
                String roleCode = toRoleCode(group);
                candidateRoleCodes.add(roleCode);
                if (!declaredRoleCodes.isEmpty() && !declaredRoleCodes.contains(roleCode)) {
                    errors.add("用户任务 " + label + " 的候选组 " + group
                        + " 未包含在 tp:roleCodes 中");
                }
            }
        }

        Set<String> roleCodesToValidate = new LinkedHashSet<>(declaredRoleCodes);
        roleCodesToValidate.addAll(candidateRoleCodes);
        validateRoleCodes(roleCodesToValidate, lookupTenantId, errors);
        validatePlatformRoleIds(platformRoleIds, lookupTenantId, errors);

        for (ServiceTaskReference task : serviceTasks) {
            if (task.delegateExpression() == null || task.delegateExpression().isBlank()) {
                if (hasTpMetadata) {
                    errors.add("服务任务 " + task.label() + " 未配置 camunda:delegateExpression");
                } else {
                    warnings.add("服务任务 " + task.label() + " 未配置 delegateExpression");
                }
            } else if (!CONNECTOR_EXPRESSION_PATTERN.matcher(task.delegateExpression()).matches()) {
                errors.add("服务任务 " + task.label() + " 的 delegateExpression 必须形如 ${xxxConnector}: "
                    + task.delegateExpression());
            }
        }

        if (!userTasks.isEmpty()) {
            warnings.add("表单注册中心尚未接入当前校验链，本次仅校验 formKey 非空与格式");
        }
        if (!serviceTasks.isEmpty()) {
            warnings.add("连接器注册中心尚未接入当前校验链，本次仅校验 delegateExpression 格式");
        }
        return new BusinessValidationResult(List.copyOf(errors), List.copyOf(warnings));
    }

    private void validateRoleCodes(Set<String> roleCodes, Long tenantId, List<String> errors) {
        if (roleCodes.isEmpty()) {
            return;
        }
        Set<String> found = new LinkedHashSet<>(
            roleRepository.findEnabledRoleCodesByTenantIdAndCodes(tenantId, List.copyOf(roleCodes))
        );
        roleCodes.stream()
            .filter(code -> !found.contains(code))
            .forEach(code -> errors.add("角色不存在、未启用或不属于当前 scope: " + code));
    }

    private void validatePlatformRoleIds(Set<Long> roleIds, Long tenantId, List<String> errors) {
        if (roleIds.isEmpty()) {
            return;
        }
        Set<String> found = new LinkedHashSet<>(
            roleRepository.findEnabledRoleIdsByTenantIdAndIds(tenantId, List.copyOf(roleIds))
        );
        roleIds.stream()
            .filter(id -> !found.contains(Long.toString(id)))
            .forEach(id -> errors.add("平台角色不存在、未启用或不属于当前 scope: platform-role:" + id));
    }

    /** Collects camunda:initiator variable names so ${starter}-style assignees can be rejected. */
    private static Set<String> readInitiatorVariables(Document document) {
        Set<String> variables = new LinkedHashSet<>();
        NodeList starts = document.getElementsByTagNameNS("*", "startEvent");
        for (int index = 0; index < starts.getLength(); index++) {
            if (starts.item(index) instanceof Element start) {
                String variable = blankToNull(attribute(start, "initiator"));
                if (variable != null) {
                    variables.add(variable);
                }
            }
        }
        return variables;
    }

    private static boolean referencesInitiator(String assignee, Set<String> initiatorVariables) {
        if (assignee == null || initiatorVariables.isEmpty()) {
            return false;
        }
        Matcher expression = SIMPLE_EXPRESSION.matcher(assignee);
        return expression.matches() && initiatorVariables.contains(expression.group(1));
    }

    private static void requireProperty(Map<String, String> properties, String name, List<String> errors) {
        String value = properties.get(name);
        if (value == null || value.isBlank()) {
            errors.add("流程缺少业务属性 " + name);
        }
    }

    private static Document parseXml(String bpmnXml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        disableXmlExternalEntities(factory);
        InputSource source = new InputSource(new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)));
        return factory.newDocumentBuilder().parse(source);
    }

    private static String readProcessId(Document document) {
        NodeList processes = document.getElementsByTagNameNS("*", "process");
        return processes.getLength() > 0 && processes.item(0) instanceof Element process
            ? blankToNull(process.getAttribute("id")) : null;
    }

    private static Map<String, String> readCamundaProperties(Document document) {
        Map<String, String> properties = new LinkedHashMap<>();
        NodeList propertyNodes = document.getElementsByTagNameNS("*", "property");
        for (int index = 0; index < propertyNodes.getLength(); index++) {
            Node node = propertyNodes.item(index);
            if (node instanceof Element property) {
                String name = blankToNull(property.getAttribute("name"));
                String value = blankToNull(property.getAttribute("value"));
                if (name != null && name.startsWith("tp:")) {
                    properties.put(name, value);
                }
            }
        }
        return properties;
    }

    private static List<UserTaskReference> readUserTasks(Document document) {
        List<UserTaskReference> tasks = new ArrayList<>();
        NodeList taskNodes = document.getElementsByTagNameNS("*", "userTask");
        for (int index = 0; index < taskNodes.getLength(); index++) {
            Node node = taskNodes.item(index);
            if (node instanceof Element task) {
                tasks.add(new UserTaskReference(
                    blankToNull(task.getAttribute("id")),
                    blankToNull(task.getAttribute("name")),
                    splitCsv(attribute(task, "candidateGroups")),
                    splitCsv(attribute(task, "candidateUsers")),
                    blankToNull(attribute(task, "assignee")),
                    task.getElementsByTagNameNS("*", "humanPerformer").getLength() > 0,
                    blankToNull(attribute(task, "formKey"))
                ));
            }
        }
        return tasks;
    }

    private static List<ServiceTaskReference> readServiceTasks(Document document) {
        List<ServiceTaskReference> tasks = new ArrayList<>();
        NodeList taskNodes = document.getElementsByTagNameNS("*", "serviceTask");
        for (int index = 0; index < taskNodes.getLength(); index++) {
            Node node = taskNodes.item(index);
            if (node instanceof Element task) {
                tasks.add(new ServiceTaskReference(
                    blankToNull(task.getAttribute("id")),
                    blankToNull(task.getAttribute("name")),
                    blankToNull(attribute(task, "delegateExpression"))
                ));
            }
        }
        return tasks;
    }

    private static String attribute(Element element, String localName) {
        String namespaced = blankToNull(element.getAttributeNS(CAMUNDA_NS, localName));
        if (namespaced != null) {
            return namespaced;
        }
        String prefixed = blankToNull(element.getAttribute("camunda:" + localName));
        if (prefixed != null) {
            return prefixed;
        }
        return blankToNull(element.getAttribute(localName));
    }

    private static List<String> splitCsv(String value) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (String item : normalized.split("[,;]")) {
            String trimmed = blankToNull(item);
            if (trimmed != null && !values.contains(trimmed)) {
                values.add(trimmed);
            }
        }
        return values;
    }

    private static String toRoleCode(String candidateGroup) {
        String normalized = candidateGroup.trim().toUpperCase(Locale.ROOT);
        return normalized.startsWith("ROLE_") ? normalized : "ROLE_" + normalized;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void disableXmlExternalEntities(DocumentBuilderFactory factory) {
        trySetFeature(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
        trySetFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
        trySetFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
        trySetFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        trySetAttribute(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        trySetAttribute(factory, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
    }

    private static void trySetFeature(DocumentBuilderFactory factory, String feature, boolean enabled) {
        try {
            factory.setFeature(feature, enabled);
        } catch (Exception ignored) {
        }
    }

    private static void trySetAttribute(DocumentBuilderFactory factory, String attribute, String value) {
        try {
            factory.setAttribute(attribute, value);
        } catch (IllegalArgumentException ignored) {
        }
    }

    public record BusinessValidationResult(
        List<String> errors,
        List<String> warnings
    ) {
        public static BusinessValidationResult empty() {
            return new BusinessValidationResult(List.of(), List.of());
        }

        public boolean valid() {
            return errors == null || errors.isEmpty();
        }
    }

    private record UserTaskReference(
        String id,
        String name,
        List<String> candidateGroups,
        List<String> candidateUsers,
        String assignee,
        boolean humanPerformer,
        String formKey
    ) {
        String label() {
            return name == null ? id : name + "(" + id + ")";
        }
    }

    private record ServiceTaskReference(
        String id,
        String name,
        String delegateExpression
    ) {
        String label() {
            return name == null ? id : name + "(" + id + ")";
        }
    }
}
