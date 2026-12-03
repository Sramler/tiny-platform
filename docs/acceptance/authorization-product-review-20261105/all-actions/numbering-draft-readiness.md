# 编号草稿真实验收前置检查

正式接口已核：POST /sys/numbering/rules/structured-drafts；GET /{ruleCode}/versions/{version}/structured；PUT同路径?expectedVersionLock=<当前versionLock>；DELETE /{ruleCode}/versions/{version}携{expectedLockVersion:<当前lockVersion>,reason:<清理理由>}。结构化字段完整使用明确枚举/序列元素，不调用publish、preview或编号allocation。

阻止直接执行的清理边界：JdbcDocumentNumberRuleAdministrationStore.deleteDraft:369–394只删除DRAFT版本与元素，保留document_number_rule根并推进lock_version。生产源码无正式根删除接口。由此不能承诺创建后业务数据全零；保留根不等于权限失败，也不能直接SQL删除绕过。当前未创建编号规则、未修改已有规则，等待主线程决定是否接受按现有生命周期保留无版本根，或先实现安全空根删除。

进一步确认：根行作为稳定rule_id/current_version_id/lock_version及同编码FOR UPDATE锚点（store:424–449），删除草稿仍推进lock_version并保留生命周期审计。不能把根说成纯审计数据，也不能仅凭其存在宣称防编号重复设计已证明：版本编号当前取MAX(version_no)+1，编号唯一性/流水账有独立约束。正式契约只允许删草稿版本，没有根删除语义。

本轮专用证据检索未发现已创建编号草稿；只读tiny_web查询RV20261105%根数量0，详见numbering-dedicated-root-baseline.json。此前平台和租户规则列表均200空，但列表空不代替根表清理证明。没有可合法复用的本轮专用根，因此停止编号写验收；未发布、分配编号、操作历史根或直接SQL写入。其余只读调用结果在reviewed-read-batch-4f0f0b24be99.json。
