package com.tiny.platform.boot;

import com.tiny.platform.workflow.api.WorkflowModelInvariantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * v4 skeleton invariants for the document approval process.
 *
 * <p>These are the ids, edges, gateway conditions, messages and listener bindings that
 * {@code DemoUsageApprovalWorkflowAdapter} addresses by string literal. They replace the
 * tamper-detection half of the byte lock: graphical (bpmndi) noise and attribute ordering are
 * ignored, but every load-bearing literal is pinned. The baseline is
 * {@code processes/demo-usage-approval-return-withdraw.xml} (v4), not the older canonical model.
 *
 * <p>Declared as a separate component on purpose: the adapter is the process implementation,
 * not a model validator. This declaration is dispatched by process key from
 * {@code WorkflowModelInvariantResolver} and runs in the existing deployment validation chain.
 */
@Component
public final class DemoUsageApprovalModelInvariants implements WorkflowModelInvariantSource {

    static final String KEY = "tiny_demo_usage_approval";
    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String LISTENER_BEAN = "${demoUsageApprovalWorkflow}";

    /** Node ids the adapter looks up by literal (draft 1.2); node *types* are intentionally free. */
    private static final Set<String> REQUIRED_NODE_IDS = Set.of(
        "opened", "awaitSubmission", "review", "decision", "awaitResubmission",
        "approved", "returned", "withdrawn", "withdrawRequested", "withdrawReturned");

    /** Message names behind the two withdraw paths (draft 1.4). */
    private static final Set<String> REQUIRED_MESSAGES = Set.of(
        "demo_usage_document_withdraw", "demo_usage_document_withdraw_returned");

    /** The only two values the decision gateway may branch on (draft 1.3). */
    private static final Set<String> REQUIRED_DECISIONS = Set.of("APPROVE", "RETURN");

    /**
     * Directed edges that keep the state machine closed (draft 1.6).
     * {@code awaitSubmission>review} is deliberately NOT here: the submission path is validated
     * separately (see {@link #checkSubmissionPath}) so that both the already-deployed v4
     * baseline (direct edge) and the current canonical model (via the draftDecision gateway
     * that restores logical deletion) remain trusted definitions.
     */
    private static final Set<String> REQUIRED_EDGES = Set.of(
        "opened>awaitSubmission", "review>decision",
        "decision>approved", "decision>returned",
        "withdrawRequested>withdrawn", "withdrawn>awaitSubmission",
        "returned>awaitResubmission", "awaitResubmission>review",
        "withdrawReturned>awaitSubmission");

    /** Listener events that must be bound to each node (draft 1.5) — silent failures otherwise. */
    private static final Map<String, Set<String>> REQUIRED_LISTENERS = Map.of(
        "opened", Set.of("execution:end"),
        "awaitSubmission", Set.of("execution:end"),
        "review", Set.of("task:create", "task:assignment", "task:complete", "task:delete"),
        "approved", Set.of("execution:start"),
        "returned", Set.of("execution:start"),
        "withdrawn", Set.of("execution:start"),
        "withdrawReturned", Set.of("execution:end"));

    private static final Pattern DECISION_LITERAL = Pattern.compile("'\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*'");

    @Override
    public String processDefinitionKey() {
        return KEY;
    }

    @Override
    public List<String> validate(Document bpmn) {
        List<String> errors = new ArrayList<>();
        if (bpmn == null) {
            return List.of("BPMN 文档为空");
        }

        Map<String, Element> byId = indexById(bpmn);
        checkProcess(bpmn, errors);
        checkNodeIds(byId, errors);
        checkBoundaries(byId, errors);
        checkMessages(bpmn, errors);
        checkDecisions(bpmn, errors);
        checkListeners(bpmn, byId, errors);
        checkTopology(bpmn, byId, errors);
        checkSubmissionPath(bpmn, byId, errors);
        return List.copyOf(errors);
    }

    private static void checkProcess(Document bpmn, List<String> errors) {
        NodeList processes = bpmn.getElementsByTagNameNS("*", "process");
        if (processes.getLength() != 1) {
            errors.add("必须且仅有一个 executable process，实际 " + processes.getLength() + " 个");
            return;
        }
        Element process = (Element) processes.item(0);
        if (!KEY.equals(process.getAttribute("id"))) {
            errors.add("process@id 必须为 " + KEY + "，实际 " + process.getAttribute("id"));
        }
        if (!"true".equals(process.getAttribute("isExecutable"))) {
            errors.add("process@isExecutable 必须为 true");
        }
        String ttl = camundaAttribute(process, "historyTimeToLive");
        if (!"30".equals(ttl)) {
            errors.add("camunda:historyTimeToLive 必须为 30（审计留存基准），实际 " + ttl);
        }
    }

    private static void checkNodeIds(Map<String, Element> byId, List<String> errors) {
        for (String id : REQUIRED_NODE_IDS) {
            if (!byId.containsKey(id)) {
                errors.add("缺少节点 " + id + "（adapter 按字符串硬查）");
            }
        }
    }

    private static void checkBoundaries(Map<String, Element> byId, List<String> errors) {
        checkBoundary(byId, errors, "withdrawRequested", "review");
        // v3 wrote this as an intermediateCatchEvent and broke the returned-withdraw path.
        checkBoundary(byId, errors, "withdrawReturned", "awaitResubmission");
    }

    private static void checkBoundary(Map<String, Element> byId, List<String> errors,
                                      String id, String attachedTo) {
        Element boundary = byId.get(id);
        if (boundary == null) return; // already reported by checkNodeIds
        if (!"boundaryEvent".equals(boundary.getLocalName())) {
            errors.add(id + " 必须是 boundaryEvent，实际 " + boundary.getLocalName());
            return;
        }
        if (!attachedTo.equals(boundary.getAttribute("attachedToRef"))) {
            errors.add(id + " 必须 attachedToRef=" + attachedTo
                + "，实际 " + boundary.getAttribute("attachedToRef"));
        }
        // Camunda defaults cancelActivity to true; only an explicit false changes the semantics.
        if ("false".equals(boundary.getAttribute("cancelActivity"))) {
            errors.add(id + " 的 cancelActivity 不得为 false");
        }
        if (elements(boundary, "messageEventDefinition").isEmpty()) {
            errors.add(id + " 缺少 messageEventDefinition");
        }
    }

    private static void checkMessages(Document bpmn, List<String> errors) {
        Set<String> names = new LinkedHashSet<>();
        for (Element message : elements(bpmn, "message")) {
            names.add(message.getAttribute("name"));
        }
        for (String required : REQUIRED_MESSAGES) {
            if (!names.contains(required)) {
                errors.add("缺少 message " + required);
            }
        }
    }

    private static void checkDecisions(Document bpmn, List<String> errors) {
        Set<String> values = new LinkedHashSet<>();
        for (Element flow : elements(bpmn, "sequenceFlow")) {
            for (Element condition : elements(flow, "conditionExpression")) {
                String text = condition.getTextContent();
                if (text == null || !text.contains("documentDecision")) continue;
                if (!"decision".equals(flow.getAttribute("sourceRef"))) {
                    errors.add("documentDecision 条件只能挂在 decision 网关出口："
                        + flow.getAttribute("id"));
                }
                Matcher literal = DECISION_LITERAL.matcher(text);
                if (!literal.find()) {
                    errors.add("无法解析 documentDecision 条件：" + text.trim());
                } else {
                    values.add(literal.group(1));
                }
            }
        }
        if (!values.equals(REQUIRED_DECISIONS)) {
            errors.add("decision 网关的 documentDecision 分支必须恰好为 APPROVE / RETURN，实际 " + values);
        }
    }

    private static void checkListeners(Document bpmn, Map<String, Element> byId, List<String> errors) {
        List<Element> all = new ArrayList<>(elements(bpmn, "executionListener"));
        all.addAll(elements(bpmn, "taskListener"));
        for (Element listener : all) {
            String bean = listener.getAttribute("delegateExpression");
            if (!LISTENER_BEAN.equals(bean)) {
                errors.add("监听器未指向 " + LISTENER_BEAN + "，实际 " + bean);
            }
        }
        for (Map.Entry<String, Set<String>> required : REQUIRED_LISTENERS.entrySet()) {
            Element node = byId.get(required.getKey());
            if (node == null) continue;
            Set<String> actual = new LinkedHashSet<>();
            for (Element listener : elements(node, "executionListener")) {
                actual.add("execution:" + listener.getAttribute("event"));
            }
            for (Element listener : elements(node, "taskListener")) {
                actual.add("task:" + listener.getAttribute("event"));
            }
            for (String event : required.getValue()) {
                if (!actual.contains(event)) {
                    errors.add("节点 " + required.getKey() + " 缺少监听器 " + event);
                }
            }
        }
    }

    private static void checkTopology(Document bpmn, Map<String, Element> byId, List<String> errors) {
        for (Element flow : elements(bpmn, "sequenceFlow")) {
            String source = flow.getAttribute("sourceRef");
            String target = flow.getAttribute("targetRef");
            if (!byId.containsKey(source)) {
                errors.add("连线 " + flow.getAttribute("id") + " 的 sourceRef 不存在：" + source);
            }
            if (!byId.containsKey(target)) {
                errors.add("连线 " + flow.getAttribute("id") + " 的 targetRef 不存在：" + target);
            }
        }
        Set<String> edges = collectEdges(bpmn);
        for (String required : REQUIRED_EDGES) {
            if (!edges.contains(required)) {
                errors.add("缺少连线 " + required);
            }
        }
    }

    /**
     * The submission path has two legal shapes (draft 5.2 / decision A):
     * <ol>
     *   <li>direct {@code awaitSubmission>review} — the already-deployed v4 baseline, kept
     *       trusted so its one live instance is never orphaned;</li>
     *   <li>gated {@code awaitSubmission>draftDecision>review} plus a
     *       {@code draftDecision>discarded} end event guarded by a {@code documentDiscard}
     *       condition — the canonical model, which restores logical deletion.</li>
     * </ol>
     * A gated path must be complete: a missing/guardless discard outlet silently re-breaks
     * {@code discard()}, exactly the failure this step exists to fix.
     */
    private static void checkSubmissionPath(Document bpmn, Map<String, Element> byId, List<String> errors) {
        Set<String> edges = collectEdges(bpmn);
        boolean direct = edges.contains("awaitSubmission>review");
        boolean gated = edges.contains("awaitSubmission>draftDecision")
            && edges.contains("draftDecision>review");
        if (!direct && !gated) {
            errors.add("缺少提交路径：awaitSubmission>review 或 awaitSubmission>draftDecision>review");
            return;
        }
        if (!gated) {
            return; // direct shape is the deployed v4 baseline, which has no discard outlet
        }
        Element gateway = byId.get("draftDecision");
        if (gateway == null || !"exclusiveGateway".equals(gateway.getLocalName())) {
            errors.add("draftDecision 必须是 exclusiveGateway");
            return;
        }
        Element defaultFlow = byId.get(gateway.getAttribute("default"));
        if (defaultFlow == null || !"review".equals(defaultFlow.getAttribute("targetRef"))) {
            errors.add("draftDecision 的 default 出口必须指向 review（正常提交不得误入逻辑删除）");
        }
        if (!edges.contains("draftDecision>discarded")) {
            errors.add("缺少连线 draftDecision>discarded（逻辑删除出口）");
        }
        Element discarded = byId.get("discarded");
        if (discarded == null || !"endEvent".equals(discarded.getLocalName())) {
            errors.add("缺少 endEvent discarded（逻辑删除终态）");
        }
        boolean guarded = false;
        for (Element flow : elements(bpmn, "sequenceFlow")) {
            if (!"draftDecision".equals(flow.getAttribute("sourceRef"))
                || !"discarded".equals(flow.getAttribute("targetRef"))) {
                continue;
            }
            for (Element condition : elements(flow, "conditionExpression")) {
                String text = condition.getTextContent();
                if (text != null && text.contains("documentDiscard")) {
                    guarded = true;
                }
            }
        }
        if (!guarded) {
            errors.add("discardFlow 必须带 documentDiscard 条件表达式，否则提交会被误删");
        }
    }

    private static Set<String> collectEdges(Document bpmn) {
        Set<String> edges = new LinkedHashSet<>();
        for (Element flow : elements(bpmn, "sequenceFlow")) {
            edges.add(flow.getAttribute("sourceRef") + ">" + flow.getAttribute("targetRef"));
        }
        return edges;
    }

    private static Map<String, Element> indexById(Document bpmn) {
        Map<String, Element> byId = new LinkedHashMap<>();
        NodeList all = bpmn.getElementsByTagName("*");
        for (int index = 0; index < all.getLength(); index++) {
            if (all.item(index) instanceof Element element) {
                String id = element.getAttribute("id");
                if (id != null && !id.isBlank()) {
                    byId.putIfAbsent(id, element);
                }
            }
        }
        return byId;
    }

    private static List<Element> elements(Node root, String localName) {
        NodeList nodes = root instanceof Document document
            ? document.getElementsByTagNameNS("*", localName)
            : root instanceof Element element
                ? element.getElementsByTagNameNS("*", localName)
                : null;
        if (nodes == null) return List.of();
        List<Element> found = new ArrayList<>();
        for (int index = 0; index < nodes.getLength(); index++) {
            if (nodes.item(index) instanceof Element element) {
                found.add(element);
            }
        }
        return found;
    }

    private static String camundaAttribute(Element element, String localName) {
        String namespaced = element.getAttributeNS(CAMUNDA_NS, localName);
        if (namespaced != null && !namespaced.isBlank()) return namespaced;
        return element.getAttribute("camunda:" + localName);
    }
}
