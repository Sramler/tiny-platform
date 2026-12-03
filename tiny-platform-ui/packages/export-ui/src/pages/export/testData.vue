<template>
  <div class="content-container" style="position: relative;">
    <a-alert v-if="pendingRecoveryError || drawerWriteSession.pending && !drawerVisible" type="warning" show-icon
      :message="pendingRecoveryError || '上次保存结果尚未确认'" description="这里只检查原保存结果，不会重新提交；确认前不能新建或编辑保存。" >
      <template #action><a-button :loading="checkingResult" @click="handleCheckOriginalResult">检查保存结果</a-button></template>
    </a-alert>
    <a-button v-if="parkedWriteDraft && !drawerVisible" :disabled="drawerSaving" @click="resumeWriteDraft">返回保存草稿</a-button>
    <div class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item v-if="!isPlatformRuntime" label="当前查询范围">
            <a-input :value="activeTenantIdDisplay" disabled />
          </a-form-item>
          <a-form-item v-else label="当前查询范围"><a-input value="平台作用域" disabled /></a-form-item>
          <a-form-item v-if="canViewRows && canEditRows" label="记录范围">
            <a-radio-group v-model:value="preferredPurpose" size="small">
              <a-radio-button value="view">可查看</a-radio-button><a-radio-button value="edit">可编辑</a-radio-button>
            </a-radio-group>
          </a-form-item>
          <a-form-item label="产品编码">
            <a-input v-model:value="query.productCode" placeholder="请输入产品编码" allow-clear />
          </a-form-item>
          <a-form-item label="状态">
            <a-select v-model:value="query.status" allow-clear placeholder="全部状态" style="width: 160px">
              <a-select-option value="UNBILLED">UNBILLED</a-select-option>
              <a-select-option value="BILLED">BILLED</a-select-option>
              <a-select-option value="ADJUSTED">ADJUSTED</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch">搜索</a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="table-container" ref="tableContentRef">
        <!-- 工具栏固定在顶部，不随表格滚动 -->
        <div class="toolbar-container">
          <div class="table-title">
            导出测试数据（demo_export_usage）
          </div>
          <div class="table-actions">
            <a-button v-if="presentation.visible('demo-usage-create')" type="link" @click="openCreateDrawer" class="toolbar-btn">
              <template #icon>
                <PlusOutlined />
              </template>
              新建
            </a-button>
            <a-button v-if="presentation.visible('demo-usage-generate')" type="primary" @click="openGenerateDrawer" class="toolbar-btn">
              生成测试数据（单次最多 10000 条）
            </a-button>
            <a-button v-if="presentation.visible('demo-usage-clear')" danger @click="handleClearDemo" class="toolbar-btn">
              删除当前页明确记录
            </a-button>
            <a-tooltip title="刷新">
              <span class="action-icon" @click="throttledRefresh">
                <ReloadOutlined :spin="refreshing" />
              </span>
            </a-tooltip>
            <a-tooltip :title="showSortTooltip ? '关闭排序提示' : '开启排序提示'">
              <PoweroffOutlined :class="['action-icon', { active: showSortTooltip }]"
                @click="showSortTooltip = !showSortTooltip" />
            </a-tooltip>
            <a-tooltip :title="zebraStripeEnabled ? '关闭斑马纹' : '开启斑马纹'">
              <div class="zebra-stripe-switch">
                <a-switch v-model:checked="zebraStripeEnabled" size="small" />
              </div>
            </a-tooltip>
            <a-tooltip :title="cellCopyEnabled ? '关闭单元格复制' : '开启单元格复制'">
              <CopyOutlined :class="['action-icon', { active: cellCopyEnabled }]"
                @click="cellCopyEnabled = !cellCopyEnabled" />
            </a-tooltip>
            <a-dropdown placement="bottomRight" trigger="click">
              <a-tooltip title="表格密度">
                <ColumnHeightOutlined class="action-icon" />
              </a-tooltip>
              <template #overlay>
                <a-menu @click="handleDensityMenuClick" :selected-keys="[tableSize]">
                  <a-menu-item key="default">
                    <span>标准</span>
                  </a-menu-item>
                  <a-menu-item key="middle">
                    <span>中等</span>
                  </a-menu-item>
                  <a-menu-item key="small">
                    <span>紧凑</span>
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
            <a-popover placement="bottomRight" trigger="click" :destroyTooltipOnHide="false">
              <template #content>
                <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
                  <div style="display: flex; align-items: center;">
                    <a-checkbox
                      :checked="showColumnKeys && showColumnKeys.length > 0 && allColumns && allColumns.length > 0 && showColumnKeys.length === allColumns.length"
                      :indeterminate="showColumnKeys && showColumnKeys.length > 0 && allColumns && allColumns.length > 0 && showColumnKeys.length < allColumns.length"
                      @change="onCheckAllChange" />
                    <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
                  </div>
                  <span style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;" @click="resetColumnOrder">
                    重置
                  </span>
                </div>
                <VueDraggable v-if="draggableColumns && Array.isArray(draggableColumns) && draggableColumns.length > 0"
                  v-model="draggableColumns" :item-key="(item: any) => item?.dataIndex || `col_${Math.random()}`"
                  handle=".drag-handle" @end="onDragEnd" class="draggable-columns" ghost-class="sortable-ghost"
                  chosen-class="sortable-chosen" tag="div">
                  <template #item="{ element: col }">
                    <div v-if="col && col.dataIndex" class="draggable-column-item">
                      <HolderOutlined class="drag-handle" />
                      <a-checkbox
                        :checked="showColumnKeys && Array.isArray(showColumnKeys) && showColumnKeys.includes(col.dataIndex)"
                        @change="(e: any) => {
                          if (e && e.target && col && col.dataIndex) {
                            onCheckboxChange(col.dataIndex, e.target.checked)
                          }
                        }">
                        {{ col.title }}
                      </a-checkbox>
                    </div>
                  </template>
                </VueDraggable>
                <div v-else style="padding: 16px; text-align: center; color: var(--color-text-secondary, #595959);">
                  暂无列数据
                </div>
              </template>
              <a-tooltip title="列设置">
                <SettingOutlined class="action-icon" />
              </a-tooltip>
            </a-popover>
          </div>
        </div>

        <div class="table-scroll-container">
          <a-table :columns="columns" :data-source="tableData" :pagination="false"
            :row-key="(record: any) => String(record.id)" bordered :loading="loading"
            :scroll="{ x: tableScrollX, y: tableBodyHeight }" :locale="tableLocale"
            :show-sorter-tooltip="showSortTooltip" :row-class-name="getRowClassName"
            :size="tableSize === 'default' ? undefined : tableSize">
            <template #bodyCell="{ column, record }">
              <template v-if="column && !canReadRecordField(record, column.dataIndex)">—</template>
              <template v-else-if="column && column.dataIndex === 'recordTenantId'">
                {{ record.recordTenantId == null ? '平台' : record.recordTenantId }}
              </template>
              <template v-else-if="column && column.dataIndex === 'status'">
                <a-tag :color="statusColorMap[record.status] || 'default'">
                  {{ record.status }}
                </a-tag>
              </template>
              <template v-else-if="column && column.dataIndex === 'billable'">
                <a-tag :color="record.billable ? 'green' : 'red'">
                  {{ record.billable ? '是' : '否' }}
                </a-tag>
              </template>
              <template v-else-if="column && column.dataIndex === 'priority'">
                <a-tag :color="getPriorityColor(record.priority)">
                  {{ getPriorityText(record.priority) }}
                </a-tag>
              </template>
              <template v-else-if="column && column.dataIndex === 'tags'">
                <a-space v-if="record.tags && Array.isArray(record.tags) && record.tags.length > 0" size="small">
                  <a-tag v-for="(tag, idx) in record.tags" :key="idx" color="blue">{{ tag }}</a-tag>
                </a-space>
                <span v-else-if="record.tags && typeof record.tags === 'string'">
                  <a-space size="small">
                    <a-tag v-for="(tag, idx) in JSON.parse(record.tags)" :key="idx" color="blue">{{ tag }}</a-tag>
                  </a-space>
                </span>
                <span v-else>-</span>
              </template>
              <template v-else-if="column && column.dataIndex === 'qualityScore'">
                <div class="quality-score-cell">
                  <a-rate :value="record.qualityScore || 0" disabled :count="5" />
                </div>
              </template>
              <template v-else-if="column && column.dataIndex === 'discountPercentage'">
                <span>{{ record.discountPercentage ?? 0 }}%</span>
              </template>
              <template v-else-if="column && column.dataIndex === 'categoryPath'">
                {{ formatCategoryPath(record.categoryPath) }}
              </template>
              <template v-else-if="column && column.dataIndex === 'themeColor'">
                <div style="display: flex; align-items: center; gap: 8px;">
                  <div
                    :style="{ width: '20px', height: '20px', backgroundColor: record.themeColor || '#1890ff', border: '1px solid #d9d9d9', borderRadius: '4px' }">
                  </div>
                  <span>{{ record.themeColor || '-' }}</span>
                </div>
              </template>
              <template v-else-if="column && column.dataIndex === 'apiKey'">
                <span v-if="record.apiKey">{{ record.apiKey.substring(0, 8) }}***</span>
                <span v-else>-</span>
              </template>
              <template v-else-if="column && column.dataIndex === 'selectedFeatures'">
                <a-space
                  v-if="record.selectedFeatures && Array.isArray(record.selectedFeatures) && record.selectedFeatures.length > 0"
                  size="small">
                  <a-tag v-for="(feature, idx) in record.selectedFeatures" :key="idx" color="green">{{ feature
                  }}</a-tag>
                </a-space>
                <span v-else-if="record.selectedFeatures && typeof record.selectedFeatures === 'string'">
                  <a-space size="small">
                    <a-tag v-for="(feature, idx) in JSON.parse(record.selectedFeatures)" :key="idx" color="green">{{
                      feature }}</a-tag>
                  </a-space>
                </span>
                <span v-else>-</span>
              </template>
              <template v-else-if="column && column.dataIndex === 'paymentMethod'">
                <a-tag :color="getPaymentMethodColor(record.paymentMethod)">
                  {{ getPaymentMethodText(record.paymentMethod) }}
                </a-tag>
              </template>
              <template v-else-if="column && column.dataIndex === 'attachmentInfo'">
                <span
                  v-if="record.attachmentInfo && Array.isArray(record.attachmentInfo) && record.attachmentInfo.length > 0">
                  {{ record.attachmentInfo.length }} 个文件
                </span>
                <span v-else-if="record.attachmentInfo && typeof record.attachmentInfo === 'string'">
                  {{ JSON.parse(record.attachmentInfo).length }} 个文件
                </span>
                <span v-else>-</span>
              </template>
              <template v-else-if="column && (column.dataIndex === 'description' || column.dataIndex === 'notes')">
                <a-tooltip v-if="record[column.dataIndex]">
                  <template #title>{{ record[column.dataIndex] }}</template>
                  <span
                    style="display: block; max-width: 200px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">
                    {{ record[column.dataIndex] }}
                  </span>
                </a-tooltip>
                <span v-else>-</span>
              </template>
              <template v-else-if="column && column.dataIndex === 'action'">
                <div class="action-buttons">
                  <a-button v-if="presentation.visible('demo-usage-update') && (!isPlatformRuntime || record.recordTenantId == null)" type="link" size="small" @click.stop="openEditDrawer(record)" class="action-btn">
                    <template #icon>
                      <EditOutlined />
                    </template>
                    编辑
                  </a-button>
                  <a-button v-if="presentation.visible('demo-usage-delete') && (!isPlatformRuntime || record.recordTenantId == null)" type="link" size="small" danger @click.stop="handleDelete(record)" class="action-btn">
                    <template #icon>
                      <DeleteOutlined />
                    </template>
                    删除
                  </a-button>
                  <a-button v-if="presentation.visible('demo-usage-view')" type="link" size="small" @click.stop="throttledView(record)" class="action-btn">
                    <template #icon>
                      <EyeOutlined />
                    </template>
                    查看
                  </a-button>
                </div>
              </template>
              <template v-else>
                <template v-if="cellCopyEnabled && column.dataIndex && column.dataIndex !== 'action'">
                  <span class="cell-text">
                    {{ record[column.dataIndex as string] ?? '-' }}
                  </span>
                  <CopyOutlined class="cell-copy-icon"
                    @click.stop="handleCellCopy(record[column.dataIndex as string], (column.title as string) || '')" />
                </template>
                <span v-else-if="column && column.dataIndex">{{ record[column.dataIndex as string] }}</span>
                <span v-else>-</span>
              </template>
            </template>
          </a-table>
        </div>
        <div class="pagination-container" ref="paginationRef">
          <div class="pagination-left">
            <div class="export-group">
              <a-button v-if="presentation.visible('demo-export-sync')" :title="exportLimitsDescription" type="primary" :loading="exporting" @click="handleExportSync" class="export-btn">
                <template #icon>
                  <DownloadOutlined />
                </template>
                导出当前页
              </a-button>
              <a-button v-if="presentation.visible('demo-export-async')" :title="exportLimitsDescription" :loading="exportingAsync" @click="handleExportAsync" class="export-btn">
                <template #icon>
                  <DownloadOutlined />
                </template>
                导出全部（异步）
              </a-button>
            </div>
          </div>
          <a-pagination v-model:current="pagination.current" :page-size="pagination.pageSize"
            :total="paginationConfig.total" :show-size-changer="pagination.showSizeChanger"
            :page-size-options="paginationConfig.pageSizeOptions" :show-total="pagination.showTotal"
            @change="handlePageChange" @showSizeChange="handlePageSizeChange" :locale="{ items_per_page: '条/页' }" />
        </div>
      </div>
    </div>

    <a-drawer :open="drawerVisible"
      :title="drawerMode === 'create' ? '新建测试数据' : drawerMode === 'edit' ? '编辑测试数据' : '查看测试数据'" width="50%"
      :get-container="false" :style="{ position: 'absolute' }" @close="handleDrawerClose">
      <a-alert v-if="drawerMode !== 'view' && (drawerWriteSession.pending || drawerWriteSession.attempt?.phase === 'unknown')" type="warning" show-icon
        message="上次保存结果尚未确认，当前草稿已保留"
        description="请检查原保存结果；不会再次提交或提交现在修改的内容。权限变化时会保留待确认状态，不能另建命令重复保存。" />
      <a-alert v-else-if="drawerMode !== 'view' && drawerWriteSession.attempt?.phase === 'rejected'" type="info" show-icon
        message="上次保存未提交成功，草稿已保留" description="核对内容或完成所需验证后，可再次手动保存；不会自动提交。" />
      <a-alert v-else-if="drawerMode !== 'view' && drawerConfirmedResult" type="success" show-icon :message="drawerConfirmedResult"
        description="当前草稿没有再次提交。请关闭后重新读取已保存记录，或明确新建另一条记录。" />
      <a-form :model="formState" layout="vertical">
        <a-form-item label="记录归属">
          <a-input :value="formState.recordTenantId == null ? '平台' : `租户 ${formState.recordTenantId}`" disabled />
        </a-form-item>
        <a-form-item v-if="drawerMode === 'create'" label="添加可选信息"
          extra="选择后填写的内容将一并保存；未选择的信息留空。保存时会检查本次内容是否允许写入。">
          <a-select v-model:value="createOptionalFields" mode="multiple" :options="createOptionalFieldOptions"
            :disabled="drawerSaving || !!drawerConfirmedResult" data-testid="create-optional-fields" placeholder="选择本次需要填写的信息" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('usageDate')" label="用量日期">
          <a-date-picker v-model:value="formState.usageDate" style="width: 100%" :disabled="!canWriteFormField('usageDate')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('productCode')" label="产品编码">
          <a-input v-model:value="formState.productCode" :disabled="!canWriteFormField('productCode')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('productName')" label="产品名称">
          <a-input v-model:value="formState.productName" :disabled="!canWriteFormField('productName')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('planTier')" label="套餐档位">
          <a-input v-model:value="formState.planTier" :disabled="!canWriteFormField('planTier')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('region')" label="区域">
          <a-input v-model:value="formState.region" :disabled="!canWriteFormField('region')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('usageQty')" label="用量数量">
          <a-input-number v-model:value="formState.usageQty" :min="0" style="width: 100%"
            :disabled="!canWriteFormField('usageQty')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('unit')" label="单位">
          <a-input v-model:value="formState.unit" :disabled="!canWriteFormField('unit')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('unitPrice')" label="单价">
          <a-input-number v-model:value="formState.unitPrice" :min="0" style="width: 100%"
            :disabled="!canWriteFormField('unitPrice')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('amount')" label="金额">
          <a-input-number v-model:value="formState.amount" :min="0" style="width: 100%"
            :disabled="!canWriteFormField('amount')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('currency')" label="币种">
          <a-input v-model:value="formState.currency" :disabled="!canWriteFormField('currency')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('taxRate')" label="税率">
          <a-input-number v-model:value="formState.taxRate" :min="0" :max="1" :step="0.0001" style="width: 100%"
            :disabled="!canWriteFormField('taxRate')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('billable')" label="是否计费">
          <a-switch v-model:checked="formState.billable" :disabled="!canWriteFormField('billable')" />
        </a-form-item>
        <a-form-item v-if="canReadFormField('status')" label="状态">
          <a-select v-model:value="formState.status" :disabled="!canWriteFormField('status')">
            <a-select-option value="UNBILLED">UNBILLED</a-select-option>
            <a-select-option value="BILLED">BILLED</a-select-option>
            <a-select-option value="ADJUSTED">ADJUSTED</a-select-option>
          </a-select>
        </a-form-item>

        <a-divider>扩展字段（表单组件示例）</a-divider>

        <a-form-item v-if="canReadFormField('description')" label="描述信息（TextArea）">
          <a-textarea v-model:value="formState.description" :rows="3" :disabled="!canWriteFormField('description')"
            placeholder="请输入描述信息" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('priority')" label="优先级（Radio）">
          <a-radio-group v-model:value="formState.priority" :disabled="!canWriteFormField('priority')">
            <a-radio value="LOW">低</a-radio>
            <a-radio value="MEDIUM">中</a-radio>
            <a-radio value="HIGH">高</a-radio>
            <a-radio value="URGENT">紧急</a-radio>
          </a-radio-group>
        </a-form-item>

        <a-form-item v-if="canReadFormField('tags')" label="标签（Checkbox）">
          <a-checkbox-group v-model:value="formState.tags" :disabled="!canWriteFormField('tags')">
            <a-checkbox value="重要">重要</a-checkbox>
            <a-checkbox value="VIP">VIP</a-checkbox>
            <a-checkbox value="测试">测试</a-checkbox>
            <a-checkbox value="生产">生产</a-checkbox>
          </a-checkbox-group>
        </a-form-item>

        <a-form-item v-if="canReadFormField('usageTime')" label="使用时间（TimePicker）">
          <a-time-picker v-model:value="formState.usageTime" style="width: 100%" :disabled="!canWriteFormField('usageTime')"
            format="HH:mm:ss" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('qualityScore')" label="质量评分（Rate）">
          <a-rate v-model:value="formState.qualityScore" :disabled="!canWriteFormField('qualityScore')" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('discountPercentage')" label="折扣百分比（Slider）">
          <a-slider v-model:value="formState.discountPercentage" :min="0" :max="100"
            :disabled="!canWriteFormField('discountPercentage')" />
          <span style="margin-left: 8px">{{ formState.discountPercentage }}%</span>
        </a-form-item>

        <a-form-item v-if="canReadFormField('categoryPath')" label="分类路径（Cascader）">
          <a-cascader v-model:value="formState.categoryPath" :options="cascaderOptions"
            :disabled="!canWriteFormField('categoryPath')" placeholder="请选择分类路径" style="width: 100%" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('departmentId')" label="部门（TreeSelect）">
          <a-tree-select v-model:value="formState.departmentId" :tree-data="departmentTreeData"
            :disabled="!canWriteFormField('departmentId')" placeholder="请选择部门" allow-clear style="width: 100%" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('customerName')" label="客户名称（AutoComplete）">
          <a-auto-complete v-model:value="formState.customerName" :options="customerOptions"
            :disabled="!canWriteFormField('customerName')" placeholder="请输入客户名称" style="width: 100%" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('themeColor')" label="主题颜色（ColorPicker）">
          <a-input v-model:value="formState.themeColor" :disabled="!canWriteFormField('themeColor')" placeholder="#1890ff">
            <template #prefix>
              <div
                :style="{ width: '20px', height: '20px', backgroundColor: formState.themeColor, border: '1px solid #d9d9d9', borderRadius: '4px' }">
              </div>
            </template>
          </a-input>
        </a-form-item>

        <a-form-item v-if="canReadFormField('apiKey')" label="API密钥（Input.Password）">
          <a-input-password v-model:value="formState.apiKey" :disabled="!canWriteFormField('apiKey')" placeholder="请输入API密钥" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('searchKeyword')" label="搜索关键词（Input.Search）">
          <a-input-search v-model:value="formState.searchKeyword" :disabled="!canWriteFormField('searchKeyword')"
            placeholder="请输入搜索关键词" @search="handleSearchKeyword" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('dateRange')" label="日期范围（RangePicker）">
          <a-range-picker v-model:value="formState.dateRange" style="width: 100%" :disabled="!canWriteFormField('dateRange')" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('selectedFeatures')" label="选中功能（Select Multiple）">
          <a-select v-model:value="formState.selectedFeatures" mode="multiple" :disabled="!canWriteFormField('selectedFeatures')"
            placeholder="请选择功能" style="width: 100%">
            <a-select-option value="feature1">功能1</a-select-option>
            <a-select-option value="feature2">功能2</a-select-option>
            <a-select-option value="feature3">功能3</a-select-option>
            <a-select-option value="feature4">功能4</a-select-option>
          </a-select>
        </a-form-item>

        <a-form-item v-if="canReadFormField('minValue')" label="数值范围">
          <a-space>
            <a-input-number v-model:value="formState.minValue" :min="0" placeholder="最小值"
              :disabled="!canWriteFormField('minValue')" />
            <span>~</span>
            <a-input-number v-model:value="formState.maxValue" :min="0" placeholder="最大值"
              :disabled="!canWriteFormField('minValue')" />
          </a-space>
        </a-form-item>

        <a-form-item v-if="canReadFormField('timeRange')" label="时间范围">
          <a-range-picker v-model:value="formState.timeRange" picker="time" style="width: 100%"
            :disabled="!canWriteFormField('timeRange')" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('paymentMethod')" label="支付方式（Radio.Group）">
          <a-radio-group v-model:value="formState.paymentMethod" :disabled="!canWriteFormField('paymentMethod')">
            <a-radio value="ALIPAY">支付宝</a-radio>
            <a-radio value="WECHAT">微信支付</a-radio>
            <a-radio value="CREDIT_CARD">信用卡</a-radio>
            <a-radio value="BANK_TRANSFER">银行转账</a-radio>
          </a-radio-group>
        </a-form-item>

        <a-form-item v-if="canReadFormField('notes')" label="备注（TextArea）">
          <a-textarea v-model:value="formState.notes" :rows="4" :disabled="!canWriteFormField('notes')"
            placeholder="请输入备注信息" />
        </a-form-item>

        <a-form-item v-if="canReadFormField('attachmentInfo')" label="附件（Upload）">
          <a-upload v-model:file-list="formState.attachmentInfo" :disabled="!canWriteFormField('attachmentInfo')"
            :before-upload="beforeUpload" @remove="handleRemoveFile">
            <a-button>
              <template #icon>
                <UploadOutlined />
              </template>
              上传文件
            </a-button>
          </a-upload>
        </a-form-item>
      </a-form>
      <template #footer>
        <div style="text-align: right;">
          <a-button style="margin-right: 8px" @click="handleDrawerClose">{{ drawerMode === 'view' ? '关闭' : nativeDemoWriteUnresolved(drawerWriteSession) ? '保留草稿并返回' : '取消'
          }}</a-button>
          <a-button v-if="drawerMode === 'view' && parkedWriteDraft" :disabled="drawerSaving" @click="resumeWriteDraft">返回保存草稿</a-button>
          <a-button v-if="drawerWriteSession.pending || drawerWriteSession.attempt?.phase === 'unknown'" :loading="checkingResult" @click="handleCheckOriginalResult">检查保存结果</a-button>
          <a-button v-if="drawerMode !== 'view' && !drawerConfirmedResult" type="primary" :loading="drawerSaving"
            :disabled="drawerSaving || !!drawerWriteSession.pending || drawerWriteSession.attempt?.phase === 'unknown'" @click="handleSubmit">保存</a-button>
        </div>
      </template>
    </a-drawer>

    <a-drawer v-model:open="generateDrawerVisible" title="生成测试数据（单次最多 10000 条）" width="50%" :get-container="false"
      :style="{ position: 'absolute' }" @close="handleGenerateDrawerClose">
      <GenerationPlanSubmission v-if="generationSubmission" :session="generationSubmission" @submitted="onGenerationSubmitted" @new-plan="startNewGeneration" />
      <a-form layout="vertical">
        <a-alert v-if="generationReceipt" :message="`生成状态：${generationReceipt.status}，已写入 ${generationReceipt.stagedRows}/${generationReceipt.expectedRows}`" />
        <a-button v-if="generationReceipt" @click="refreshGeneration">查看生成进度</a-button>
        <a-alert v-if="generationReceipt && ['FAILED', 'EXPIRED'].includes(generationReceipt.status)" data-testid="generation-cleanup-status"
          :type="(generationReceipt.privateRowsRemaining === 0 || generationReceipt.privateRowsRemaining === '0') ? 'success' : 'warning'"
          :message="(generationReceipt.privateRowsRemaining === 0 || generationReceipt.privateRowsRemaining === '0') ? '后台私有数据已清理' : generationReceipt.privateRowsRemaining == null ? '后台清理结果尚未确认' : `后台尚有 ${generationReceipt.privateRowsRemaining} 条私有数据待清理`"
          :description="generationReceipt.cleanupState === 'RETRY' && generationReceipt.cleanupNextAt ? `下次检查：${generationReceipt.cleanupNextAt}` : undefined" />
        <a-alert v-if="generationReceipt?.cleanupState === 'BLOCKED'" type="warning"
          message="后台清理已阻断，不会自动重试"
          :description="generationReceipt.cleanupReason === 'HISTORICAL_DISPATCH_BLOCK'
            ? '此任务保留了历史阻断状态，请联系管理员核对。'
            : '请联系管理员核对当前任务的清理条件。'" />
        <a-alert v-if="generationReceipt?.dispatchState === 'BLOCKED'" type="warning" message="后台执行已阻断，不会自动重试" :description="generationReceipt.dispatchReason || undefined" />
        <a-alert v-else-if="generationReceipt?.dispatchState === 'RETRY' && generationReceipt.status === 'PENDING'" type="info" :message="`等待重试：${generationReceipt.dispatchNextAt || '稍后'}`" />
        <a-alert v-else-if="generationReceipt?.dispatchState === 'RETRY' && generationReceipt.status === 'RUNNING'" type="warning" message="本次执行已停止，等待当前租约到期后处置" />
        <a-button v-if="generationReceipt?.retryEligible && generationReceipt.dispatchState === 'BLOCKED' && generationReceipt.status === 'PENDING' && presentation.visible('demo-generation-retry')" :loading="generationRetrying" :disabled="generationRetryUncertain || generationRefreshing" @click="retryGeneration">恢复原任务</a-button>
      </a-form>
      <template #footer>
        <div style="text-align: right;">
          <a-button style="margin-right: 8px" @click="handleGenerateDrawerClose">取消</a-button>

        </div>
      </template>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount, watch, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { PlusOutlined, ReloadOutlined, EditOutlined, DeleteOutlined, PoweroffOutlined, SettingOutlined, HolderOutlined, DownloadOutlined, DownOutlined, ColumnHeightOutlined, CopyOutlined, EyeOutlined, UploadOutlined } from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import dayjs, { Dayjs } from 'dayjs'
import VueDraggable from 'vuedraggable'
import {
  demoExportUsageList,
  getDemoExportUsage, getDemoExportUsageForEdit,
  nativeDemoContext, nativeDemoContextUnchanged, getDemoUsageGenerationStatus, submitGenerationRetry, type GenerationRetryDraft,
  type RuntimeStamp, type GenerationReceipt, type DemoUsageDefinition, type NativeDemoWriteSession,
  nativeDemoWriteUnresolved, restoreNativeDemoPending, checkNativeDemoWriteResult,
  createDemoExportUsage,
  updateDemoExportUsage,
  deleteDemoExportUsage,
  clearDemoExportUsage,
} from '@tiny-platform/export-ui/api/demoExportUsage'
import GenerationPlanSubmission from './GenerationPlanSubmission.vue'
import { newGenerationSubmission, restoreGenerationSubmission, discardGenerationSubmission, type GenerationSubmission } from '../../api/demoGeneration'
import { useThrottle } from '@tiny-platform/ui-infrastructure/utils/debounce'
import request from '@tiny-platform/ui-infrastructure/utils/request'
import { exportSync, exportAsync, nativeExportLimits } from '@tiny-platform/export-ui/api/export'
import { getActiveTenantId, getLoginMode } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'

const router = useRouter()
const { isPlatformScope } = usePlatformScope()
const { refreshSessionPrincipal, user } = useAuth()
const presentation = useUiActionProjection(ref('/export/testData'), ref(true))
const drawerPreview = ref<RuntimeStamp | null>(null)
const drawerCommandId = ref<string | null>(null)
const generationRetryDraft = ref<GenerationRetryDraft | null>(null)
const generationRefreshing = ref(false)
const generationRetrying = ref(false)
const generationRetryUncertain = ref(false)
const generationReceipt = ref<GenerationReceipt | null>(null)
const generationSubmission = ref<GenerationSubmission | null>(null)
// 登录模式在认证 principal 异步恢复前即可读取，避免平台会话首屏误调用 TENANT API。
const resolvedPlatformSession = ref(getLoginMode() === 'PLATFORM')
const isPlatformRuntime = computed(() => isPlatformScope.value || resolvedPlatformSession.value)

interface DemoUsageFormState {
  id?: string
  revision?: string
  metadata?: unknown
  recordTenantId: number | null
  usageDate?: Dayjs
  productCode: string
  productName: string
  planTier: string
  region: string
  usageQty?: number
  unit: string
  unitPrice?: number
  amount?: number
  currency: string
  taxRate?: number
  billable: boolean
  status: string
  // 新增字段
  description?: string
  priority?: string
  tags?: string[]
  usageTime?: Dayjs
  qualityScore?: number
  discountPercentage?: number
  categoryPath?: string[]
  departmentId?: string | number
  customerName?: string
  themeColor?: string
  apiKey?: string
  searchKeyword?: string
  dateRange?: [Dayjs, Dayjs]
  selectedFeatures?: string[]
  minValue?: number
  maxValue?: number
  timeRange?: [Dayjs, Dayjs]
  paymentMethod?: string
  notes?: string
  attachmentInfo?: any[]
}

const statusColorMap: Record<string, string> = {
  UNBILLED: 'orange',
  BILLED: 'green',
  ADJUSTED: 'blue',
}

const query = ref({

  productCode: '',
  status: undefined as string | undefined,
})

const activeTenantIdDisplay = computed(() => {
  const activeTenantId = resolveActiveTenantId()
  return activeTenantId != null ? `租户 ${activeTenantId}` : '-'
})

function resolveActiveTenantId(): number | undefined {
  const raw = getActiveTenantId()
  if (!raw) return undefined
  const parsed = Number(raw)
  return Number.isFinite(parsed) ? parsed : undefined
}

const tableData = ref<any[]>([])
const loading = ref(false)
const refreshing = ref(false)
const showSortTooltip = ref(true)
const zebraStripeEnabled = ref(true) // 斑马纹开关，默认开启
const cellCopyEnabled = ref(false) // 单元格复制开关，默认关闭
const tableSize = ref<'default' | 'small' | 'middle' | 'large'>('middle') // 表格密度，default 对应 undefined（组件默认值），middle 对应 'middle'，默认使用中等密度
const exporting = ref(false)
const exportingAsync = ref(false)

const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`,
})

const paginationConfig = computed(() => {
  const current = Number(pagination.value.current) || 1
  const pageSize = Number(pagination.value.pageSize) || 10
  return {
    ...pagination.value,
    current,
    pageSize,
    total: Number(pagination.value.total) || 0,
  }
})

const INITIAL_COLUMNS = [
  { title: 'ID', dataIndex: 'id', width: 80, sorter: true },
  { title: '记录所属租户ID', dataIndex: 'recordTenantId', width: 160 },
  { title: '用量日期', dataIndex: 'usageDate', width: 120, sorter: true },
  { title: '产品编码', dataIndex: 'productCode', width: 120 },
  { title: '产品名称', dataIndex: 'productName', width: 160 },
  { title: '用量', dataIndex: 'usageQty', width: 100, sorter: true },
  { title: '单位', dataIndex: 'unit', width: 80 },
  { title: '金额', dataIndex: 'amount', width: 100, sorter: true },
  { title: '币种', dataIndex: 'currency', width: 80 },
  { title: '是否计费', dataIndex: 'billable', width: 100 },
  { title: '状态', dataIndex: 'status', width: 120 },
  // 新增字段列（默认隐藏，可通过列设置显示）
  { title: '描述', dataIndex: 'description', width: 200 },
  { title: '优先级', dataIndex: 'priority', width: 100 },
  { title: '标签', dataIndex: 'tags', width: 150 },
  { title: '使用时间', dataIndex: 'usageTime', width: 100 },
  { title: '质量评分', dataIndex: 'qualityScore', width: 120 },
  { title: '折扣百分比', dataIndex: 'discountPercentage', width: 120 },
  { title: '分类路径', dataIndex: 'categoryPath', width: 200 },
  { title: '部门ID', dataIndex: 'departmentId', width: 100 },
  { title: '客户名称', dataIndex: 'customerName', width: 150 },
  { title: '主题颜色', dataIndex: 'themeColor', width: 100 },
  { title: 'API密钥', dataIndex: 'apiKey', width: 150 },
  { title: '搜索关键词', dataIndex: 'searchKeyword', width: 150 },
  { title: '开始日期', dataIndex: 'startDate', width: 120 },
  { title: '结束日期', dataIndex: 'endDate', width: 120 },
  { title: '选中功能', dataIndex: 'selectedFeatures', width: 150 },
  { title: '最小值', dataIndex: 'minValue', width: 100 },
  { title: '最大值', dataIndex: 'maxValue', width: 100 },
  { title: '开始时间', dataIndex: 'startTime', width: 100 },
  { title: '结束时间', dataIndex: 'endTime', width: 100 },
  { title: '支付方式', dataIndex: 'paymentMethod', width: 120 },
  { title: '备注', dataIndex: 'notes', width: 200 },
  { title: '附件信息', dataIndex: 'attachmentInfo', width: 150 },
  { title: '操作', dataIndex: 'action', width: 160, fixed: 'right' as const },
]

// 默认显示的列（基础字段 + 部分重要新字段）
const DEFAULT_VISIBLE_COLUMNS = [
  'id', 'recordTenantId', 'usageDate', 'productCode', 'productName',
  'usageQty', 'unit', 'amount', 'currency', 'billable', 'status',
  'priority', 'qualityScore', 'customerName', 'action'
]

const allColumns = ref([...INITIAL_COLUMNS])
const draggableColumns = ref([...INITIAL_COLUMNS])
const showColumnKeys = ref(DEFAULT_VISIBLE_COLUMNS.filter((key): key is string => typeof key === 'string'))

const columns = computed(() => {
  // 安全检查：确保 allColumns.value 和 showColumnKeys.value 存在
  if (!allColumns.value || !Array.isArray(allColumns.value) || !showColumnKeys.value || !Array.isArray(showColumnKeys.value)) {
    return []
  }
  // 过滤掉无效的列，并确保列在 showColumnKeys 中
  const filtered = allColumns.value.filter(
    (col) => col && col.dataIndex && typeof col.dataIndex === 'string' && showColumnKeys.value.includes(col.dataIndex) && (['id','recordTenantId','action'].includes(col.dataIndex) || tableData.value.some(record => canReadRecordField(record,col.dataIndex))),
  )
  // 确保返回的列都有有效的 dataIndex
  return filtered.filter((col) => col && col.dataIndex)
})

// 计算表格横向滚动宽度（所有可见列宽度总和，包含固定列）
const tableScrollX = computed(() => {
  // 安全检查：确保 columns.value 存在且为数组
  if (!columns.value || !Array.isArray(columns.value) || columns.value.length === 0) {
    return 1500 // 返回默认最小宽度
  }
  const totalWidth = columns.value.reduce((sum, col) => {
    if (!col) return sum
    return sum + (col.width || 100) // 如果没有设置宽度，默认 100
  }, 0)
  // 当显示所有列时，总宽度约为 4480px（11个基础列 + 20个新字段列 + 1个操作列）
  // 确保 scroll.x 大于等于所有列的总宽度，才能正确触发横向滚动
  // 添加 100px 缓冲，确保滚动条正常显示
  return totalWidth + 100
})

const tableLocale = computed(() => {
  if (showSortTooltip.value) {
    return {
      triggerDesc: '点击降序',
      triggerAsc: '点击升序',
      cancelSort: '取消排序',
    }
  }
  return undefined
})

const preferredPurpose = ref<'view' | 'edit'>('view')
const canViewRows = computed(() => presentation.visible('demo-usage-view'))
const canEditRows = computed(() => presentation.visible('demo-usage-update'))
const listPurpose = computed<'view' | 'edit'>(() => canEditRows.value && (!canViewRows.value || preferredPurpose.value === 'edit') ? 'edit' : 'view')
const pageReady = ref(false)
let listGeneration = 0
watch(() => [pageReady.value, presentation.loading.value, canViewRows.value, canEditRows.value, listPurpose.value] as const, () => {
  ++listGeneration
  loading.value = false
  tableData.value = []
  pagination.value.total = 0
  pagination.value.current = 1
  if (pageReady.value && !presentation.loading.value) void loadData()
})
async function loadData() {
  const generation = ++listGeneration
  if (presentation.loading.value || (!canViewRows.value && !canEditRows.value)) { loading.value = false; return }
  const activeTenantId = isPlatformRuntime.value ? undefined : resolveActiveTenantId()
  if (!activeTenantId && !isPlatformRuntime.value) {
    message.error('请先确定当前活动租户')
    tableData.value = []
    pagination.value.total = 0
    return
  }
  loading.value = true
  try {
    const params = {
      purpose: listPurpose.value,
      productCode: query.value.productCode.trim(),
      status: query.value.status,
      current: pagination.value.current,
      pageSize: pagination.value.pageSize,
    }
    const res = await demoExportUsageList(params)
    if (generation !== listGeneration) return
    tableData.value = res.records || []
    pagination.value.total = Number(res.total) || 0
  } catch (error: any) {
    if (generation !== listGeneration) return
    message.error('加载测试数据失败: ' + (error?.message || '未知错误'))
  } finally {
    if (generation === listGeneration) loading.value = false
  }
}

function handleSearch() {
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 800)

function handleReset() {
  query.value.productCode = ''
  query.value.status = undefined
  pagination.value.current = 1
  loadData()
}

const throttledReset = useThrottle(handleReset, 800)

async function handleRefresh() {
  refreshing.value = true
  loading.value = true
  await loadData().catch(() => { })
  setTimeout(() => {
    refreshing.value = false
  }, 800)
  loading.value = false
}

const throttledRefresh = useThrottle(handleRefresh, 1000)

function handlePageChange(page: number) {
  pagination.value.current = page || 1
  loadData()
}

function handlePageSizeChange(_current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}

const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit' | 'view'>('create')
const formFieldAccess = ref<{ readable: string[]; writable: string[] }>({ readable: [], writable: [] })
const drawerWriteSession = ref<NativeDemoWriteSession>({})
const drawerSaving = ref(false)
const checkingResult = ref(false)
const drawerConfirmedResult = ref('')
const pendingRecoveryError = ref('')
const editFormBaseline = ref<Record<string, unknown>>({})
// Only memory holds the draft. Result recovery keeps its separate actor/scope-bound command ID.
const parkedWriteDraft = ref<{
  mode: 'create' | 'edit'; form: DemoUsageFormState; preview: RuntimeStamp; commandId: string
  fieldAccess: { readable: string[]; writable: string[] }; optionalFields: string[]; baseline: Record<string, unknown>
} | null>(null)
let drawerReadGeneration = 0
let drawerContextGeneration = 0
const groupedFields: Record<string, string[]> = { minValue: ['minValue','maxValue'], dateRange: ['startDate','endDate'], timeRange: ['startTime','endTime'] }
const createRequiredFields = new Set(['usageDate','productCode','productName','planTier','unit','usageQty','unitPrice','amount','currency','billable','status'])
// This is a content selection, not a projection of create authority. The server checks each submitted field.
const createOptionalFieldOptions = [
  { value: 'region', label: '区域' }, { value: 'taxRate', label: '税率' },
  { value: 'description', label: '描述信息' }, { value: 'priority', label: '优先级' },
  { value: 'tags', label: '标签' }, { value: 'usageTime', label: '使用时间' },
  { value: 'qualityScore', label: '质量评分' }, { value: 'discountPercentage', label: '折扣百分比' },
  { value: 'categoryPath', label: '分类路径' }, { value: 'departmentId', label: '部门' },
  { value: 'customerName', label: '客户名称' }, { value: 'themeColor', label: '主题颜色' },
  { value: 'apiKey', label: 'API密钥' }, { value: 'searchKeyword', label: '搜索关键词' },
  { value: 'dateRange', label: '日期范围' }, { value: 'selectedFeatures', label: '选中功能' },
  { value: 'minValue', label: '数值范围' }, { value: 'timeRange', label: '时间范围' },
  { value: 'paymentMethod', label: '支付方式' }, { value: 'notes', label: '备注' },
  { value: 'attachmentInfo', label: '附件' },
]
const createOptionalFields = ref<string[]>([])
const createSubmittedFields = computed(() => new Set([
  ...createRequiredFields,
  ...createOptionalFields.value.flatMap(field => groupedFields[field] || [field]),
]))
function canReadRecordField(record: any, field: unknown) { if (typeof field !== 'string') return false; return ['id','revision','recordTenantId','action'].includes(field) || !!record.fieldAccess?.readable?.includes(field) }
function canReadFormField(field: string) { return (groupedFields[field] || [field]).every(key => drawerMode.value === 'create' ? createSubmittedFields.value.has(key) : formFieldAccess.value.readable.includes(key)) }
function canWriteFormField(field: string) { return !drawerSaving.value && !drawerConfirmedResult.value && (drawerMode.value === 'create' ? canReadFormField(field) : drawerMode.value === 'edit' && (groupedFields[field] || [field]).every(key => formFieldAccess.value.writable.includes(key))) }
const formState = ref<DemoUsageFormState>({
  recordTenantId: null,
  usageDate: undefined,
  productCode: '',
  productName: '',
  planTier: 'standard',
  region: '',
  usageQty: undefined,
  unit: '',
  unitPrice: undefined,
  amount: undefined,
  currency: 'CNY',
  taxRate: undefined,
  billable: true,
  status: 'UNBILLED',
  description: '',
  priority: 'MEDIUM',
  tags: [],
  usageTime: undefined,
  qualityScore: 0,
  discountPercentage: 0,
  categoryPath: [],
  departmentId: undefined,
  customerName: '',
  themeColor: '#1890ff',
  apiKey: '',
  searchKeyword: '',
  dateRange: undefined,
  selectedFeatures: [],
  minValue: undefined,
  maxValue: undefined,
  timeRange: undefined,
  paymentMethod: 'ALIPAY',
  notes: '',
  attachmentInfo: [],
})

// Cascader 选项数据
const cascaderOptions = [
  {
    value: 'cloud',
    label: '云服务',
    children: [
      {
        value: 'storage',
        label: '存储',
        children: [
          { value: 'oss', label: '对象存储' },
          { value: 'nas', label: '文件存储' },
        ],
      },
      {
        value: 'compute',
        label: '计算',
        children: [
          { value: 'ecs', label: '云服务器' },
          { value: 'container', label: '容器服务' },
        ],
      },
    ],
  },
  {
    value: 'network',
    label: '网络',
    children: [
      { value: 'cdn', label: 'CDN' },
      { value: 'vpc', label: 'VPC' },
    ],
  },
]

// 部门树形数据
const departmentTreeData = [
  {
    title: '技术部',
    value: 1,
    children: [
      { title: '前端组', value: 11 },
      { title: '后端组', value: 12 },
      { title: '测试组', value: 13 },
    ],
  },
  {
    title: '产品部',
    value: 2,
    children: [
      { title: '产品组', value: 21 },
      { title: '设计组', value: 22 },
    ],
  },
  {
    title: '运营部',
    value: 3,
  },
]

// 客户自动完成选项
const customerOptions = ref([
  { value: '阿里巴巴' },
  { value: '腾讯' },
  { value: '百度' },
  { value: '字节跳动' },
  { value: '美团' },
])

// 文件上传处理
function beforeUpload(file: any) {
  const isLt10M = file.size / 1024 / 1024 < 10
  if (!isLt10M) {
    message.error('文件大小不能超过 10MB!')
    return false
  }
  return false // 阻止自动上传，手动处理
}

function handleRemoveFile(file: any) {
  const index = formState.value.attachmentInfo?.findIndex((item: any) => item.uid === file.uid)
  if (index !== undefined && index > -1) {
    formState.value.attachmentInfo?.splice(index, 1)
  }
}

function handleSearchKeyword(value: string) {
  console.log('搜索关键词:', value)
}

// 优先级颜色和文本映射
function getPriorityColor(priority?: string): string {
  const colorMap: Record<string, string> = {
    LOW: 'default',
    MEDIUM: 'blue',
    HIGH: 'orange',
    URGENT: 'red',
  }
  return colorMap[priority || 'MEDIUM'] || 'default'
}

function getPriorityText(priority?: string): string {
  const textMap: Record<string, string> = {
    LOW: '低',
    MEDIUM: '中',
    HIGH: '高',
    URGENT: '紧急',
  }
  return textMap[priority || 'MEDIUM'] || priority || '中'
}

// 支付方式颜色和文本映射
function getPaymentMethodColor(method?: string): string {
  const colorMap: Record<string, string> = {
    ALIPAY: 'blue',
    WECHAT: 'green',
    CREDIT_CARD: 'purple',
    BANK_TRANSFER: 'orange',
  }
  return colorMap[method || 'ALIPAY'] || 'default'
}

function getPaymentMethodText(method?: string): string {
  const textMap: Record<string, string> = {
    ALIPAY: '支付宝',
    WECHAT: '微信支付',
    CREDIT_CARD: '信用卡',
    BANK_TRANSFER: '银行转账',
  }
  return textMap[method || 'ALIPAY'] || method || '支付宝'
}

const generateDrawerVisible = ref(false)


function openCreateDrawer() {
  if (!startDrawerIntent()) return
  const activeTenantId = isPlatformRuntime.value ? undefined : resolveActiveTenantId()
  if (!activeTenantId && !isPlatformRuntime.value) {
    message.error('请先确定当前活动租户')
    return
  }
  drawerPreview.value = nativeDemoContext()
  drawerCommandId.value = crypto.randomUUID()
  drawerMode.value = 'create'
  createOptionalFields.value = []
  formState.value = {
    recordTenantId: activeTenantId ?? null,
    usageDate: dayjs(),
    productCode: '',
    productName: '',
    planTier: 'standard',
    region: '',
    usageQty: undefined,
    unit: '',
    unitPrice: undefined,
    amount: undefined,
    currency: 'CNY',
    taxRate: undefined,
    billable: true,
    status: 'UNBILLED',
    description: '',
    priority: 'MEDIUM',
    tags: [],
    usageTime: undefined,
    qualityScore: 0,
    discountPercentage: 0,
    categoryPath: [],
    departmentId: undefined,
    customerName: '',
    themeColor: '#1890ff',
    apiKey: '',
    searchKeyword: '',
    dateRange: undefined,
    selectedFeatures: [],
    minValue: undefined,
    maxValue: undefined,
    timeRange: undefined,
    paymentMethod: 'ALIPAY',
    notes: '',
    attachmentInfo: [],
  }
  drawerVisible.value = true
}

async function openEditDrawer(record: any) {
  if (!startDrawerIntent()) return
  const read = ++drawerReadGeneration, context = nativeDemoContext()
  try { record = await getDemoExportUsageForEdit(record.id) }
  catch (error: any) { if (currentDrawerRead(read, context)) message.error(error?.message || '读取编辑对象失败'); return }
  if (!currentDrawerRead(read, context)) return
  drawerPreview.value = record.preview
  drawerCommandId.value = crypto.randomUUID()
  drawerMode.value = 'edit'
  formFieldAccess.value = record.fieldAccess || { readable: [], writable: [] }
  formState.value = {
    id: record.id,
    revision: record.revision,
    metadata: record.metadata,
    recordTenantId: record.recordTenantId ?? (isPlatformRuntime.value ? null : resolveActiveTenantId() ?? null),
    usageDate: record.usageDate ? dayjs(record.usageDate) : undefined,
    productCode: record.productCode || '',
    productName: record.productName || '',
    planTier: record.planTier || 'standard',
    region: record.region || '',
    usageQty: record.usageQty,
    unit: record.unit || '',
    unitPrice: record.unitPrice,
    amount: record.amount,
    currency: record.currency || 'CNY',
    taxRate: record.taxRate,
    billable: record.billable ?? true,
    status: record.status || 'UNBILLED',
    description: record.description || '',
    priority: record.priority || 'MEDIUM',
    tags: Array.isArray(record.tags) ? record.tags : (record.tags ? JSON.parse(record.tags) : []),
    usageTime: record.usageTime ? dayjs(record.usageTime, 'HH:mm:ss') : undefined,
    qualityScore: record.qualityScore ?? 0,
    discountPercentage: record.discountPercentage ?? 0,
    categoryPath: parseCategoryPath(record.categoryPath),
    departmentId: record.departmentId,
    customerName: record.customerName || '',
    themeColor: record.themeColor || '#1890ff',
    apiKey: record.apiKey || '',
    searchKeyword: record.searchKeyword || '',
    dateRange: record.startDate && record.endDate ? [dayjs(record.startDate), dayjs(record.endDate)] : undefined,
    selectedFeatures: record.selectedFeatures ? (Array.isArray(record.selectedFeatures) ? record.selectedFeatures : JSON.parse(record.selectedFeatures)) : [],
    minValue: record.minValue,
    maxValue: record.maxValue,
    timeRange: record.startTime && record.endTime ? [dayjs(record.startTime, 'HH:mm:ss'), dayjs(record.endTime, 'HH:mm:ss')] : undefined,
    paymentMethod: record.paymentMethod || 'ALIPAY',
    notes: record.notes || '',
    attachmentInfo: record.attachmentInfo ? (Array.isArray(record.attachmentInfo) ? record.attachmentInfo : JSON.parse(record.attachmentInfo)) : [],
  }
  editFormBaseline.value = JSON.parse(JSON.stringify(formState.value))
  drawerVisible.value = true
}

async function handleView(record: any) {
  if (drawerSaving.value) return
  const read = ++drawerReadGeneration, context = nativeDemoContext()
  try { record = await getDemoExportUsage(record.id) }
  catch (error: any) { if (currentDrawerRead(read, context)) message.error(error?.message || '读取对象失败'); return }
  if (!currentDrawerRead(read, context)) return
  parkWriteDraft()
  drawerPreview.value = record.preview
  drawerCommandId.value = null
  drawerMode.value = 'view'
  formFieldAccess.value = record.fieldAccess || { readable: [], writable: [] }
  formState.value = {
    id: record.id,
    revision: record.revision,
    metadata: record.metadata,
    recordTenantId: record.recordTenantId ?? (isPlatformRuntime.value ? null : resolveActiveTenantId() ?? null),
    usageDate: record.usageDate ? dayjs(record.usageDate) : undefined,
    productCode: record.productCode || '',
    productName: record.productName || '',
    planTier: record.planTier || 'standard',
    region: record.region || '',
    usageQty: record.usageQty,
    unit: record.unit || '',
    unitPrice: record.unitPrice,
    amount: record.amount,
    currency: record.currency || 'CNY',
    taxRate: record.taxRate,
    billable: record.billable ?? true,
    status: record.status || 'UNBILLED',
    description: record.description || '',
    priority: record.priority || 'MEDIUM',
    tags: Array.isArray(record.tags) ? record.tags : (record.tags ? JSON.parse(record.tags) : []),
    usageTime: record.usageTime ? dayjs(record.usageTime, 'HH:mm:ss') : undefined,
    qualityScore: record.qualityScore ?? 0,
    discountPercentage: record.discountPercentage ?? 0,
    categoryPath: parseCategoryPath(record.categoryPath),
    departmentId: record.departmentId,
    customerName: record.customerName || '',
    themeColor: record.themeColor || '#1890ff',
    apiKey: record.apiKey || '',
    searchKeyword: record.searchKeyword || '',
    dateRange: record.startDate && record.endDate ? [dayjs(record.startDate), dayjs(record.endDate)] : undefined,
    selectedFeatures: record.selectedFeatures ? (Array.isArray(record.selectedFeatures) ? record.selectedFeatures : JSON.parse(record.selectedFeatures)) : [],
    minValue: record.minValue,
    maxValue: record.maxValue,
    timeRange: record.startTime && record.endTime ? [dayjs(record.startTime, 'HH:mm:ss'), dayjs(record.endTime, 'HH:mm:ss')] : undefined,
    paymentMethod: record.paymentMethod || 'ALIPAY',
    notes: record.notes || '',
    attachmentInfo: record.attachmentInfo ? (Array.isArray(record.attachmentInfo) ? record.attachmentInfo : JSON.parse(record.attachmentInfo)) : [],
  }
  drawerVisible.value = true
}

const throttledView = useThrottle(handleView, 500)

function currentDrawerRead(read: number, context: RuntimeStamp) {
  if (read !== drawerReadGeneration) return false
  try { nativeDemoContextUnchanged(context); return true } catch { return false }
}
function parkWriteDraft() {
  if (drawerMode.value === 'view' || !drawerPreview.value || !drawerCommandId.value || parkedWriteDraft.value
    || !drawerVisible.value && !nativeDemoWriteUnresolved(drawerWriteSession.value)) return
  parkedWriteDraft.value = { mode: drawerMode.value, form: formState.value, preview: drawerPreview.value,
    commandId: drawerCommandId.value, fieldAccess: formFieldAccess.value, optionalFields: createOptionalFields.value,
    baseline: editFormBaseline.value }
}
function resumeWriteDraft() {
  const draft = parkedWriteDraft.value
  if (drawerSaving.value || !draft) return
  try { nativeDemoContextUnchanged(draft.preview) }
  catch { message.warning('身份、作用域或授权已变化，请重新读取对象'); return }
  ++drawerReadGeneration
  drawerMode.value = draft.mode; formState.value = draft.form; drawerPreview.value = draft.preview
  drawerCommandId.value = draft.commandId; formFieldAccess.value = draft.fieldAccess
  createOptionalFields.value = draft.optionalFields; editFormBaseline.value = draft.baseline
  parkedWriteDraft.value = null; drawerVisible.value = true
}
function startDrawerIntent() {
  try { restoreNativeDemoPending(drawerWriteSession.value); pendingRecoveryError.value = '' }
  catch { pendingRecoveryError.value = '无法读取待确认命令，暂不能保存'; message.error(pendingRecoveryError.value); return false }
  if (drawerSaving.value || nativeDemoWriteUnresolved(drawerWriteSession.value)) {
    message.warning('原保存仍在处理或结果未确认，请先确认原提交；不能另建命令重复保存')
    return false
  }
  if (parkedWriteDraft.value) { message.warning('请先返回保存草稿，确认或关闭原草稿后再新建或编辑'); return false }
  ++drawerReadGeneration
  drawerWriteSession.value = {}; drawerConfirmedResult.value = ''
  return true
}

function handleDrawerClose() {
  if (drawerSaving.value) return
  ++drawerReadGeneration
  if (drawerMode.value !== 'view') {
    if (nativeDemoWriteUnresolved(drawerWriteSession.value)) parkWriteDraft()
    else { parkedWriteDraft.value = null; drawerCommandId.value = null }
  }
  drawerVisible.value = false
}

async function handleCheckOriginalResult() {
  if (drawerSaving.value || checkingResult.value) return
  const contextGeneration = drawerContextGeneration, session = drawerWriteSession.value
  checkingResult.value = true
  try {
    restoreNativeDemoPending(session); pendingRecoveryError.value = ''
    const result = await checkNativeDemoWriteResult(session)
    if (contextGeneration !== drawerContextGeneration || session !== drawerWriteSession.value) return
    if (result.status === 'APPLIED') {
      drawerConfirmedResult.value = `原提交已确认成功，记录 ${result.mutation!.affectedIds.join('、')}`
      message.success(drawerConfirmedResult.value)
      loadData()
    } else if (result.status === 'NOT_APPLIED_FINAL') {
      message.info('原保存已确认未执行；可核对草稿后手动保存')
    } else message.warning('原保存结果仍未确定，请稍后再次检查；不会重新提交')
    // Multiple persisted markers are handled separately; no marker is silently discarded.
    restoreNativeDemoPending(drawerWriteSession.value)
  } catch (error: any) {
    if (contextGeneration !== drawerContextGeneration || session !== drawerWriteSession.value) return
    if (error?.response?.status === 403) {
      pendingRecoveryError.value = '当前权限无法确认原保存结果，待确认记录已保留。'
    } else {
      pendingRecoveryError.value = '原保存结果仍未确认: ' + (error?.message || '请稍后检查')
      message.error(pendingRecoveryError.value)
    }
  } finally { if (contextGeneration === drawerContextGeneration) checkingResult.value = false }
}

function restorePendingResult() {
  try {
    if (restoreNativeDemoPending(drawerWriteSession.value)) void handleCheckOriginalResult()
  } catch { pendingRecoveryError.value = '无法读取待确认命令，暂不能保存' }
}

async function handleSubmit() {
  if (drawerMode.value === 'view' || drawerSaving.value || drawerConfirmedResult.value || nativeDemoWriteUnresolved(drawerWriteSession.value)) return
  const activeTenantId = isPlatformRuntime.value ? null : resolveActiveTenantId()
  if (!isPlatformRuntime.value && !activeTenantId) {
    message.error('请先确定当前活动租户')
    return
  }
  if (!drawerPreview.value || !drawerCommandId.value) throw new Error('请先读取受控对象')
  nativeDemoContextUnchanged(drawerPreview.value)
  const payload: any = {
    metadata: formState.value.metadata ?? null,
    usageDate: formState.value.usageDate ? formState.value.usageDate.format('YYYY-MM-DD') : null,
    productCode: formState.value.productCode,
    productName: formState.value.productName,
    planTier: formState.value.planTier,
    region: formState.value.region,
    usageQty: formState.value.usageQty,
    unit: formState.value.unit,
    unitPrice: formState.value.unitPrice,
    amount: formState.value.amount,
    currency: formState.value.currency,
    taxRate: formState.value.taxRate,
    billable: formState.value.billable,
    status: formState.value.status,
    // 新增字段
    description: formState.value.description,
    priority: formState.value.priority,
    tags: formState.value.tags ?? null,
    usageTime: formState.value.usageTime ? formState.value.usageTime.format('HH:mm:ss') : null,
    qualityScore: formState.value.qualityScore,
    discountPercentage: formState.value.discountPercentage,
    categoryPath: formState.value.categoryPath ? JSON.stringify(formState.value.categoryPath) : null,
    departmentId: formState.value.departmentId == null ? null : String(formState.value.departmentId),
    customerName: formState.value.customerName,
    themeColor: formState.value.themeColor,
    apiKey: formState.value.apiKey,
    searchKeyword: formState.value.searchKeyword,
    startDate: formState.value.dateRange?.[0] ? formState.value.dateRange[0].format('YYYY-MM-DD') : null,
    endDate: formState.value.dateRange?.[1] ? formState.value.dateRange[1].format('YYYY-MM-DD') : null,
    selectedFeatures: formState.value.selectedFeatures ?? null,
    minValue: formState.value.minValue,
    maxValue: formState.value.maxValue,
    startTime: formState.value.timeRange?.[0] ? formState.value.timeRange[0].format('HH:mm:ss') : null,
    endTime: formState.value.timeRange?.[1] ? formState.value.timeRange[1].format('HH:mm:ss') : null,
    paymentMethod: formState.value.paymentMethod,
    notes: formState.value.notes,
    attachmentInfo: formState.value.attachmentInfo ?? null,
  }
  for (const key of Object.keys(payload)) {
    const formKey = ['startDate','endDate'].includes(key) ? 'dateRange' : ['startTime','endTime'].includes(key) ? 'timeRange' : key
    const untouched = JSON.stringify((formState.value as unknown as Record<string, unknown>)[formKey]) === JSON.stringify(editFormBaseline.value[formKey])
    if (drawerMode.value === 'create' && !createSubmittedFields.value.has(key)) delete payload[key]
    else if (drawerMode.value === 'edit' && (untouched || !formFieldAccess.value.readable.includes(key) || !formFieldAccess.value.writable.includes(key))) delete payload[key]
    else if (payload[key] === undefined) payload[key] = null
  }
  if (drawerMode.value === 'edit' && Object.keys(payload).length === 0) {
    message.info('没有可保存的更改')
    return
  }
  drawerSaving.value = true
  ++drawerReadGeneration
  const contextGeneration = drawerContextGeneration
  try {
    if (drawerMode.value === 'create') {
      await createDemoExportUsage({ commandId: drawerCommandId.value, definition: payload as DemoUsageDefinition }, drawerPreview.value, drawerWriteSession.value)
      if (contextGeneration !== drawerContextGeneration) return
      message.success('创建测试数据成功')
    } else if (drawerMode.value === 'edit' && formState.value.id != null) {
      await updateDemoExportUsage(formState.value.id, { commandId: drawerCommandId.value, expectedRevision: formState.value.revision!, definition: payload as DemoUsageDefinition }, drawerPreview.value, drawerWriteSession.value)
      if (contextGeneration !== drawerContextGeneration) return
      message.success('更新测试数据成功')
    }
    drawerVisible.value = false
    loadData()
  } catch (error: any) {
    if (contextGeneration !== drawerContextGeneration) return
    message.error('保存测试数据失败: ' + (error?.message || '未知错误'))
  } finally { if (contextGeneration === drawerContextGeneration) drawerSaving.value = false }
}

function handleDelete(record: any) {
  const deleteCommandId = crypto.randomUUID()
  nativeDemoContextUnchanged(record.preview)
  Modal.confirm({
    title: '确认删除',
    content: `确定要删除记录 ${record.id} 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      return deleteDemoExportUsage(record, deleteCommandId)
        .then(() => {
          message.success('删除成功')
          loadData()
        })
        .catch((error: any) => {
          message.error('删除失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    },
  })
}

function freshGeneration() {
  return newGenerationSubmission({firstDate:dayjs().format('YYYY-MM-DD'),days:7,rowsPerDay:1000,productCode:'native_demo'},dayjs().add(15,'minute').toISOString())
}
function openGenerateDrawer() {
  try {
    const current=nativeDemoContext(), old=generationSubmission.value
    if(!old||old.owner.subjectId!==current.subjectId||old.owner.scopeType!==current.scopeType||old.owner.scopeId!==current.scopeId)generationSubmission.value=restoreGenerationSubmission()??freshGeneration()
    generationReceipt.value=generationSubmission.value?.receipt??null
    generateDrawerVisible.value=true
  } catch(error:any){message.error(error?.message||'无法恢复原生成计划，请核对原命令')}
}
function startNewGeneration() {
  try {if(generationSubmission.value)discardGenerationSubmission(generationSubmission.value);generationSubmission.value=freshGeneration();generationReceipt.value=null;generationRetryDraft.value=null;generationRetryUncertain.value=false}
  catch(error:any){message.error(error?.message||'原计划尚未关闭，不能新建另一份计划')}
}
function onGenerationSubmitted(receipt:GenerationReceipt){try{nativeDemoContextUnchanged(receipt.preview);generationReceipt.value=receipt;generationRetryDraft.value=null;generationRetryUncertain.value=false}catch(error:any){message.error(error?.message||'原生成回执上下文已失效')}}
function handleGenerateDrawerClose() { generateDrawerVisible.value=false }

async function retryGeneration() {
  const receipt = generationReceipt.value
  if (!receipt || generationRetrying.value || generationRetryUncertain.value) return
  if (!generationRetryDraft.value) generationRetryDraft.value = {commandId:crypto.randomUUID(),receipt:{...receipt},phase:'ready'}
  const draft = generationRetryDraft.value
  generationRetrying.value = true
  try { await submitGenerationRetry(draft); await refreshGeneration() }
  catch (error: any) {
    generationRetryUncertain.value = draft.phase === 'unknown'
    message.error(draft.phase === 'rejected' ? '恢复已被拒绝；请刷新状态、核对原因后再手动确认' : draft.phase === 'verification' ? '请完成二次验证后再次点击恢复原任务；原任务和修订草稿已保留' : error?.message || '恢复未确认，请只读刷新原任务状态')
  } finally { generationRetrying.value = false }
}

async function refreshGeneration() {
  const previous = generationReceipt.value
  if (!previous || generationRefreshing.value) return
  generationRefreshing.value = true
  try {
    const current = await getDemoUsageGenerationStatus(previous)
    if (generationReceipt.value !== previous) return
    generationReceipt.value = current
    if (generationRetryDraft.value?.phase === 'rejected') {
      generationRetryDraft.value = null; generationRetryUncertain.value = false
      message.info('已重新读取原任务，请核对当前状态后手动确认；未重发恢复请求')
    } else if (generationRetryDraft.value?.phase === 'verification' && (current.revision !== generationRetryDraft.value.receipt.revision || current.dispatchRevision !== generationRetryDraft.value.receipt.dispatchRevision)) {
      generationRetryDraft.value = null
      message.warning('任务修订已变化，原恢复草稿已失效，请重新核对后手动确认')
    }
    if (current.status === 'PUBLISHED') await loadData()
  } catch (error: any) { message.error(error?.message || '读取生成状态失败，原恢复状态已保留') }
  finally { generationRefreshing.value = false }
}

// 格式化分类路径显示
function formatCategoryPath(categoryPath: any): string {
  if (!categoryPath) {
    return '-'
  }
  if (Array.isArray(categoryPath)) {
    return categoryPath.join(' / ')
  }
  if (typeof categoryPath === 'string') {
    // 检查是否是 JSON 格式
    if (categoryPath.startsWith('[') || categoryPath.startsWith('{')) {
      try {
        const parsed = JSON.parse(categoryPath)
        return Array.isArray(parsed) ? parsed.join(' / ') : String(parsed)
      } catch {
        // JSON 解析失败，返回原字符串
        return categoryPath
      }
    }
    // 普通字符串，直接返回
    return categoryPath
  }
  return '-'
}

// 解析分类路径为数组（用于表单）
function parseCategoryPath(categoryPath: any): string[] {
  if (!categoryPath) {
    return []
  }
  if (Array.isArray(categoryPath)) {
    return categoryPath
  }
  if (typeof categoryPath === 'string') {
    // 检查是否是 JSON 格式
    if (categoryPath.startsWith('[') || categoryPath.startsWith('{')) {
      try {
        const parsed = JSON.parse(categoryPath)
        return Array.isArray(parsed) ? parsed : []
      } catch {
        // JSON 解析失败，尝试按 '/' 分割
        return categoryPath.includes('/') ? categoryPath.split('/') : []
      }
    }
    // 普通字符串，按 '/' 分割
    return categoryPath.includes('/') ? categoryPath.split('/') : [categoryPath]
  }
  return []
}

async function handleClearDemo() {
  const targets = [...tableData.value]
  if (targets.length < 1 || targets.length > 64) { message.warning('请将当前页限制为 1–64 条明确记录'); return }
  const commandId = crypto.randomUUID()
  for (const target of targets) nativeDemoContextUnchanged(target.preview)
  Modal.confirm({ title: '删除当前页明确对象', content: `将逐项核验并删除当前页 ${targets.length} 条记录（${targets.map(row => row.id).join(', ')}），不影响其它记录。`, okText: '确认删除', okButtonProps: { danger: true }, cancelText: '取消', onOk: async () => {
    await clearDemoExportUsage(targets, commandId)
    message.success('明确对象已删除')
    await loadData()
  } })
}

function onCheckAllChange(e: any) {
  // 安全检查：确保 allColumns 存在且为数组
  if (!allColumns.value || !Array.isArray(allColumns.value)) {
    return
  }
  // 设置同步标志，防止触发 watch 监听器
  isSyncingColumns.value = true
  try {
    if (e.target.checked) {
      // 使用 allColumns.value 而不是 INITIAL_COLUMNS，确保与当前列状态一致
      // 过滤掉无效的列（null、undefined 或没有 dataIndex）
      showColumnKeys.value = allColumns.value
        .filter((col) => col && col.dataIndex && typeof col.dataIndex === 'string')
        .map((col) => col.dataIndex as string)
    } else {
      showColumnKeys.value = []
    }
  } finally {
    // 使用 nextTick 确保所有更新完成后再重置标志
    nextTick(() => {
      isSyncingColumns.value = false
    })
  }
}

function onCheckboxChange(dataIndex: string, checked: boolean) {
  // 安全检查：确保 dataIndex 存在，且 showColumnKeys 和 allColumns 都已初始化
  if (!dataIndex || !showColumnKeys.value || !Array.isArray(showColumnKeys.value)) {
    return
  }
  if (!allColumns.value || !Array.isArray(allColumns.value)) {
    return
  }

  // 确保 dataIndex 在 allColumns 中存在
  const columnExists = allColumns.value.some((col) => col?.dataIndex === dataIndex)
  if (!columnExists) {
    console.warn(`列 ${dataIndex} 不存在于 allColumns 中`)
    return
  }

  // 使用 nextTick 确保响应式更新顺序正确
  nextTick(() => {
    if (checked) {
      if (!showColumnKeys.value.includes(dataIndex)) {
        showColumnKeys.value.push(dataIndex)
      }
    } else {
      showColumnKeys.value = showColumnKeys.value.filter((key) => key !== dataIndex)
    }
  })
}

function resetColumnOrder() {
  try {
    // 设置同步标志，防止触发 watch 监听器
    isSyncingColumns.value = true
    try {
      allColumns.value = [...INITIAL_COLUMNS]
      draggableColumns.value = [...INITIAL_COLUMNS]
      showColumnKeys.value = [...DEFAULT_VISIBLE_COLUMNS.filter((key): key is string => typeof key === 'string')]
    } finally {
      // 使用 nextTick 确保所有更新完成后再重置标志
      nextTick(() => {
        isSyncingColumns.value = false
      })
    }
  } catch (error) {
    console.error('重置列顺序失败:', error)
    message.error('重置列顺序失败')
    isSyncingColumns.value = false
  }
}

function onDragEnd(event: any) {
  // 拖拽结束后，同步 draggableColumns 到 allColumns
  // 设置同步标志，防止触发 watch 监听器
  isSyncingColumns.value = true
  try {
    // 直接更新 allColumns，这会触发 watch(allColumns)，但由于 isSyncingColumns 标志，不会形成循环
    const newAllColumns = draggableColumns.value.filter((col) => col && typeof col.dataIndex === 'string')

    // 使用深度比较，避免不必要的更新
    const currentKeys = allColumns.value.map((col) => col?.dataIndex).join(',')
    const newKeys = newAllColumns.map((col) => col?.dataIndex).join(',')

    if (currentKeys !== newKeys) {
      allColumns.value = newAllColumns
      // showColumnKeys 只保留 allColumns 里存在的 dataIndex
      showColumnKeys.value = showColumnKeys.value.filter((key) =>
        allColumns.value.some((col) => col.dataIndex === key),
      )
    }
  } finally {
    // 使用 nextTick 确保所有更新完成后再重置标志
    nextTick(() => {
      isSyncingColumns.value = false
    })
  }
}

// 防止循环更新的标志
const isSyncingColumns = ref(false)

// 监听 allColumns 变化，同步到 draggableColumns（仅在非拖拽场景下）
// 注意：拖拽时 VueDraggable 会直接更新 draggableColumns，不需要通过 watch 同步
watch(
  allColumns,
  (val) => {
    if (isSyncingColumns.value) return
    isSyncingColumns.value = true
    try {
      // 只在 allColumns 变化时同步到 draggableColumns，避免拖拽时的循环更新
      const newDraggableColumns = val.filter((col) => col && typeof col.dataIndex === 'string')
      // 使用深度比较，避免不必要的更新
      const currentKeys = draggableColumns.value.map((col) => col?.dataIndex).join(',')
      const newKeys = newDraggableColumns.map((col) => col?.dataIndex).join(',')
      if (currentKeys !== newKeys) {
        draggableColumns.value = newDraggableColumns
      }
    } finally {
      // 使用 nextTick 确保更新完成后再重置标志
      nextTick(() => {
        isSyncingColumns.value = false
      })
    }
  },
  { deep: true },
)

// 移除 draggableColumns 的 watch 监听器
// 原因：VueDraggable 的 v-model 会直接更新 draggableColumns
// 拖拽时通过 onDragEnd 手动同步到 allColumns，避免循环更新

const tableContentRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)

function updateTableBodyHeight() {
  nextTick(() => {
    // 添加更严格的 null 检查，防止组件卸载后访问
    if (!tableContentRef.value || !paginationRef.value) {
      return
    }
    try {
      const tableHeader = tableContentRef.value.querySelector('.ant-table-header') as HTMLElement
      const containerHeight = tableContentRef.value.clientHeight
      const paginationHeight = paginationRef.value.clientHeight
      const tableHeaderHeight = tableHeader ? tableHeader.clientHeight : 55
      const bodyHeight = containerHeight - paginationHeight - tableHeaderHeight
      tableBodyHeight.value = Math.max(bodyHeight, 200)
    } catch (error) {
      // 静默处理错误，避免在组件卸载时抛出异常
      console.warn('updateTableBodyHeight error:', error)
    }
  })
}


// 存储滚动检测的定时器和观察器
let scrollCheckTimer: number | null = null
let resizeHandler: (() => void) | null = null
let mutationObserver: MutationObserver | null = null

/**
 * 检测并更新复制按钮的显示状态
 * 核心逻辑：检测单元格是否被固定列遮盖，如果被遮盖则隐藏复制按钮
 */
function updateCopyIconVisibility() {
  if (!cellCopyEnabled.value || !tableContentRef.value) {
    return
  }

  nextTick(() => {
    // 为所有普通列的复制按钮添加/移除隐藏类
    const cells = tableContentRef.value?.querySelectorAll('.ant-table-tbody > tr > td:not(.ant-table-cell-fix-right)') || []
    const fixedRightColumn = tableContentRef.value?.querySelector('.ant-table-fixed-right') as HTMLElement

    if (!fixedRightColumn) {
      // 如果没有固定列，显示所有复制按钮
      cells.forEach((cell) => {
        const copyIcon = cell.querySelector('.cell-copy-icon') as HTMLElement
        if (copyIcon) {
          copyIcon.classList.remove('cell-copy-icon-hidden')
        }
      })
      return
    }

    const fixedColumnRect = fixedRightColumn.getBoundingClientRect()
    const fixedColumnLeft = fixedColumnRect.left

    // 优化：只检测可见的单元格
    const visibleCells = Array.from(cells).filter(cell => {
      const rect = cell.getBoundingClientRect()
      return rect.width > 0 && rect.height > 0
    })

    visibleCells.forEach((cell) => {
      const cellRect = cell.getBoundingClientRect()
      const cellRight = cellRect.right
      const copyIcon = cell.querySelector('.cell-copy-icon') as HTMLElement

      if (copyIcon) {
        // 关键修复：如果单元格的右边缘接近或超过固定列左边缘，隐藏复制按钮
        // 容差值：复制按钮宽度 16px + padding 4px + 安全边距 10px = 30px
        // 使用 >= 判断，确保复制按钮完全不会显示在固定列区域内
        if (cellRight >= fixedColumnLeft - 30) {
          copyIcon.classList.add('cell-copy-icon-hidden')
        } else {
          copyIcon.classList.remove('cell-copy-icon-hidden')
        }
      }
    })
  })
}

onMounted(async () => {
  // 深链刷新时 principal 可能尚未恢复；先确定服务端作用域，再决定是否调用 TENANT API。
  if (!isPlatformRuntime.value && !resolveActiveTenantId()) {
    const principal = await refreshSessionPrincipal()
    resolvedPlatformSession.value = principal?.activeScopeType === 'PLATFORM'
  }
  pageReady.value = true
  restorePendingResult()
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)

  // 监听表格滚动，动态更新复制按钮显示状态
  if (tableContentRef.value) {
    const tableBody = tableContentRef.value.querySelector('.ant-table-body') as HTMLElement
    if (tableBody) {
      const handleScroll = () => {
        // 使用防抖，避免频繁计算
        if (scrollCheckTimer) {
          clearTimeout(scrollCheckTimer)
        }
        scrollCheckTimer = window.setTimeout(() => {
          updateCopyIconVisibility()
        }, 50)
      }

      tableBody.addEventListener('scroll', handleScroll, { passive: true })

      // 初始检测 - 延迟执行，确保表格完全渲染
      setTimeout(() => {
        updateCopyIconVisibility()
      }, 200)

      // 监听窗口大小变化
      resizeHandler = () => {
        setTimeout(() => {
          updateCopyIconVisibility()
        }, 100)
      }
      window.addEventListener('resize', resizeHandler)

      // 使用 MutationObserver 监听 DOM 变化，确保在表格更新后重新检测
      mutationObserver = new MutationObserver(() => {
        if (cellCopyEnabled.value) {
          setTimeout(() => {
            updateCopyIconVisibility()
          }, 100)
        }
      })

      if (tableBody) {
        mutationObserver.observe(tableBody, {
          childList: true,
          subtree: true,
        })
      }
    }
  }
})

watch(() => JSON.stringify([user.value?.id, user.value?.userId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion]), () => {
  ++listGeneration
  loading.value = false
  ++drawerReadGeneration; ++drawerContextGeneration
  parkedWriteDraft.value = null; drawerSaving.value = false; checkingResult.value = false; drawerConfirmedResult.value = ''
  formState.value = { recordTenantId: null, productCode: '', productName: '', planTier: '', region: '', unit: '', currency: '', billable: false, status: '' }
  formFieldAccess.value = { readable: [], writable: [] }; createOptionalFields.value = []; editFormBaseline.value = {}
  drawerWriteSession.value = {}; pendingRecoveryError.value = ''
  drawerVisible.value = false; generateDrawerVisible.value = false; drawerPreview.value = null; drawerCommandId.value = null; generationReceipt.value = null; generationRetryDraft.value = null; generationRetryUncertain.value = false; tableData.value = []; pagination.value.total = 0
  restorePendingResult()
}, { flush: 'sync' })

onBeforeUnmount(() => {
  ++listGeneration
  ++drawerReadGeneration; ++drawerContextGeneration
  // 清理事件监听器，防止内存泄漏
  window.removeEventListener('resize', updateTableBodyHeight)
  if (resizeHandler) {
    window.removeEventListener('resize', resizeHandler)
    resizeHandler = null
  }
  if (scrollCheckTimer) {
    clearTimeout(scrollCheckTimer)
    scrollCheckTimer = null
  }
  if (mutationObserver) {
    mutationObserver.disconnect()
    mutationObserver = null
  }
})

watch(
  () => pagination.value.pageSize,
  () => {
    updateTableBodyHeight()
  },
)

// 监听复制功能开关，更新复制按钮显示状态
watch(
  () => cellCopyEnabled.value,
  () => {
    if (cellCopyEnabled.value) {
      setTimeout(() => {
        updateCopyIconVisibility()
      }, 100)
    }
  },
)

// 监听列变化，更新复制按钮显示状态
watch(
  () => columns.value,
  () => {
    if (cellCopyEnabled.value) {
      setTimeout(() => {
        updateCopyIconVisibility()
      }, 100)
    }
  },
  { deep: true }
)


// 获取行类名，用于斑马纹和悬停效果
function getRowClassName(_record: any, index: number) {
  if (!zebraStripeEnabled.value) {
    return ''
  }
  return index % 2 === 0 ? 'table-row-even' : 'table-row-odd'
}

// 处理表格密度菜单点击
function handleDensityMenuClick({ key }: { key: string | number }) {
  const nextKey = String(key)
  if (nextKey === 'default' || nextKey === 'small' || nextKey === 'middle' || nextKey === 'large') {
    tableSize.value = nextKey as 'default' | 'small' | 'middle' | 'large'
    // 密度变化时，重新计算表格高度
    updateTableBodyHeight()
  }
}

// 处理单元格复制
function handleCellCopy(value: any, columnTitle: string) {
  if (!cellCopyEnabled.value) {
    return
  }

  try {
    // 将值转换为字符串
    const textToCopy = value !== null && value !== undefined ? String(value) : ''

    if (!textToCopy.trim()) {
      message.warning('单元格内容为空，无法复制')
      return
    }

    // 使用 Clipboard API 复制文本
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(textToCopy)
        .then(() => {
          const title = columnTitle || '单元格'
          message.success(`已复制 ${title}：${textToCopy}`)
        })
        .catch((error) => {
          console.error('复制失败:', error)
          // 降级方案：使用传统方法
          fallbackCopyTextToClipboard(textToCopy, columnTitle)
        })
    } else {
      // 降级方案：使用传统方法
      fallbackCopyTextToClipboard(textToCopy, columnTitle)
    }
  } catch (error) {
    console.error('复制处理错误:', error)
    message.error('复制失败：' + (error instanceof Error ? error.message : '未知错误'))
  }
}

// 降级复制方案（兼容旧浏览器）
function fallbackCopyTextToClipboard(text: string, columnTitle: string) {
  try {
    const textArea = document.createElement('textarea')
    textArea.value = text
    textArea.style.position = 'fixed'
    textArea.style.left = '-999999px'
    textArea.style.top = '-999999px'
    document.body.appendChild(textArea)
    textArea.focus()
    textArea.select()

    const successful = document.execCommand('copy')
    document.body.removeChild(textArea)

    if (successful) {
      const title = columnTitle || '单元格'
      message.success(`已复制 ${title}：${text}`)
    } else {
      message.error('复制失败，请手动复制')
    }
  } catch (err) {
    console.error('降级复制方案失败:', err)
    message.error('复制失败，请手动复制')
  }
}

// 单次导出最多 10000 行、250000 单元格；每项字段仍由服务器逐项裁决。
const exportLimitsDescription = `单次最多 ${nativeExportLimits.maxTotalRows} 行、${nativeExportLimits.maxValueCells} 单元格`
const getExportColumns = () => allColumns.value.filter(col => col.dataIndex !== 'action' && showColumnKeys.value.includes(col.dataIndex)).map(col => ({ title: col.title, field: col.dataIndex as string, children: [], metadata: {} }))
const getExportFilters = () => {
  const filters: Record<string, string | number> = {}
  if (query.value.productCode?.trim()) filters.productCode = query.value.productCode.trim()
  if (query.value.status) filters.status = query.value.status
  return filters
}
let exportDisposed = false, exportContextGeneration = 0
let exportSyncAbort: AbortController | undefined, exportAsyncAbort: AbortController | undefined
onBeforeUnmount(() => { exportDisposed = true; exportContextGeneration++; exportSyncAbort?.abort(); exportAsyncAbort?.abort() })
watch(user, () => { exportContextGeneration++; exportSyncAbort?.abort(); exportAsyncAbort?.abort(); exporting.value = false; exportingAsync.value = false }, { deep: true, flush: 'sync' })
// 同步导出当前页数据
async function handleExportSync() {
  if (exporting.value) return
  const controller = new AbortController(); exportSyncAbort = controller
  const activeTenantId = isPlatformRuntime.value ? undefined : resolveActiveTenantId()
  if (!activeTenantId && !isPlatformRuntime.value) {
    message.error('请先确定当前活动租户')
    return
  }
  const principal = user.value, generation = exportContextGeneration
  const live = () => !exportDisposed && user.value === principal && exportContextGeneration === generation
  exporting.value = true
  try {
    const baseFilters = getExportFilters()
    const pageFilters: Record<string, any> = {
      ...baseFilters,
      __mode: 'page',
      __page: pagination.value.current,
      __pageSize: pagination.value.pageSize,
    }

    const exportRequest = {
      fileName: 'demo_export_usage',
      pageSize: pagination.value.pageSize,
      sheets: [
        {
          name: '导出测试数据',
          dataset: 'demo_export_usage',
          // 导出当前页：在基础查询条件上增加分页信息
          filters: pageFilters,
          columns: getExportColumns(), aggregate: null, options: {},
        },
      ],
    }

    const blob = await exportSync({ commandId: crypto.randomUUID(), request: exportRequest }, principal, live, controller.signal)

    if (!live()) return
    const url = window.URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `demo_export_usage_${dayjs().format('YYYYMMDD_HHmmss')}.xlsx`
    a.click()
    window.URL.revokeObjectURL(url)
    message.success('导出成功，文件已开始下载')
  } catch (error: any) {
    if (live()) message.error('导出失败: ' + (error?.message || '未知错误'))
  } finally {
    if (live()) exporting.value = false
  }
}

// 异步导出全部数据
async function handleExportAsync() {
  if (exportingAsync.value) return
  const controller = new AbortController(); exportAsyncAbort = controller
  const activeTenantId = isPlatformRuntime.value ? undefined : resolveActiveTenantId()
  if (!activeTenantId && !isPlatformRuntime.value) {
    message.error('请先确定当前活动租户')
    return
  }
  const principal = user.value, generation = exportContextGeneration
  const live = () => !exportDisposed && user.value === principal && exportContextGeneration === generation
  exportingAsync.value = true
  try {
    const exportRequest = {
      fileName: 'demo_export_usage',
      pageSize: 5000, // 异步导出使用较大的分页大小
      sheets: [
        {
          name: '导出测试数据',
          dataset: 'demo_export_usage',
          filters: getExportFilters(),
          columns: getExportColumns(), aggregate: null, options: {},
        },
      ],
    }

    const res = await exportAsync({ commandId: crypto.randomUUID(), request: exportRequest }, principal, live, controller.signal)
    if (!live()) return
    if (res.subjectId !== String(principal?.userId ?? principal?.id ?? '') || res.scopeType !== principal?.activeScopeType || res.scopeId !== (principal?.activeScopeId == null ? null : String(principal.activeScopeId))) throw new Error('导出回执与当前身份或作用域不一致')
    const taskId = res.taskId
    if (taskId) {
      Modal.success({
        title: '异步导出任务已创建',
        content: `任务ID: ${taskId}，请在"导出任务"页面查看进度并下载文件`,
        okText: '前往导出任务',
        onOk: () => {
          // 使用 Vue Router 导航到导出任务页面，并带上 taskId 作为查询参数进行过滤
          if (!live()) return
          router.push({
            path: '/export/task',
            query: { taskId }
          })
        },
      })
    } else {
      message.success('异步导出任务已提交，请在"导出任务"页面查看进度')
    }
  } catch (error: any) {
    if (live()) message.error('异步导出失败: ' + (error?.message || '未知错误'))
  } finally {
    if (live()) exportingAsync.value = false
  }
}
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
}

/* 表格标题工具栏容器 - 固定在顶部，不随表格滚动 */
.toolbar-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #f0f0f0;
  padding: 8px 24px;
  flex-shrink: 0;
  /* 防止工具栏被压缩 */
  background-color: #fff;
  /* 确保背景色，避免滚动时内容透过 */
}

.table-container {
  display: flex;
  /* 启用flex布局 */
  flex-direction: column;
  /* 垂直排列子元素 */
  flex: 1;
  /* 占满父容器剩余空间 */
  min-height: 0;
  /* 关键，防止撑开 */
  width: 100%;
  overflow: hidden;
}

.table-scroll-container {
  min-height: 0;
  overflow: auto;
  /* 隐藏自身滚动条（含横向），但保留滚动能力，统一与 ExportTask.vue 体验 */
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.table-scroll-container::-webkit-scrollbar {
  display: none;
}

/* 数据为空时，AntD 会通过 ant-table-content/placeholder 渲染，占用的仍是内容区域滚动条，继续隐藏 */
:deep(.ant-table-content) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-content::-webkit-scrollbar) {
  display: none;
}

.pagination-container {
  display: flex;
  /* 启用flex布局 */
  align-items: center;
  /* 垂直居中 */
  justify-content: space-between;
  /* 左右分布 */
  background: #fff;
  /* 可选，分页条背景 */
  padding: 12px 24px;
  /* 上下留白，确保有足够空间垂直居中 */
  min-height: 56px;
  /* 最小高度，确保有足够的垂直空间 */
}

.pagination-left {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 100%;
}

.export-group {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  background: transparent;
}

.export-group .export-btn {
  height: 32px;
  border-radius: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.export-group .export-btn:hover {
  z-index: 1;
  position: relative;
}

:deep(.ant-pagination) {
  display: flex !important;
  flex-direction: row !important;
  /* 强制横向排列 */
  align-items: center !important;
}

/* 禁止表格单元格换行，超出内容使用省略号，避免"跨行"撑高行高 */
:deep(.ant-table-cell) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 质量评分列特殊处理，允许 Rate 组件正常显示 */
:deep(.ant-table-cell .quality-score-cell) {
  display: flex;
  align-items: center;
  justify-content: flex-start;
  width: 100%;
  overflow: visible;
  white-space: normal;
}

:deep(.ant-table-cell .quality-score-cell .ant-rate) {
  font-size: 14px;
  line-height: 1;
  display: inline-flex;
  flex-shrink: 0;
}

:deep(.ant-table-cell .quality-score-cell .ant-rate-star) {
  margin-right: 4px;
  font-size: 14px;
}

/* 隐藏表格内容区的滚动条，但保留滚动功能 */
:deep(.ant-table-body) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-body::-webkit-scrollbar) {
  display: none;
}

/* 现代化表格样式：斑马纹和行悬停效果 */
:deep(.ant-table-tbody > tr) {
  transition: background-color 0.2s ease, box-shadow 0.2s ease;
  cursor: default;
}

/* 偶数行背景色（仅在斑马纹开启时生效） */
:deep(.ant-table-tbody > tr.table-row-even) {
  background-color: #fafbfc;
}

/* 奇数行背景色（仅在斑马纹开启时生效） */
:deep(.ant-table-tbody > tr.table-row-odd) {
  background-color: #fff;
}

/* 当斑马纹关闭时，所有行使用统一背景 */
:deep(.ant-table-tbody > tr:not(.table-row-even):not(.table-row-odd)) {
  background-color: #fff;
}

/* 行悬停效果 */
:deep(.ant-table-tbody > tr:hover) {
  background-color: #f0f7ff !important;
  box-shadow: 0 1px 4px rgba(24, 144, 255, 0.1);
  transform: translateY(-1px);
}

/* 表头样式优化 */
:deep(.ant-table-thead > tr > th) {
  background-color: #fafafa;
  font-weight: 600;
  border-bottom: 2px solid #e8e8e8;
}

/* 表格边框优化 */
:deep(.ant-table) {
  border-radius: 8px;
  overflow: hidden;
}

/* 单元格内边距由 size 属性控制，移除固定 padding 以支持密度配置 */
:deep(.ant-table-tbody > tr > td) {
  border-bottom: 1px solid #f0f0f0;
}

/* 空状态优化 */
:deep(.ant-empty) {
  padding: 48px 0;
}

:deep(.ant-empty-description) {
  font-size: 14px;
}

/* 加载状态优化 */
:deep(.ant-spin-nested-loading) {
  min-height: 200px;
}

:deep(.ant-spin-container) {
  transition: opacity 0.3s ease;
}

.ml-2 {
  margin-left: 8px;
}

.table-title {
  font-size: 16px;
  font-weight: bold;
  color: #222;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.toolbar-btn {
  border-radius: 4px;
  height: 32px;
  padding: 0 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.action-icon {
  font-size: 18px;
  cursor: pointer;
  color: #595959;
  border-radius: 4px;
  padding: 8px;
  transition: color 0.2s, background 0.2s;
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 32px;
  min-height: 32px;
}

.action-icon:hover {
  color: var(--color-link, #0958d9);
  background: #f5f5f5;
}

.action-icon.active {
  color: var(--color-link, #0958d9);
  background: #e6f7ff;
}

.zebra-stripe-switch {
  display: flex;
  align-items: center;
  padding: 4px;
  cursor: pointer;
}

.table-density-menu {
  padding: 8px 0;
}

.density-title {
  font-size: 14px;
  font-weight: 500;
  color: #262626;
  margin-bottom: 12px;
}

.action-buttons {
  display: flex;
  align-items: center;
  gap: 4px;
  justify-content: center;
}

.action-btn {
  padding: 2px 4px;
  height: auto;
  line-height: 1.2;
  font-size: 12px;
}

/* 单元格复制功能样式 */
.cell-text {
  display: block;
  width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: text;
  user-select: text;
  padding: 0;
  margin: 0;
  border-radius: 2px;
  box-sizing: border-box;
}

.cell-copy-icon {
  position: absolute;
  top: 4px;
  right: 4px;
  font-size: 12px;
  color: var(--color-text-secondary, #595959);
  transition: opacity 0.2s ease, color 0.2s ease, transform 0.2s ease;
  z-index: 1;
  /* 降低 z-index 到 1，确保固定列（z-index: 10）始终在最上层 */
  background-color: rgba(255, 255, 255, 0.9);
  padding: 2px;
  border-radius: 2px;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.1);
  pointer-events: auto;
  line-height: 1;
  cursor: pointer;
  width: 16px;
  height: 16px;
  margin: 0;
}

/* 当鼠标悬停在单元格上时，图标更明显 */
:deep(.ant-table-tbody > tr > td:hover .cell-copy-icon) {
  opacity: 1;
  color: var(--color-link, #0958d9);
  transform: scale(1.1);
  box-shadow: 0 2px 4px rgba(24, 144, 255, 0.2);
}

/* 当鼠标悬停在图标上时，图标更突出 */
.cell-copy-icon:hover {
  opacity: 1 !important;
  color: var(--color-link, #0958d9) !important;
  transform: scale(1.15);
  box-shadow: 0 2px 6px rgba(24, 144, 255, 0.3);
}

/* 确保复制图标在单元格内正确显示，图标浮动不影响内容布局 */
/* 关键修复：使用 overflow: hidden 防止复制按钮显示在单元格外部 */
/* 当单元格被固定列遮盖时，复制按钮也会被裁剪，不会显示在固定列区域内 */
:deep(.ant-table-tbody > tr > td:not(.ant-table-cell-fix-right):not(.ant-table-cell-fix-left)) {
  position: relative;
  /* 使用 overflow: hidden 防止复制按钮显示在单元格外部 */
  overflow: hidden;
}

/* 固定列不需要 overflow: hidden，保持正常显示 */
:deep(.ant-table-fixed-right .ant-table-tbody > tr > td),
:deep(.ant-table-fixed-left .ant-table-tbody > tr > td) {
  overflow: visible;
}

/* 确保文本内容可以正常显示省略号 */
:deep(.ant-table-tbody > tr > td .cell-text) {
  /* 文本内容需要 overflow: hidden 来显示省略号 */
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 关键修复：确保复制按钮不会显示在固定列区域内 */
/* 通过 overflow: hidden 在单元格级别裁剪，复制按钮如果超出单元格边界会被隐藏 */
:deep(.ant-table-tbody > tr > td:not(.ant-table-cell-fix-right):not(.ant-table-cell-fix-left) .cell-copy-icon) {
  /* 按钮位置在单元格内，如果单元格被固定列遮盖，按钮也会被裁剪 */
  right: 4px;
  /* 确保按钮在单元格内，不会超出边界 */
  /* 使用 clip-path 作为额外保护，确保按钮不会显示在固定列区域 */
  clip-path: inset(0);
}

/* 隐藏被固定列遮盖的复制按钮 */
.cell-copy-icon-hidden {
  display: none !important;
}

/* 确保固定列始终在最上层，遮盖普通列的复制按钮 */
:deep(.ant-table-fixed-right),
:deep(.ant-table-fixed-left) {
  z-index: 100 !important;
  /* 提高 z-index 到 100，确保固定列始终在最上层，完全遮盖普通列的内容 */
  position: relative;
}

/* 固定列内的单元格也应该有较高的 z-index */
:deep(.ant-table-fixed-right .ant-table-tbody > tr > td),
:deep(.ant-table-fixed-left .ant-table-tbody > tr > td) {
  position: relative;
  z-index: 100;
}

/* 确保固定列的表头也在最上层 */
:deep(.ant-table-fixed-right .ant-table-thead > tr > th),
:deep(.ant-table-fixed-left .ant-table-thead > tr > th) {
  z-index: 100;
  position: relative;
}

/* 确保开启复制功能时，单元格和表格整体布局不受影响 */
:deep(.ant-table-tbody > tr > td .cell-text) {
  width: 100%;
  box-sizing: border-box;
  min-width: 0;
  max-width: 100%;
}

/* 确保表格整体宽度不受复制功能影响，使用固定布局避免表头和数据错位 */
:deep(.ant-table) {
  table-layout: fixed;
  width: 100%;
  max-width: 100%;
}

:deep(.ant-table-thead > tr > th),
:deep(.ant-table-tbody > tr > td) {
  max-width: 100%;
  box-sizing: border-box;
}

/* 确保表格容器不会因为复制功能而被撑开 */
:deep(.ant-table-container) {
  width: 100%;
  max-width: 100%;
  overflow: hidden;
}

:deep(.ant-table-body) {
  width: 100%;
  max-width: 100%;
}

.draggable-columns {
  max-height: 300px;
  overflow-y: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.draggable-columns::-webkit-scrollbar {
  display: none;
}

.draggable-column-item {
  display: flex;
  align-items: center;
  padding: 4px 2px;
  margin-bottom: 4px;
  background: transparent;
  border-radius: 4px;
  transition: background-color 0.2s ease;
  cursor: default;
}

.draggable-column-item:hover {
  background-color: #f5f5f5;
}

.draggable-column-item.sortable-ghost {
  opacity: 0.5;
  background: #e6f7ff;
}

.draggable-column-item.sortable-chosen {
  background: #e6f7ff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.drag-handle {
  margin-right: 8px;
  color: var(--color-text-secondary, #595959);
  font-size: 16px;
  cursor: move;
  transition: color 0.2s;
}

.drag-handle:hover {
  color: var(--color-link, #0958d9);
}

:deep(.ant-pagination),
:deep(.ant-pagination-item),
:deep(.ant-pagination-item-link) {
  height: 32px !important;
  /* 保证高度一致 */
  line-height: 32px !important;
  /* 保证内容垂直居中 */
  min-width: 32px;
  /* 保证宽度一致 */
  box-sizing: border-box;
  vertical-align: middle;
}

:deep(.ant-pagination-item-container) {
  /* 增加一点右边距，防止和"下一页"按钮重叠 */
  margin-right: 8px;
}

/* 修正省略号垂直居中 */
:deep(.ant-pagination-item-ellipsis) {
  line-height: 32px !important;
  /* AntD 默认高度 */
  vertical-align: middle !important;
  display: inline-block !important;
  font-size: 16px !important;
}

/* 保证分页条整体高度和内容一致 */
:deep(.ant-pagination) {
  min-height: 32px !important;
  height: 32px !important;
  line-height: 32px !important;
}

/* 保证每个分页项高度一致 */
:deep(.ant-pagination-item),
:deep(.ant-pagination-item-link),
:deep(.ant-pagination-prev),
:deep(.ant-pagination-next),
:deep(.ant-pagination-jump-next),
:deep(.ant-pagination-jump-prev) {
  height: 32px !important;
  min-width: 32px !important;
  line-height: 32px !important;
  box-sizing: border-box;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
  padding: 0 !important;
}
</style>
