# 页面、页签/按钮与 API 关联重构（2026-10-28）

## 当前状态

代码、定向测试及页面/按钮 API 关联真实保存、回读、恢复验收已完成。已有资源归属迁移的引用拒绝与草稿保留已实测；成功迁移及二次验证路径的真实验收边界见下文。

角色1040的现有菜单更新/按钮编辑业务权保持不变；经用户当次确认，已保存并回读展示节点9652（保存页面接口关联）、9664（保存按钮接口关联）。当前直接使用者为1481、3287，不新增账号绑定或业务权限。

## 实现

- 页面直接 API 依赖与按钮触发 API 分区维护，不将按钮调用重复写入页面直接依赖；反向关联继续使用已有只读入口。
- API 候选使用已登记资源，打开可编辑关联时自动加载；支持名称/资源标识/路径关键词与请求方法，选择跨候选页保留。未登记接口仍需在 API 资源页新增，不在关联流程隐式创建。
- 查询 DTO 增加 bounded keyword/method；原 name 精确查询、分页边界、作用域及 PBAC 过滤保留。关键词使用绑定参数LOCATE，通配符不变为SQL模式。
- 页面“按钮与操作”明确为“页内页签与按钮”。删除重复的新建按钮入口，新增“关联已有页签或按钮”检索选择；复用完整资源编辑及正式 PUT，不引入另一套归属写接口。UI_ACTION 属于单一页面：关联到另一页面是移动归属，不是复制或多对多授权。选择后明确提示原页面与目标页面，需手动保存。
- 页内按钮的展示判断读取其资源页 `/system/resource/ui-actions` 的当前投影；不能错误套用目录页面的 actionKey。嵌套按钮 API 编辑器同样使用按钮资源的投影；最终业务权限仍独立执行。
- 引用保护、访问要求、依赖CAS修订和最终对象授权不变。新增资源草稿离开/重新加载确认，冲突与验证要求保留草稿；验证完成只重新校验读取，用户必须再次点击保存；版本变化不自动覆盖。

## 测试

- 前端82项通过：ApiDependencyEditor、PageRelations（含ExistingUiActionPicker）、CarrierManagement、ResourceForm、ApiDependents；最终局部回归18项通过。
- 类型检查通过。
- 后端20项通过：CarrierCommandsTest(7)、CarrierDependencyQueryTest(2)、ApiDependencyReferenceTest(1)、UiActionDependencyStepUpTest(3)、ExplicitNavigationReferenceGuardTest(4)、MenuDefinitionReferencesTest(2)、MenuDependencyQueryTest(1)。
- 日志：`/tmp/resource-relations-ui-tests.log`、`/tmp/resource-relations-final-ui.log`、`/tmp/resource-relations-types.log`、`/tmp/resource-relations-backend.log`。
- 原IDEA dev DEBUG重启为60837，真实SpringLiquibase报告无待执行变更；未另起替代后端。

## 真实验收

使用现有platform_admin会话，未修改密码、因子或账号。

1. 平台字典页面323的页面 API 依赖可读，页内列表正确显示页签、按钮及所属页签。
2. “关联已有资源”自动读取候选。已有当前页面资源显示“已关联当前页面”且不可重复选择；可搜索已有资源，不创建副本。
3. 候选检索 GET `/sys/ui-actions?keyword=presentation-catalogue-6dd080f710553b0438712b25&limit=50&offset=0` →200，trace `3f7da18c8a5c430d99cc977010aa7e21`。
4. 选择9654只形成从 `/system/resource/ui-actions` 到 `/platform/dicts` 的本地草稿。手动保存 PUT `/sys/ui-actions/9654` →409，trace `cfe57818e3d90541d9b9f49dc701746b`；页面显示显式角色授权引用保护原因并保留草稿。没有撤销引用或绕过保护。随后确认放弃本地草稿。只读对账9654仍归9421，路径不变，1040展示引用仍在。
5. 真实 API 候选筛选 GET `/sys/api-endpoints?keyword=%2Fplatform%2Fdict&method=GET&limit=3&offset=0` →200，trace `06cfdbb9344b31c1b25882b1475888f4`。前三条为已登记31/33/36，均GET且路径匹配。
6. 两项展示入口正式保存，角色编辑器回读已选中且无待保存差异，数据库确认1040→UI_ACTION9652/9664。
7. 页面323原基线：declared=1、revision=2、API=[31,40]。真实页面选入已登记GET详情接口33，取消“重新加载并放弃未保存的接口关联？”后选择保留；手动保存后表格回读[31,33,40]。随后移除测试接口33并手动保存，实际表格与数据库恢复[31,40]、revision=4、declared=1。
8. 页面内按钮330（dict-type-create）原基线：declared=1、revision=1、API=[31,32]。嵌套调用接口编辑器可编辑并自动加载候选；手动加入33、保存后表格回读[31,32,33]，再移除33保存，表格及数据库恢复[31,32]、revision=3、declared=1。未执行字典创建等业务命令。
9. 最终只读对账：role_permission=934、pbac_source_authorization=869、role_assignment=43，与测试前一致。未新增业务权限、授权来源或账号绑定；修订号按真实保存递增，不回写旧修订或删除审计。

## 验收边界

- 页面与按钮 API 关联真实正向保存、回读、恢复及重载取消保留草稿已通过。
- 已有资源移动归属的真实拒绝路径已通过；引用有效的9654未移动。成功迁移归属仅有自动化测试覆盖，本轮未创建专用资源完成真实正向移动。
- 冲突和step-up保留草稿、验证后必须手动再次保存有自动化覆盖；本轮关联动作未配置二次验证，未宣称完成真实本人二次验证。

## 截图

- `association-rejected-draft.png`：已有引用拒绝迁移且保留草稿。
- `display-draft.png`：两项保存入口的提交前展示草稿。
- `display-saved.png`：正式保存两项展示入口后的回读。
- `page-api-saved.png` / `page-api-restored.png`：页面API添加回读及恢复。
- `button-api-saved.png` / `button-api-restored.png`：按钮API添加回读及恢复。

末次恢复与对账于2026-10-29凌晨完成。
