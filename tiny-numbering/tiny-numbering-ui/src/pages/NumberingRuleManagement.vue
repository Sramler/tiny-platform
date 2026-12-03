<template>
  <div class="numbering-page">
    <a-row v-if="showTenantGovernance" :gutter="16" class="governance-row">
      <a-col v-if="canQuotaRead" :span="8">
        <a-card title="套餐与配额" :loading="quotaLoading">
          <a-alert v-if="quotaError" type="warning" show-icon :message="quotaError" />
          <a-descriptions v-if="quota" :column="1" size="small">
            <a-descriptions-item label="套餐">{{ quota.planCode }}</a-descriptions-item>
            <a-descriptions-item label="规则数">{{ quota.ruleUsage }} / {{ limitLabel(quota.ruleLimit) }}</a-descriptions-item>
            <a-descriptions-item label="本月发号">{{ quota.monthlyAllocationUsage }} / {{ limitLabel(quota.monthlyAllocationLimit) }}</a-descriptions-item>
          </a-descriptions>
        </a-card>
      </a-col>
      <a-col v-if="canTemplateDiff" :span="16">
        <a-card title="平台模板差异" :loading="templateDiffLoading">
          <template #extra><a-button v-if="canGovernanceDerive" :disabled="!quotaReady || !selectedTemplates.length || derivingTemplates" :loading="derivingTemplates" @click="deriveTemplates">派生选中模板（{{ selectedTemplates.length }}）</a-button></template>
          <a-alert v-if="templateDiffError" type="warning" show-icon :message="templateDiffError" />
          <a-space v-if="templateDiff" direction="vertical" style="width: 100%">
            <a-space><a-tag color="orange">缺失 {{ templateDiff.missing }}</a-tag><a-tag color="blue">已修改 {{ templateDiff.changed }}</a-tag><a-tag>租户新增 {{ templateDiff.extra }}</a-tag><a-tag color="red">来源冲突 {{ templateDiff.conflicts }}</a-tag></a-space>
            <a-table row-key="entryKey" :row-selection="templateSelection" size="small" :pagination="false" :columns="diffColumns" :data-source="templateDiff.entries" />
          </a-space>
        </a-card>
      </a-col>
    </a-row>
    <a-card :title="platformScope ? '平台编号模板' : '编号规则'" :bordered="false">
      <template #extra>
        <a-space>
          <a-button @click="refreshPage">刷新</a-button>
          <a-button v-if="canCreate" :disabled="!quotaReady" type="primary" @click="openCreate">新建规则</a-button>
        </a-space>
      </template>
      <a-alert v-if="!canRead" type="warning" show-icon message="缺少编号规则查看权限" />
      <a-alert v-if="!platformScope && !quotaReady && !quotaLoading && (canCreate || canGovernanceDerive)" type="warning" show-icon message="无法取得有效订阅或无配额读取权限，创建、复制和派生暂不可用" />
      <a-table v-if="canRead" row-key="ruleCode" :loading="loading" :columns="columns" :data-source="rules" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'"><a-tag>{{ record.status }}</a-tag></template>
          <template v-if="column.key === 'action'">
            <a-space>
              <a-button v-if="canVersions" size="small" @click="selectRule(record as NumberingRuleSummary)">版本</a-button>
              <a-button v-else-if="canDefinition" size="small" @click="selectRule(record as NumberingRuleSummary, 'definition')">规则定义</a-button>
              <a-button v-else-if="canAuditRead" size="small" @click="selectRule(record as NumberingRuleSummary, 'audit')">规则变更日志</a-button>
              <a-button v-else-if="canBrowseDetails" size="small" @click="selectRule(record as NumberingRuleSummary, 'ledger')">编号台账</a-button>
              <template v-if="!(canVersions && canDefinition)">
                <a-button v-for="option in availableVersionActions" :key="option.key" size="small"
                  @click="chooseActionTarget(record as NumberingRuleSummary, option)">{{ option.title }}</a-button>
              </template>
              <a-button v-if="canCopy && record.currentVersion" :disabled="!quotaReady" size="small" @click="copyPublished(record as NumberingRuleSummary)">复制草稿</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-card v-if="selectedRule && canBrowseDetails && detailPanelVisible" class="version-card" :title="`${selectedRule.ruleCode} · 规则详情`" :bordered="false">
      <a-table v-if="canVersions && !canDefinition" row-key="version"
        :columns="targetSummaryColumns" :data-source="versions" :pagination="false" />
      <a-tabs v-if="canDefinition || canAuditRead || canSequenceRead || canReleasedRead || canLogRead" v-model:active-key="detailTab" @change="loadDetailTab">
        <a-tab-pane v-if="canDefinition" key="definition" tab="规则定义">
          <a-table row-key="version" :columns="versionColumns" :data-source="versions" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'action'">
                <a-space wrap>
                  <a-button v-if="canPreview" size="small" @click="showPreview(record as NumberingRuleVersionSummary)">预览</a-button>
                  <a-button v-if="canUpdate && record.status === 'DRAFT'" size="small" @click="openEdit(record as NumberingRuleVersionSummary)">编辑</a-button>
                  <a-button v-if="canPublish && record.status === 'DRAFT'" size="small" type="primary" @click="publish(record as NumberingRuleVersionSummary)">发布</a-button>
                  <a-button v-if="canDelete && record.status === 'DRAFT'" size="small" danger @click="removeDraft(record as NumberingRuleVersionSummary)">删除</a-button>
                  <a-button v-if="canRetire && record.status === 'PUBLISHED'" size="small" danger @click="retire(record as NumberingRuleVersionSummary)">停用</a-button>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
        <a-tab-pane v-if="canSequenceRead && !platformScope" key="sequence" tab="流水状态">
          <div class="detail-toolbar">
            <a-button @click="resetDetailPage('sequence')">刷新</a-button>
          </div>
          <a-table row-key="stateId" :loading="detailLoading" :columns="sequenceStateColumns" :data-source="sequenceStates" :pagination="false" />
          <div class="detail-pagination">
            <a-button :disabled="!detailCursors.sequence.length" @click="previousDetailPage('sequence')">上一页</a-button>
            <a-button :disabled="sequenceStates.length < detailPageSize" @click="nextDetailPage('sequence')">下一页</a-button>
          </div>
        </a-tab-pane>
        <a-tab-pane v-if="canReleasedRead && !platformScope" key="released" tab="退号记录">
          <div class="detail-toolbar">
            <a-input v-model:value="allocationFilter.documentNumber" allow-clear placeholder="编号" />
            <a-input v-model:value="allocationFilter.businessType" allow-clear placeholder="业务类型" />
            <a-input v-model:value="allocationFilter.businessId" allow-clear placeholder="业务 ID" />
            <a-input v-model:value="allocationFilter.createdFrom" type="datetime-local" title="开始时间" />
            <a-input v-model:value="allocationFilter.createdTo" type="datetime-local" title="结束时间" />
            <a-button type="primary" @click="resetDetailPage('released')">查询</a-button>
            <a-button @click="resetAllocationFilter('released')">重置</a-button>
            <a-button v-if="canExportFor('RELEASED')" @click="exportAllocationLog('RELEASED')">导出</a-button>
          </div>
          <a-table row-key="allocationId" :loading="detailLoading" :columns="releaseColumns" :data-source="releasedAllocations" :pagination="false" />
          <div class="detail-pagination">
            <a-button :disabled="!detailCursors.released.length" @click="previousDetailPage('released')">上一页</a-button>
            <a-button :disabled="releasedAllocations.length < detailPageSize" @click="nextDetailPage('released')">下一页</a-button>
          </div>
        </a-tab-pane>
        <a-tab-pane v-if="canLogRead && !platformScope" key="log" tab="编码日志">
          <div class="detail-toolbar">
            <a-input v-model:value="allocationFilter.documentNumber" allow-clear placeholder="编号" />
            <a-select v-model:value="allocationFilter.status" allow-clear placeholder="状态" :options="allocationStatusOptions" />
            <a-input v-model:value="allocationFilter.businessType" allow-clear placeholder="业务类型" />
            <a-input v-model:value="allocationFilter.businessId" allow-clear placeholder="业务 ID" />
            <a-input v-model:value="allocationFilter.createdFrom" type="datetime-local" title="开始时间" />
            <a-input v-model:value="allocationFilter.createdTo" type="datetime-local" title="结束时间" />
            <a-button type="primary" @click="resetDetailPage('log')">查询</a-button>
            <a-button @click="resetAllocationFilter('log')">重置</a-button>
            <a-button v-if="canExportFor()" @click="exportAllocationLog()">导出</a-button>
          </div>
          <a-table row-key="allocationId" :loading="detailLoading" :columns="allocationColumns" :data-source="allocations" :pagination="false" :scroll="{ x: 1500 }" />
          <div class="detail-pagination">
            <a-button :disabled="!detailCursors.log.length" @click="previousDetailPage('log')">上一页</a-button>
            <a-button :disabled="allocations.length < detailPageSize" @click="nextDetailPage('log')">下一页</a-button>
          </div>
        </a-tab-pane>
        <a-tab-pane v-if="canAuditRead" key="audit" tab="规则变更日志">
          <div class="detail-toolbar">
            <a-select v-model:value="auditAction" allow-clear placeholder="操作类型" :options="auditActionOptions" />
            <a-button type="primary" @click="resetAuditPage">查询</a-button>
            <a-button @click="auditAction = undefined; resetAuditPage()">重置</a-button>
          </div>
          <a-table row-key="auditId" :loading="detailLoading" :columns="auditColumns" :data-source="ruleAudits" :pagination="false" :scroll="{ x: 1100 }" />
          <div class="detail-pagination">
            <a-button :disabled="!auditCursors.length" @click="previousAuditPage">上一页</a-button>
            <a-button :disabled="ruleAudits.length < detailPageSize" @click="nextAuditPage">下一页</a-button>
          </div>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <a-modal v-if="targetAction" :open="true" :title="targetAction.title + ' · 选择版本'"
      :ok-text="targetAction.title" :ok-button-props="{ disabled: !targetSelection }" @ok="executeTarget" @cancel="closeTargetPicker">
      <a-spin :spinning="targetLoading">
        <a-empty v-if="!targetLoading && !targetVersions.length" description="没有符合该操作的版本" />
        <a-space wrap>
          <a-button v-for="version in targetVersions" :key="version.version" :type="targetSelection === version ? 'primary' : 'default'"
            @click="targetSelection = version">版本 {{ version.version }} · {{ version.status }}</a-button>
        </a-space>
      </a-spin>
    </a-modal>

    <a-drawer v-model:open="editorOpen" width="1100" :title="editing ? '编辑编号规则' : '新建编号规则'">
      <a-form layout="vertical">
        <section class="editor-section rule-definition-section">
          <div class="editor-section-title">规则定义</div>
          <a-row :gutter="16">
            <a-col :span="12"><a-form-item label="规则编码" required><a-input v-model:value="draft.ruleCode" :disabled="Boolean(editing)" placeholder="例如：PURCHASE_ORDER" /></a-form-item></a-col>
          </a-row>
          <div v-if="encodingChoice === 'AUTO'" class="rule-preview-content">
            <div class="rule-preview-title"><span>编码预览</span><span>预计长度 {{ localPreview.length }}</span></div>
            <div v-if="previewSegments.length" class="preview-scroll">
              <div class="preview-track">
                <div v-for="segment in previewSegments" :key="segment.id" class="preview-group">
                  <div class="preview-cells" :title="`${segment.label}：${segment.value}`">
                    <span v-for="(character, characterIndex) in segment.characters"
                      :key="`${segment.id}-${characterIndex}`" class="preview-cell">{{ character }}</span>
                  </div>
                  <span class="segment-type">{{ segment.label }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section class="editor-section encoding-mode-section">
          <div class="editor-section-title">编码方式</div>
          <div class="encoding-mode-content">
            <a-form-item class="encoding-mode-form-item">
              <a-radio-group v-model:value="encodingChoice">
                <a-space direction="vertical">
                  <a-space>
                    <a-radio value="AUTO">自动编码</a-radio>
                    <a-checkbox v-model:checked="manualEditable">手动可改</a-checkbox>
                  </a-space>
                  <a-radio value="MANUAL">手工编码</a-radio>
                </a-space>
              </a-radio-group>
            </a-form-item>
          </div>
        </section>

        <template v-if="encodingChoice === 'AUTO'">
        <div class="element-section-title">
          <span>编号元素</span>
          <a-button type="primary" @click="addConstant">增行</a-button>
        </div>
        <div class="element-table-header">
          <span>元素类型</span><span>取值 / 初始值</span><span>长度</span><span>分隔符</span><span>流水依据</span><span>操作</span>
        </div>
        <div v-for="(item, index) in draft.elements" :key="item.elementId" class="element-row">
          <a-select v-model:value="item.type" :options="availableElementTypeOptions(index)" @change="normalizeElementType(item)" />
          <a-input v-if="item.type === 'CONSTANT'" v-model:value="item.literal" placeholder="请输入常量" />
          <a-auto-complete v-else-if="item.type === 'DATE_TIME'" v-model:value="item.format"
            :options="dateFormatOptions" placeholder="选择或输入时间格式" />
          <a-select v-else-if="item.type === 'ATTRIBUTE'" v-model:value="item.sourceRef"
            :options="attributeSourceOptions" placeholder="暂无已接入的属性来源" />
          <a-select v-else-if="item.type === 'GENERATED_ID'" v-model:value="item.format" :options="generatedIdOptions" placeholder="选择生成策略" />
          <a-input-number v-else-if="item.type === 'SEQUENCE'" v-model:value="draft.initialValue"
            :min="0" :precision="0" placeholder="请输入初始值" class="full-width-input" />
          <a-input v-else v-model:value="item.literal" placeholder="例如 A、AA、000A" />
          <a-input-number v-if="item.type === 'CONSTANT'" :value="(item.literal || '').length" disabled class="full-width-input" />
          <a-input-number v-else v-model:value="item.length" :min="1" :disabled="item.type === 'DATE_TIME' || item.type === 'GENERATED_ID'" :placeholder="item.type === 'DATE_TIME' || item.type === 'GENERATED_ID' ? '系统固定' : '自动'" />
          <a-input v-model:value="item.separatorAfter" placeholder="尾随，无则留空" />
          <a-checkbox v-model:checked="item.includedInSequencePartition">参与分段</a-checkbox>
          <a-space>
            <a-popover v-if="item.type === 'ATTRIBUTE'" title="属性高级设置" trigger="click" placement="bottomRight">
              <template #content>
                <div class="advanced-settings">
                  <label>属性内容<a-input :value="item.sourceRef" disabled /></label>
                  <label>超长截断<a-select v-model:value="item.overflowPolicy" :options="overflowOptions" /></label>
                  <label>补位方式<a-select v-model:value="item.paddingDirection" :options="paddingOptions" /></label>
                  <label>补位符<a-input v-model:value="item.paddingChar" :disabled="!item.paddingDirection || item.paddingDirection === 'NONE'" :maxlength="1" /></label>
                </div>
              </template>
              <a-button size="small">高级</a-button>
            </a-popover>
            <a-popover v-else-if="item.type === 'DATE_TIME'" title="系统时间设置" trigger="click" placement="bottomRight">
              <template #content>
                <div class="advanced-settings">
                  <label>时间格式<a-select v-model:value="item.format" :options="dateFormatOptions" /></label>
                  <label>时区<a-input v-model:value="draft.timezone" placeholder="Asia/Shanghai" /></label>
                </div>
              </template>
              <a-button size="small">设置</a-button>
            </a-popover>
            <a-popover v-else-if="item.type === 'SEQUENCE'" title="数字流水高级设置" trigger="click" placement="bottomRight">
              <template #content>
                <div class="advanced-settings sequence-settings">
                  <label>初始值<a-input-number v-model:value="draft.initialValue" :min="0" :precision="0" /></label>
                  <label>步长<a-input-number v-model:value="draft.step" :min="1" :precision="0" /></label>
                  <label>最大值<a-input-number v-model:value="draft.maxValue" :min="1" :precision="0" placeholder="不限制" /></label>
                  <label>重置周期<a-select v-model:value="draft.resetCycle" :options="resetOptions" /></label>
                  <label v-if="draft.resetCycle !== 'NEVER'">重置时区<a-input v-model:value="draft.timezone" placeholder="Asia/Shanghai" /></label>
                  <div class="sequence-capacity">溢出处理：达到配置长度或最大值后拒绝发号</div>
                </div>
              </template>
              <a-button size="small">高级</a-button>
            </a-popover>
            <a-popover v-else-if="item.type === 'CHAR_SEQUENCE'" title="字符序列高级设置" trigger="click" placement="bottomRight">
              <template #content>
                <div class="advanced-settings character-sequence-settings">
                  <label>初始值<a-input v-model:value="item.literal" placeholder="A" /></label>
                  <label>字符集<a-select v-model:value="item.format" :options="characterSetOptions" @change="normalizeCharacterSet(item)" /></label>
                  <label v-if="item.format === 'CUSTOM'">自定义字符集<a-input v-model:value="item.sourceRef" placeholder="ABCDEFGHJKLMNPQRSTUVWXYZ" /></label>
                  <label>进位方式<a-select v-model:value="item.defaultValue" :options="advancementOptions" /></label>
                  <label>步长<a-input-number v-model:value="draft.step" :min="1" :precision="0" /></label>
                  <label>重置周期<a-select v-model:value="draft.resetCycle" :options="resetOptions" /></label>
                  <label v-if="draft.resetCycle !== 'NEVER'">重置时区<a-input v-model:value="draft.timezone" placeholder="Asia/Shanghai" /></label>
                  <label>补位方式<a-select v-model:value="item.paddingDirection" :options="characterPaddingOptions" /></label>
                  <label>补位符<a-input v-model:value="item.paddingChar" :disabled="item.paddingDirection === 'NONE'" :maxlength="1" /></label>
                  <div class="sequence-capacity">容量：{{ characterCapacity(item) }} · 预览：{{ characterSequencePreview(item) }}</div>
                </div>
              </template>
              <a-button size="small">高级</a-button>
            </a-popover>
            <a-button size="small" :disabled="index === 0" @click="moveElement(index, -1)">上移</a-button>
            <a-button size="small" :disabled="index === draft.elements.length - 1" @click="moveElement(index, 1)">下移</a-button>
            <a-button size="small" danger @click="draft.elements.splice(index, 1)">删除</a-button>
          </a-space>
        </div>

        <a-divider orientation="left">其他设置</a-divider>
        <div class="other-settings">
          <div class="other-setting-item">
            <div class="other-setting-label">编码重复策略</div>
            <a-radio-group v-model:value="duplicateStrategy" :options="duplicateOptions" class="strategy-radio-group" />
          </div>
          <div class="other-setting-item">
            <div class="other-setting-label">断码补码策略</div>
            <a-radio-group v-model:value="draft.gapPolicy" :options="gapOptions" class="strategy-radio-group" />
          </div>
          <div class="other-setting-item">
            <div class="other-setting-label">编辑态编码联动</div>
            <a-radio-group v-model:value="draft.synchronizationPolicy" :options="syncOptions" class="strategy-radio-group" />
          </div>
        </div>
        </template>
      </a-form>
      <template #footer><a-space><a-button @click="editorOpen = false">取消</a-button><a-button type="primary" :loading="saving" @click="save">保存草稿</a-button></a-space></template>
    </a-drawer>

    <a-modal v-model:open="previewOpen" title="编码预览" :footer="null">
      <a-result v-if="preview" status="success" :title="preview.value" :sub-title="`规则 ${preview.compiledPattern} · 长度 ${preview.length}`" />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
// This package also ships compiled JS, which bypasses the host's SFC auto-import plugin.
import {
  Modal, message,
  Alert as AAlert, AutoComplete as AAutoComplete, Button as AButton,
  Card as ACard, Checkbox as ACheckbox, Col as ACol,
  Descriptions as ADescriptions, DescriptionsItem as ADescriptionsItem,
  Divider as ADivider, Drawer as ADrawer, Form as AForm, FormItem as AFormItem,
  Input as AInput, InputNumber as AInputNumber, Modal as AModal,
  Popover as APopover, Radio as ARadio, RadioGroup as ARadioGroup,
  Result as AResult, Row as ARow, Select as ASelect, Space as ASpace,
  TabPane as ATabPane, Table as ATable, Tabs as ATabs, Tag as ATag,
} from 'ant-design-vue'
import { NUMBERING_RULE_AUDIT_LIST, NUMBERING_RULE_READ, NUMBERING_RULE_CREATE, NUMBERING_RULE_UPDATE, NUMBERING_RULE_PREVIEW, NUMBERING_RULE_PUBLISH, NUMBERING_RULE_DELETE, NUMBERING_RULE_RETIRE, NUMBERING_ALLOCATION_LIST, NUMBERING_ALLOCATION_EXPORT, NUMBERING_SEQUENCE_READ, NUMBERING_GOVERNANCE_QUOTA_READ, NUMBERING_GOVERNANCE_TEMPLATE_DIFF, NUMBERING_GOVERNANCE_TEMPLATE_DERIVE } from '../permissions'
import { useNumberingHost } from '../host'
import { characterSetOf, validateStructuredRuleDraft } from '../ruleEditor'
import {
  copyNumberingRuleVersion, createStructuredNumberingRule, deleteNumberingRuleDraft,
  getStructuredNumberingRule, listNumberingRules, listNumberingRuleVersions,
  previewNumberingRule, publishNumberingRule, retireNumberingRule, updateStructuredNumberingRule,
  exportNumberingAllocations, listNumberingAllocations, listNumberingRuleAudits, listNumberingSequenceStates,
  type NumberingElementDefinition, type NumberingRuleSummary, type NumberingRuleVersionSummary,
  type RulePreview, type StructuredRuleDraft, type StructuredRuleVersion,
  type DuplicatePolicy,
  deriveMissingNumberingTemplates, getNumberingQuota, getNumberingTemplateDiff,
  type NumberingQuotaSnapshot, type NumberingTemplateDiff,
  type NumberAllocationRecord, type RuleAudit, type SequenceStateRecord,
} from '../api/numbering'

const host = useNumberingHost()
const user = computed(() => host.getCurrentUser())
const authorities = computed(() => new Set(host.getAuthorities()))
const allowed = (permission: string) => authorities.value.has(permission)
const platformScope = computed(() => user.value?.activeScopeType === 'PLATFORM')
const visible = host.usePresentation()
const mayShow = (key: string) => visible(key)
const canAuditRead = computed(() => allowed(NUMBERING_RULE_AUDIT_LIST) && mayShow('numbering-detail-audit'))
const canRead = computed(() => allowed(NUMBERING_RULE_READ))
const canVersions = computed(() => canRead.value && mayShow('numbering-rule-versions'))
const canDefinition = computed(() => canRead.value && mayShow('numbering-detail-definition'))
const canCopy = computed(() => allowed(NUMBERING_RULE_CREATE) && mayShow('numbering-rule-copy'))
const canCreate = computed(() => allowed(NUMBERING_RULE_CREATE) && mayShow('numbering-rule-create'))
const canUpdate = computed(() => allowed(NUMBERING_RULE_UPDATE) && mayShow('numbering-rule-update'))
const canPreview = computed(() => allowed(NUMBERING_RULE_PREVIEW) && mayShow('numbering-rule-preview'))
const canPublish = computed(() => allowed(NUMBERING_RULE_PUBLISH) && mayShow('numbering-rule-publish'))
const canDelete = computed(() => allowed(NUMBERING_RULE_DELETE) && mayShow('numbering-rule-delete'))
const canRetire = computed(() => allowed(NUMBERING_RULE_RETIRE) && mayShow('numbering-rule-retire'))
const canReleasedRead = computed(() => allowed(NUMBERING_ALLOCATION_LIST) && mayShow('numbering-detail-released'))
const canLogRead = computed(() => allowed(NUMBERING_ALLOCATION_LIST) && mayShow('numbering-detail-log'))
const canExport = computed(() => allowed(NUMBERING_ALLOCATION_EXPORT))
const canSequenceRead = computed(() => allowed(NUMBERING_SEQUENCE_READ) && mayShow('numbering-detail-sequence'))
const canBrowseDetails = computed(() => canVersions.value || canDefinition.value || canAuditRead.value || !platformScope.value && (canSequenceRead.value || canReleasedRead.value || canLogRead.value))
const canExportFor = (status?: string) => canExport.value && (status === 'RELEASED' ? canReleasedRead.value && mayShow('numbering-released-export') : canLogRead.value && mayShow('numbering-log-export'))
const canOperationalTab = (key: string | number) => key === 'sequence' ? canSequenceRead.value : key === 'released' ? canReleasedRead.value : key === 'log' && canLogRead.value
const canQuotaRead = computed(() => allowed(NUMBERING_GOVERNANCE_QUOTA_READ))
const canTemplateDiff = computed(() => allowed(NUMBERING_GOVERNANCE_TEMPLATE_DIFF))
const canGovernanceDerive = computed(() => allowed(NUMBERING_GOVERNANCE_TEMPLATE_DERIVE) && mayShow('numbering-template-derive'))
const showTenantGovernance = computed(() => !platformScope.value && (canQuotaRead.value || canTemplateDiff.value))
const loading = ref(false), saving = ref(false), editorOpen = ref(false), previewOpen = ref(false)
const quotaLoading = ref(false), templateDiffLoading = ref(false)
const quotaError = ref(''), templateDiffError = ref('')
const quota = ref<NumberingQuotaSnapshot>(), templateDiff = ref<NumberingTemplateDiff>()
const quotaReady = computed(() => platformScope.value || (canQuotaRead.value && quota.value !== undefined && !quotaLoading.value))
const selectedTemplateKeys = ref<string[]>([]), derivingTemplates = ref(false)
const selectedTemplates = computed(() => (templateDiff.value?.entries ?? []).filter(entry => selectedTemplateKeys.value.includes(entry.entryKey) && entry.type === 'MISSING_IN_TENANT' && entry.templateRuleId && entry.templateVersionId).map(entry => ({ templateRuleId: entry.templateRuleId!, templateVersionId: entry.templateVersionId! })))
const templateSelection = computed(() => ({
  selectedRowKeys: selectedTemplateKeys.value,
  onChange: (keys: Array<string | number>) => { selectedTemplateKeys.value = keys.map(String).slice(0, 100) },
  getCheckboxProps: (entry: NumberingTemplateDiff['entries'][number]) => ({ disabled: entry.type !== 'MISSING_IN_TENANT' || !entry.templateRuleId || !entry.templateVersionId || !canGovernanceDerive.value || !quotaReady.value }),
}))
const governanceContext = computed(() => JSON.stringify([user.value?.id, user.value?.userId, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.permissionsVersion, [...authorities.value].sort()]))
let governanceGeneration = 0, governanceDisposed = false
watch(governanceContext, () => { governanceGeneration++; quota.value = undefined; templateDiff.value = undefined; selectedTemplateKeys.value = []; quotaLoading.value = false; templateDiffLoading.value = false; quotaError.value = ''; templateDiffError.value = ''; derivingTemplates.value = false }, { flush: 'sync' })
onUnmounted(() => { governanceDisposed = true; governanceGeneration++ })
const rules = ref<NumberingRuleSummary[]>([]), versions = ref<NumberingRuleVersionSummary[]>([])
const selectedRule = ref<NumberingRuleSummary>(), editing = ref<StructuredRuleVersion>(), preview = ref<RulePreview>()
const detailTab = ref('definition'), detailLoading = ref(false)
type OperationalTab = 'sequence' | 'released' | 'log'
const detailPageSize = 50
const detailAfterIds = reactive<Record<OperationalTab, number>>({ sequence: 0, released: 0, log: 0 })
const detailCursors = reactive<Record<OperationalTab, number[]>>({ sequence: [], released: [], log: [] })
const allocationFilter = reactive({ documentNumber: '', status: undefined as string | undefined, businessType: '', businessId: '', createdFrom: '', createdTo: '' })
const ruleAudits = ref<RuleAudit[]>([]), auditAction = ref<string>(), auditAfterId = ref(0), auditCursors = ref<number[]>([])
const sequenceStates = ref<SequenceStateRecord[]>([]), allocations = ref<NumberAllocationRecord[]>([]), releasedAllocations = ref<NumberAllocationRecord[]>([])
let ledgerGeneration = 0
let ledgerDisposed = false
const ledgerContext = computed(() => JSON.stringify([
  user.value?.id, user.value?.userId, user.value?.activeTenantId,
  user.value?.activeScopeType, user.value?.permissionsVersion,
  [...authorities.value].sort(), selectedRule.value?.ruleCode,
]))
watch(ledgerContext, () => {
  ledgerGeneration++
  sequenceStates.value = []; allocations.value = []; releasedAllocations.value = []
  detailLoading.value = false
  for (const key of ['sequence', 'released', 'log'] as const) {
    detailAfterIds[key] = 0; detailCursors[key] = []
  }
}, { flush: 'sync' })
onUnmounted(() => { ledgerDisposed = true; ledgerGeneration++ })
let rulesGeneration = 0, versionsGeneration = 0, editorGeneration = 0, auditGeneration = 0
let editorContext: string | undefined
const confirmations = new Set<{ destroy: () => void }>()
const currentPage = (context: string) => !governanceDisposed && context === governanceContext.value
watch(governanceContext, () => {
  rulesGeneration++; versionsGeneration++; editorGeneration++; auditGeneration++
  rules.value = []; versions.value = []; selectedRule.value = undefined; ruleAudits.value = []
  editorOpen.value = false; previewOpen.value = false; editing.value = undefined; preview.value = undefined
  loading.value = false; saving.value = false; detailLoading.value = false; editorContext = undefined
  confirmations.forEach(dialog => dialog.destroy()); confirmations.clear()
}, { flush: 'sync' })
onUnmounted(() => { confirmations.forEach(dialog => dialog.destroy()); confirmations.clear() })
watch(() => [canVersions.value, canDefinition.value, canAuditRead.value, canSequenceRead.value, canReleasedRead.value, canLogRead.value, canCreate.value, canUpdate.value, canDelete.value, canRetire.value, canGovernanceDerive.value], (next, previous) => {
  if (!previous.some((value, index) => value && !next[index])) return
  versionsGeneration++; editorGeneration++; auditGeneration++; ledgerGeneration++
  versions.value = []; selectedRule.value = undefined; ruleAudits.value = []
  sequenceStates.value = []; allocations.value = []; releasedAllocations.value = []; detailLoading.value = false
  editorOpen.value = false; previewOpen.value = false; editorContext = undefined
  selectedTemplateKeys.value = []
  confirmations.forEach(dialog => dialog.destroy()); confirmations.clear()
}, { flush: 'sync' })
const columns = [{ title: '规则编码', dataIndex: 'ruleCode' }, { title: '状态', dataIndex: 'status', key: 'status' }, { title: '当前版本', dataIndex: 'currentVersion' }, { title: '更新时间', dataIndex: 'updatedAt' }, { title: '操作', key: 'action' }]
const targetSummaryColumns = [{ title: '版本', dataIndex: 'version' }, { title: '状态', dataIndex: 'status' }]
const versionColumns = [{ title: '版本', dataIndex: 'version' }, { title: '状态', dataIndex: 'status' }, { title: '编码方式', dataIndex: 'encodingMode' }, { title: '规则预览', dataIndex: 'compiledPattern' }, { title: '操作', key: 'action' }]
const sequenceStateColumns = [{ title: '流水依据', dataIndex: 'partitionKey' }, { title: '周期', dataIndex: 'periodKey' }, { title: '当前流水值', dataIndex: 'currentValue' }, { title: '状态版本', dataIndex: 'version' }, { title: '更新时间', dataIndex: 'updatedAt' }]
const releaseColumns = [{ title: '编号', dataIndex: 'documentNumber' }, { title: '流水值', dataIndex: 'sequenceValue' }, { title: '流水依据', dataIndex: 'partitionKey' }, { title: '业务类型', dataIndex: 'businessType' }, { title: '业务 ID', dataIndex: 'businessId' }, { title: '退号时间', dataIndex: 'terminalAt' }, { title: '退号原因', dataIndex: 'terminalReason' }]
const allocationColumns = [{ title: '编号', dataIndex: 'documentNumber', width: 220 }, { title: '版本', dataIndex: 'ruleVersion' }, { title: '流水值', dataIndex: 'sequenceValue' }, { title: '周期', dataIndex: 'periodKey' }, { title: '流水依据', dataIndex: 'partitionKey' }, { title: '来源', dataIndex: 'sourceType' }, { title: '状态', dataIndex: 'status' }, { title: '调用入口', dataIndex: 'callEntry' }, { title: '操作人', dataIndex: 'actorId' }, { title: '服务节点', dataIndex: 'nodeId' }, { title: '生成时间', dataIndex: 'createdAt', width: 190 }]
const auditColumns = [{ title: '版本', dataIndex: 'version' }, { title: '操作', dataIndex: 'action' }, { title: '原因', dataIndex: 'reason' }, { title: '调用入口', dataIndex: 'callEntry' }, { title: '操作人', dataIndex: 'actorId' }, { title: '关联 ID', dataIndex: 'correlationId' }, { title: '服务节点', dataIndex: 'nodeId' }, { title: '操作时间', dataIndex: 'createdAt', width: 190 }]
const diffColumns = [{ title: '规则编码', dataIndex: 'ruleCode' }, { title: '差异', dataIndex: 'type' }, { title: '模板版本', dataIndex: 'templateVersion' }, { title: '租户版本', dataIndex: 'tenantVersion' }]
const option = (value: string, label: string) => ({ value, label })
const resetOptions = [option('DAY', '按日重置'), option('MONTH', '按月重置'), option('YEAR', '按年重置'), option('NEVER', '永不重置')]
const duplicateOptions = [option('REJECT', '拒绝重复'), option('RETRY_GENERATION', '冲突后重新生成'), option('RETURN_EXISTING', '返回已有编号'), option('ALLOW_WITHIN_SCOPE', '作用域内允许重复')]
const gapOptions = [option('ALLOW_WITH_AUDIT', '允许断码并审计'), option('DETECT_AND_ALERT', '检测断码并告警'), option('REGULATED_LEDGER', '监管流水账'), option('REUSE_RELEASED', '复用已退编号')]
const syncOptions = [option('SNAPSHOT_ON_GENERATE', '生成时固化'), option('SYNC_WHILE_DRAFT', '草稿态联动'), option('EXPLICIT_REGENERATE', '显式重新生成'), option('NEVER_SYNC', '不联动')]
const elementTypeOptions = [option('CONSTANT', '常量'), option('DATE_TIME', '系统时间'), option('ATTRIBUTE', '属性'), option('SEQUENCE', '数字流水'), option('CHAR_SEQUENCE', '字符流水'), option('GENERATED_ID', '通用标识')]
const generatedIdOptions = [option('SNOWFLAKE', '雪花 ID'), option('UUID_V7', 'UUID v7（时间有序）'), option('ULID', 'ULID'), option('UUID_V4', 'UUID v4（兼容）')]
const allocationStatusOptions = ['RESERVED', 'BOUND', 'RELEASED', 'EXPIRED', 'VOIDED', 'REPLACED'].map(value => option(value, value))
const auditActionOptions = ['CREATE', 'UPDATE', 'COPY_TO_DRAFT', 'PUBLISH', 'SCHEDULE_PUBLICATION', 'DELETE_DRAFT', 'RETIRE'].map(value => option(value, value))
const characterSetOptions = [option('UPPER', '大写字母 A-Z'), option('LOWER', '小写字母 a-z'), option('ALNUM', '数字和大写字母 0-9A-Z'), option('UPPER_NUMERIC', '大写字母和数字 A-Z0-9'), option('CUSTOM', '自定义字符集')]
const advancementOptions = [option('FIXED', '固定长度'), option('AUTO_EXPAND', '自动扩位')]
const characterPaddingOptions = [option('NONE', '不补位'), option('LEFT', '左侧补位')]
const dateFormatOptions = [
  option('yyyyMMdd', 'yyyyMMdd'), option('yyyy-MM-dd', 'yyyy-MM-dd'),
  option('yyyyMM', 'yyyyMM'), option('yyMM', 'yyMM'),
  option('yyyy', 'yyyy'), option('yy', 'yy'),
  option('MMdd', 'MMdd'), option('MM', 'MM'), option('dd', 'dd'),
  option('yyyyMMddHHmmss', 'yyyyMMddHHmmss'),
  option('yyyyMMddHHmm', 'yyyyMMddHHmm'), option('HHmmss', 'HHmmss'),
]
const attributeSourceOptions = [
  { value: 'tenantCode', label: '当前租户编码' },
  { value: 'organizationCode', label: '当前用户主组织编码' },
  { value: 'departmentCode', label: '当前用户主部门编码' },
  { value: 'companyCode', label: '业务公司编码（未接入）', disabled: true },
  { value: 'businessUnitCode', label: '业务单元编码（未接入）', disabled: true },
  { value: 'userCode', label: '当前用户编码' },
]
const paddingOptions = [option('NONE', '不补位'), option('LEFT', '左侧补位'), option('RIGHT', '右侧补位')]
const overflowOptions = [option('REJECT', '不截断'), option('TRUNCATE_LEFT', '左侧截断'), option('TRUNCATE_RIGHT', '右侧截断')]
const blank = (): StructuredRuleDraft => ({ ruleCode: '', encodingMode: 'AUTO', duplicatePolicy: 'REJECT', gapPolicy: 'ALLOW_WITH_AUDIT', synchronizationPolicy: 'SNAPSHOT_ON_GENERATE', identifier: true, resetCycle: 'NEVER', timezone: 'Asia/Shanghai', initialValue: 1, step: 1, elements: [] })
const draft = reactive<StructuredRuleDraft>(blank())
const encodingChoice = computed<'AUTO' | 'MANUAL'>({
  get: () => draft.encodingMode === 'MANUAL' ? 'MANUAL' : 'AUTO',
  set: value => {
    draft.encodingMode = value === 'MANUAL' ? 'MANUAL' : 'AUTO'
    if (value === 'MANUAL') draft.elements.splice(0)
  },
})
const manualEditable = computed({
  get: () => draft.encodingMode === 'AUTO_OR_MANUAL',
  set: checked => { if (encodingChoice.value === 'AUTO') draft.encodingMode = checked ? 'AUTO_OR_MANUAL' : 'AUTO' },
})
const duplicateStrategy = computed<DuplicatePolicy>({
  get: () => draft.duplicatePolicy,
  set: value => {
    draft.duplicatePolicy = value
    draft.identifier = value !== 'ALLOW_WITHIN_SCOPE'
  },
})
const assignDraft = (value: StructuredRuleDraft) => Object.assign(draft, blank(), value, {
  elements: value.elements.map(item => {
    const element = { ...item }
    if (!element.separatorAfter && element.separatorBefore) {
      element.separatorAfter = element.separatorBefore
      element.separatorBefore = undefined
    }
    return element
  }),
})
const element = (type: NumberingElementDefinition['type']): NumberingElementDefinition => ({ elementId: `e_${crypto.randomUUID()}`, order: draft.elements.length, type, length: type.includes('SEQUENCE') ? 6 : undefined, format: type === 'DATE_TIME' ? 'yyyyMMdd' : undefined, includedInSequencePartition: false })
const addConstant = () => draft.elements.push(element('CONSTANT'))
const availableElementTypeOptions = (index: number) => elementTypeOptions.filter(candidate => {
  if (candidate.value === 'SEQUENCE' || candidate.value === 'CHAR_SEQUENCE') {
    return !draft.elements.some((item, itemIndex) => itemIndex !== index
      && (item.type === 'SEQUENCE' || item.type === 'CHAR_SEQUENCE' || item.type === 'GENERATED_ID'))
  }
  if (candidate.value === 'GENERATED_ID') return !draft.elements.some((item, itemIndex) => itemIndex !== index && (item.type === 'SEQUENCE' || item.type === 'CHAR_SEQUENCE' || item.type === 'GENERATED_ID'))
  return true
})
const normalizeElementType = (item: NumberingElementDefinition) => {
  if (item.type === 'DATE_TIME') { item.length = undefined; item.format ||= 'yyyyMMdd' }
  else if (item.type === 'CONSTANT') item.length = undefined
  else if (item.type === 'SEQUENCE') item.length ||= 6
  else if (item.type === 'CHAR_SEQUENCE') {
    item.length ||= 4; item.literal ||= 'A'; item.format ||= 'UPPER'; item.defaultValue ||= 'FIXED'
    item.paddingDirection ||= 'LEFT'; item.paddingChar ||= '0'; item.overflowPolicy = 'REJECT'
    draft.maxValue = undefined
  }
  else if (item.type === 'GENERATED_ID') {
    item.length = undefined; item.format = 'UUID_V7'; item.paddingDirection = undefined
    item.paddingChar = undefined; item.overflowPolicy = undefined
    draft.maxValue = undefined
  }
  if (item.type === 'ATTRIBUTE') {
    item.overflowPolicy ||= 'REJECT'; item.paddingDirection ||= 'NONE'
  }
}
const characterSet = characterSetOf
const normalizeCharacterSet = (item: NumberingElementDefinition) => {
  const charset = characterSet(item)
  if (item.format !== 'CUSTOM') item.sourceRef = undefined
  if (!item.literal || Array.from(item.literal).some(character => !charset.includes(character))) item.literal = charset.charAt(0) || ''
  if (!item.paddingChar || charset.includes(item.paddingChar)) item.paddingChar = charset.includes('0') ? '_' : '0'
}
const encodeCharacterOrdinal = (ordinal: number, charset: string) => {
  if (!charset || ordinal < 1) return ''
  let remaining = ordinal, value = ''
  while (remaining > 0) { remaining--; value = charset[remaining % charset.length] + value; remaining = Math.floor(remaining / charset.length) }
  return value
}
const characterOrdinal = (value: string, charset: string) => Array.from(value).reduce((result, character) => result * charset.length + charset.indexOf(character) + 1, 0)
const formattedCharacterSequence = (item: NumberingElementDefinition, offset = 0) => {
  const charset = characterSet(item), initial = item.literal || charset.charAt(0), width = item.length || 4
  if (!charset || !initial || Array.from(initial).some(character => !charset.includes(character))) return '—'
  const value = encodeCharacterOrdinal(characterOrdinal(initial, charset) + offset, charset)
  if (item.defaultValue !== 'AUTO_EXPAND' && value.length > width) return '溢出'
  return item.paddingDirection === 'LEFT' ? value.padStart(width, item.paddingChar || charset.charAt(0)) : value
}
const characterCapacity = (item: NumberingElementDefinition) => item.defaultValue === 'AUTO_EXPAND' ? '可扩展' : `${Math.pow(characterSet(item).length, item.length || 4).toLocaleString()} 个`
const characterSequencePreview = (item: NumberingElementDefinition) => [0, 1, 2, 3, 4].map(offset => formattedCharacterSequence(item, offset)).join(' → ')
function moveElement(index: number, offset: number) {
  const target = index + offset
  if (target < 0 || target >= draft.elements.length) return
  const [moved] = draft.elements.splice(index, 1)
  if (moved) draft.elements.splice(target, 0, moved)
}
const dateSample = (format = 'yyyyMMdd') => {
  const now = new Date(), pad = (value: number) => String(value).padStart(2, '0')
  return format.replace('yyyy', String(now.getFullYear())).replace('yy', String(now.getFullYear()).slice(-2)).replace('MM', pad(now.getMonth() + 1))
    .replace('dd', pad(now.getDate())).replace('HH', pad(now.getHours())).replace('mm', pad(now.getMinutes())).replace('ss', pad(now.getSeconds()))
}
const previewSegments = computed(() => draft.elements.map((item, index) => {
  const length = item.length || 6
  const raw = item.type === 'CONSTANT' ? (item.literal || '')
    : item.type === 'DATE_TIME' ? dateSample(item.format)
      : item.type === 'ATTRIBUTE' ? ({
          userCode: user.value?.userCode || '用户编码', tenantCode: '租户编码',
          organizationCode: '组织编码', departmentCode: '部门编码',
        }[item.sourceRef || ''] || '属性值')
        : item.type === 'CHAR_SEQUENCE' ? formattedCharacterSequence(item)
          : item.type === 'GENERATED_ID' ? ({ SNOWFLAKE: '123456789012345678', UUID_V7: '0198f1a2-7b3c-7def-8abc-1234567890ab', ULID: '01K3ABCDEF123456789ABCDEFG', UUID_V4: '550e8400-e29b-41d4-a716-446655440000' }[item.format || 'UUID_V7'] || '通用标识')
            : String(draft.initialValue).padStart(length, item.paddingChar || '0')
  const meta = elementTypeOptions.find(candidate => candidate.value === item.type)
  const value = `${item.separatorBefore || ''}${raw}${item.separatorAfter || ''}`
  return { id: item.elementId || String(index), value, characters: Array.from(value), label: meta?.label || item.type }
}))
const localPreview = computed(() => previewSegments.value.map(item => item.value).join(''))

async function loadRules() {
  if (!canRead.value || governanceDisposed) return
  const context = governanceContext.value, generation = ++rulesGeneration
  loading.value = true
  try { const rows = await listNumberingRules(); if (currentPage(context) && generation === rulesGeneration) rules.value = rows }
  finally { if (currentPage(context) && generation === rulesGeneration) loading.value = false }
}
async function refreshPage() { await Promise.all([loadRules(), loadGovernance()]) }
async function loadGovernance() {
  if (!showTenantGovernance.value) return
  const generation = ++governanceGeneration, context = governanceContext.value
  const current = () => !governanceDisposed && generation === governanceGeneration && context === governanceContext.value
  quota.value = undefined; templateDiff.value = undefined; selectedTemplateKeys.value = []
  quotaError.value = ''; templateDiffError.value = ''
  quotaLoading.value = canQuotaRead.value; templateDiffLoading.value = canTemplateDiff.value
  const tenant = String(user.value?.activeTenantId ?? '')
  await Promise.all([
    (async () => {
      if (!canQuotaRead.value) return
      try {
        const next = await getNumberingQuota()
        if (!current()) return
        if (next.tenantId !== tenant) throw new Error('Quota response scope mismatch')
        quota.value = next
      } catch { if (current()) quotaError.value = '无法取得有效订阅或无配额读取权限' }
      finally { if (current()) quotaLoading.value = false }
    })(),
    (async () => {
      if (!canTemplateDiff.value) return
      try {
        const next = await getNumberingTemplateDiff()
        if (!current()) return
        if (next.tenantId !== tenant) throw new Error('Template response scope mismatch')
        templateDiff.value = next
      } catch { if (current()) templateDiffError.value = '无法读取当前平台模板差异' }
      finally { if (current()) templateDiffLoading.value = false }
    })(),
  ])
}
async function deriveTemplates() {
  if (!canGovernanceDerive.value || !canTemplateDiff.value || !quotaReady.value || platformScope.value || derivingTemplates.value || !selectedTemplates.value.length) return
  const context = governanceContext.value, selection = selectedTemplates.value.map(entry => ({ ...entry }))
  derivingTemplates.value = true
  try {
    const result = await deriveMissingNumberingTemplates(selection)
    if (governanceDisposed || context !== governanceContext.value) return
    message.success(`已派生 ${result.derivedRules} 条规则`); await Promise.all([loadGovernance(), loadRules()])
  } finally { if (!governanceDisposed && context === governanceContext.value) derivingTemplates.value = false }
}
const limitLabel = (limit: number) => limit < 0 ? '不限' : String(limit)
const availableVersionActions = computed(() => [
  { key: 'preview', title: '预览', state: '', enabled: canPreview.value, run: showPreview },
  { key: 'update', title: '编辑', state: 'DRAFT', enabled: canUpdate.value, run: openEdit },
  { key: 'publish', title: '发布', state: 'DRAFT', enabled: canPublish.value, run: publish },
  { key: 'delete', title: '删除', state: 'DRAFT', enabled: canDelete.value, run: removeDraft },
  { key: 'retire', title: '停用', state: 'PUBLISHED', enabled: canRetire.value, run: retire },
].filter(option => option.enabled))
type VersionAction = typeof availableVersionActions.value[number]
const detailPanelVisible = ref(false)
const targetSelection = ref<NumberingRuleVersionSummary>()
const targetAction = ref<VersionAction>()
const targetRule = ref<NumberingRuleSummary>()
const targetVersions = ref<NumberingRuleVersionSummary[]>([])
const targetLoading = ref(false)
let targetGeneration = 0
function closeTargetPicker() {
  targetGeneration++
  targetSelection.value = undefined
  targetAction.value = undefined
  targetVersions.value = []
  targetRule.value = undefined
  targetLoading.value = false
}
async function chooseActionTarget(rule: NumberingRuleSummary, option: VersionAction) {
  if (!canRead.value || !availableVersionActions.value.includes(option)
      || !rules.value.some(row => row.ruleCode === rule.ruleCode)) return
  closeTargetPicker()
  const generation = targetGeneration, context = governanceContext.value
  targetAction.value = option
  targetRule.value = rule
  targetLoading.value = true
  try {
    const candidates = await listNumberingRuleVersions(rule.ruleCode)
    if (generation !== targetGeneration || !currentPage(context)) return
    targetVersions.value = candidates.filter(candidate => !option.state || candidate.status === option.state)
  } finally {
    if (generation === targetGeneration) targetLoading.value = false
  }
}
async function executeTarget() {
  const version = targetSelection.value
  const rule = targetRule.value
  const option = availableVersionActions.value.find(candidate => candidate.key === targetAction.value?.key)
  if (!rule || !option || !version || !targetVersions.value.includes(version) || governanceDisposed) return
  selectedRule.value = rule
  detailPanelVisible.value = false
  closeTargetPicker()
  await option.run(version)
}
watch([governanceContext, availableVersionActions], () => {
  if (targetAction.value) closeTargetPicker()
}, { flush: 'sync' })
onUnmounted(closeTargetPicker)

async function selectRule(rule: NumberingRuleSummary, view: 'versions' | 'definition' | 'audit' | 'ledger' = 'versions') {
  const visible = view === 'versions' ? canVersions : view === 'definition' ? canDefinition : view === 'audit' ? canAuditRead : canBrowseDetails
  if (!visible.value || governanceDisposed || !rules.value.some(row => row.ruleCode === rule.ruleCode)) return
  const context = governanceContext.value, generation = ++versionsGeneration
  selectedRule.value = rule
  detailPanelVisible.value = true
  versions.value = []; editorGeneration++; auditGeneration++
  detailTab.value = canDefinition.value ? 'definition' : canAuditRead.value ? 'audit' : canSequenceRead.value ? 'sequence' : canReleasedRead.value ? 'released' : canLogRead.value ? 'log' : ''
  sequenceStates.value = []; allocations.value = []; releasedAllocations.value = []; ruleAudits.value = []
  auditAfterId.value = 0; auditCursors.value = []
  ;(['sequence', 'released', 'log'] as OperationalTab[]).forEach(key => { detailAfterIds[key] = 0; detailCursors[key] = [] })
  if (view === 'ledger') { await loadDetailTab(detailTab.value); return }
  if (detailTab.value === 'audit') await loadDetailTab('audit')
  if (!currentPage(context) || generation !== versionsGeneration || !visible.value || !(canDefinition.value || canVersions.value)) return
  const rows = await listNumberingRuleVersions(rule.ruleCode)
  if (visible.value && (canDefinition.value || canVersions.value) && currentPage(context) && generation === versionsGeneration && selectedRule.value?.ruleCode === rule.ruleCode) versions.value = rows
}
async function loadDetailTab(key: string | number) {
  if (!selectedRule.value || key === 'definition') return
  if (key === 'audit') {
    if (!canAuditRead.value) return
    const context = ledgerContext.value, generation = ++auditGeneration
    const current = () => !governanceDisposed && context === ledgerContext.value && generation === auditGeneration && canAuditRead.value
    detailLoading.value = true
    try { const rows = await listNumberingRuleAudits({ ruleCode: selectedRule.value.ruleCode, action: auditAction.value, limit: detailPageSize, afterId: auditAfterId.value }); if (current()) ruleAudits.value = rows }
    finally { if (current()) detailLoading.value = false }
    return
  }
  if (platformScope.value || !canOperationalTab(key)) return
  const generation = ++ledgerGeneration
  const context = ledgerContext.value
  const current = () => !ledgerDisposed && generation === ledgerGeneration && context === ledgerContext.value && canOperationalTab(key)
  detailLoading.value = true
  try {
    const ruleCode = selectedRule.value.ruleCode
    if (key === 'sequence') {
      const rows = await listNumberingSequenceStates({ ruleCode, limit: detailPageSize, afterId: detailAfterIds.sequence })
      if (current()) sequenceStates.value = rows
    } else if (key === 'released') {
      const rows = await listNumberingAllocations(allocationQuery('RELEASED', detailAfterIds.released))
      if (current()) releasedAllocations.value = rows
    } else if (key === 'log') {
      const rows = await listNumberingAllocations(allocationQuery(allocationFilter.status, detailAfterIds.log))
      if (current()) allocations.value = rows
    }
  } finally { if (current()) detailLoading.value = false }
}
async function resetAuditPage() { auditAfterId.value = 0; auditCursors.value = []; await loadDetailTab('audit') }
async function nextAuditPage() {
  const last = ruleAudits.value.at(-1); if (!last) return
  auditCursors.value.push(auditAfterId.value); auditAfterId.value = last.auditId; await loadDetailTab('audit')
}
async function previousAuditPage() { auditAfterId.value = auditCursors.value.pop() ?? 0; await loadDetailTab('audit') }
const optionalIso = (value: string) => value ? new Date(value).toISOString() : undefined
const allocationQuery = (status: string | undefined, afterId = 0) => ({
  ruleCode: selectedRule.value?.ruleCode, status, afterId, limit: detailPageSize,
  documentNumber: allocationFilter.documentNumber || undefined,
  businessType: allocationFilter.businessType || undefined,
  businessId: allocationFilter.businessId || undefined,
  createdFrom: optionalIso(allocationFilter.createdFrom), createdTo: optionalIso(allocationFilter.createdTo),
})
async function resetDetailPage(key: OperationalTab) { detailAfterIds[key] = 0; detailCursors[key] = []; await loadDetailTab(key) }
async function nextDetailPage(key: OperationalTab) {
  const rows = key === 'sequence' ? sequenceStates.value : key === 'released' ? releasedAllocations.value : allocations.value
  const last = rows.at(-1)
  if (!last) return
  detailCursors[key].push(detailAfterIds[key])
  detailAfterIds[key] = key === 'sequence' ? (last as SequenceStateRecord).stateId : (last as NumberAllocationRecord).allocationId
  await loadDetailTab(key)
}
async function previousDetailPage(key: OperationalTab) { detailAfterIds[key] = detailCursors[key].pop() ?? 0; await loadDetailTab(key) }
async function resetAllocationFilter(key: 'released' | 'log') {
  Object.assign(allocationFilter, { documentNumber: '', status: undefined, businessType: '', businessId: '', createdFrom: '', createdTo: '' })
  await resetDetailPage(key)
}
async function exportAllocationLog(status?: string) {
  if (!canExportFor(status) || platformScope.value || !selectedRule.value || ledgerDisposed) return
  const context = ledgerContext.value
  const generation = ledgerGeneration
  const { limit: _limit, afterId: _afterId, ...query } = allocationQuery(status)
  const content = await exportNumberingAllocations(query)
  if (ledgerDisposed || generation !== ledgerGeneration || context !== ledgerContext.value || !canExportFor(status)) return
  const url = URL.createObjectURL(new Blob(['\ufeff', content], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a'); link.href = url; link.download = `numbering-${selectedRule.value?.ruleCode || 'log'}.csv`; link.click()
  URL.revokeObjectURL(url)
}
function openCreate() { if (!canCreate.value || !quotaReady.value || governanceDisposed || saving.value) return; editorGeneration++; editorContext = governanceContext.value; editing.value = undefined; assignDraft(blank()); editorOpen.value = true }
async function openEdit(version: NumberingRuleVersionSummary) {
  if (!selectedRule.value || !canUpdate.value || governanceDisposed || saving.value) return
  const context = governanceContext.value, code = selectedRule.value.ruleCode, generation = ++editorGeneration
  const loaded = await getStructuredNumberingRule(code, version.version)
  if (!currentPage(context) || generation !== editorGeneration || !canUpdate.value || selectedRule.value?.ruleCode !== code) return
  editorContext = context; editing.value = loaded; assignDraft(loaded); editorOpen.value = true
}
async function save() {
  if (saving.value || !editorOpen.value || !editorContext || !currentPage(editorContext) || (editing.value ? !canUpdate.value : !canCreate.value || !quotaReady.value)) return
  const context = editorContext, generation = editorGeneration
  draft.elements.forEach((item, index) => item.order = index)
  const errors = validateStructuredRuleDraft(draft)
  if (errors.length) { message.error(errors[0]); return }
  const payload = JSON.parse(JSON.stringify(draft)) as StructuredRuleDraft, existing = editing.value, selected = selectedRule.value
  saving.value = true
  try {
    existing ? await updateStructuredNumberingRule({ ...existing, ...payload }) : await createStructuredNumberingRule(payload)
    if (!currentPage(context) || generation !== editorGeneration) return
    message.success('草稿已保存'); editorOpen.value = false; saving.value = false; await loadRules()
    if (currentPage(context) && selected) await selectRule(selected)
  } finally { if (currentPage(context) && generation === editorGeneration) saving.value = false }
}
async function showPreview(version: NumberingRuleVersionSummary) {
  if (!selectedRule.value || !canPreview.value || governanceDisposed || saving.value) return
  const context = governanceContext.value, code = selectedRule.value.ruleCode, generation = ++editorGeneration
  const result = await previewNumberingRule(code, version.version)
  if (!currentPage(context) || generation !== editorGeneration || !canPreview.value || selectedRule.value?.ruleCode !== code) return
  preview.value = result; previewOpen.value = true
}
async function publish(version: NumberingRuleVersionSummary) {
  if (!selectedRule.value || !canPublish.value || governanceDisposed) return
  const context = governanceContext.value, selected = selectedRule.value
  await publishNumberingRule(selected.ruleCode, version.version, version.versionLock)
  if (!currentPage(context)) return
  message.success('规则已发布'); await loadRules(); if (currentPage(context)) await selectRule(selected)
}
async function copyPublished(rule: NumberingRuleSummary) {
  if (!rule.currentVersion || !canCopy.value || !quotaReady.value || governanceDisposed || !rules.value.some(row => row.ruleCode === rule.ruleCode)) return
  const context = governanceContext.value
  await copyNumberingRuleVersion(rule.ruleCode, rule.currentVersion)
  if (!currentPage(context)) return
  message.success('已复制为新草稿'); await selectRule(rule)
}
function confirmVersion(version: NumberingRuleVersionSummary, operation: 'delete' | 'retire') {
  if (!selectedRule.value || governanceDisposed || (operation === 'delete' ? !canDelete.value : !canRetire.value)) return
  const context = governanceContext.value, selected = selectedRule.value, snapshot = { ...version }
  const dialog: ReturnType<typeof Modal.confirm> = Modal.confirm({ title: operation === 'delete' ? '删除草稿' : '停用规则', content: operation === 'delete' ? '删除后不可恢复。' : '停用后将停止按此版本发号。',
    onOk: async () => {
      if (!currentPage(context) || (operation === 'delete' ? !canDelete.value : !canRetire.value)) return
      if (operation === 'delete') await deleteNumberingRuleDraft(selected.ruleCode, snapshot.version, snapshot.versionLock, '控制台删除草稿')
      else await retireNumberingRule(selected.ruleCode, snapshot.version, snapshot.versionLock, '控制台停用规则')
      if (!currentPage(context)) return
      await loadRules(); if (currentPage(context)) await selectRule(selected)
    }, afterClose: () => confirmations.delete(dialog),
  })
  confirmations.add(dialog)
}
function removeDraft(version: NumberingRuleVersionSummary) { confirmVersion(version, 'delete') }
function retire(version: NumberingRuleVersionSummary) { confirmVersion(version, 'retire') }
onMounted(() => { loadRules(); loadGovernance() })
</script>

<style scoped>
.numbering-page { padding: 16px; }
.governance-row { margin-bottom: 16px; }
.version-card { margin-top: 16px; }
.detail-toolbar { display: grid; grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); margin-bottom: 12px; gap: 8px; }
.detail-pagination { display: flex; margin-top: 12px; justify-content: flex-end; gap: 8px; }
.editor-section { margin-bottom: 16px; background: #fff; border: 1px solid #f0f0f0; border-radius: 4px; }
.editor-section-title { padding: 11px 16px; color: rgba(0, 0, 0, .88); background: #fafafa; border-bottom: 1px solid #f0f0f0; font-size: 16px; font-weight: 500; }
.rule-definition-section :deep(.ant-row) { padding: 16px 16px 0; }
.rule-preview-content { padding: 16px 16px 0; }
.rule-preview-title { display: flex; margin-bottom: 8px; align-items: center; justify-content: space-between; color: #595959; font-weight: 500; }
.rule-preview-title span:last-child { color: #8c8c8c; font-size: 12px; font-weight: 400; }
.encoding-mode-content { padding: 16px; }
.encoding-mode-form-item { margin-bottom: 0; }
.preview-scroll { min-height: 70px; padding: 6px 2px 10px; overflow-x: auto; }
.preview-track { display: flex; width: max-content; min-width: 100%; align-items: flex-start; gap: 8px; }
.preview-group { display: flex; flex: none; flex-direction: column; align-items: center; }
.preview-cells { display: flex; }
.preview-cell { display: inline-flex; width: 30px; height: 34px; margin-left: -1px; align-items: center; justify-content: center; color: #262626; background: #fff; border: 1px solid #bfbfbf; font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; font-size: 15px; }
.preview-cell:first-child { margin-left: 0; border-radius: 3px 0 0 3px; }
.preview-cell:last-child { border-radius: 0 3px 3px 0; }
.preview-cell:only-child { border-radius: 3px; }
.segment-type { margin-top: 5px; padding: 1px 7px; color: #1677ff; background: #e6f4ff; border-radius: 8px; font-size: 11px; line-height: 18px; }
.element-section-title { display: flex; align-items: center; justify-content: space-between; margin: 24px 0 12px; color: rgba(0, 0, 0, .88); font-size: 16px; font-weight: 500; }
.element-section-title::before { width: 3px; height: 16px; margin-right: 8px; background: #1677ff; content: ''; }
.element-section-title > span { flex: 1; }
.element-table-header, .element-row { display: grid; grid-template-columns: 150px minmax(180px, 1fr) 90px 100px 110px minmax(310px, auto); gap: 8px; align-items: center; }
.element-table-header { padding: 9px 12px; color: #595959; background: #fafafa; border: 1px solid #f0f0f0; font-weight: 500; }
.element-row { padding: 10px 12px; border: 1px solid #f0f0f0; border-top: 0; }
.full-width-input { width: 100%; }
.advanced-settings { display: grid; width: 280px; gap: 10px; }
.advanced-settings label { display: grid; grid-template-columns: 76px 1fr; gap: 8px; align-items: center; }
.character-sequence-settings { width: 360px; }
.sequence-settings { width: 330px; }
.advanced-settings :deep(.ant-input-number) { width: 100%; }
.sequence-capacity { padding: 8px; color: #595959; background: #fafafa; border-radius: 4px; overflow-wrap: anywhere; }
.other-settings { display: grid; gap: 12px; }
.other-setting-item { display: grid; grid-template-columns: 150px minmax(0, 1fr); min-height: 64px; padding: 14px 16px; align-items: start; gap: 16px; border: 1px solid #f0f0f0; border-radius: 4px; }
.other-setting-label { color: rgba(0, 0, 0, .88); font-weight: 500; line-height: 32px; }
.strategy-radio-group { display: flex; min-height: 32px; align-items: center; gap: 18px; flex-wrap: wrap; }
@media (max-width: 1000px) {
  .other-setting-item { grid-template-columns: 1fr; gap: 6px; }
  .element-table-header { display: none; }
  .element-row { grid-template-columns: 1fr 1fr; border-top: 1px solid #f0f0f0; margin-bottom: 8px; }
}
</style>
