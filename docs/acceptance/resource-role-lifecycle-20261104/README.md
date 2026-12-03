# 资源管理与角色授权五阶段验收

2026-11-04 在本机 `tiny_web`、原 IDEA dev DEBUG 和 Vite 实测通过。最终后端 PID 82248。业务实测使用“编辑示例数据”，测试产品编码 `RV20261031DEMOAUTH`、角色 4192、用户 3299。

| 阶段 | 实际操作与结果 | 证据 |
| --- | --- | --- |
| 1. 资源归属 | 将按钮 9863 从页面 9429 迁入 9430。确认草稿后旧归属仍有效，手动保存后两个页面回读一致，按钮主键保持。角色绑定为 0。 | [迁入与清理](ownership-live.md) |
| 2. 功能授权 | 角色授权页面只勾选编辑，一次填写产品范围。保存后回读得到编辑动作 22027、仅限 dataset 的前置列表读取 21721 及展示父链。正式分配申请 15 由独立审批人批准。 | [受限用户实测](RESTRICTED_USER_ACCEPTANCE.md) · [授权请求与回读](restricted-user-evidence.json) · [范围草稿](../../../output/playwright/resource-role-lifecycle-20261104/final-edit-range-draft.png) |
| 3. 对象执行和撤权 | 仅有编辑权时，可编辑列表与编辑表单均返回 200，独立详情返回 403。另行授予同范围独立查看后，对记录 7 保存、回读成功。尝试将产品改到范围外返回 403，修订与产品保持原值。一次组合命令撤销编辑后，旧会话的既有命令提交、新预检、编辑详情和可编辑列表均返回 403，独立查看返回 200，页面仍能打开查看。 | [编辑表单](../../../output/playwright/resource-role-lifecycle-20261104/restricted-edit-only-form.png) · [撤权后独立查看](../../../output/playwright/resource-role-lifecycle-20261104/independent-view-after-revoke.png) · [编辑列表回归](demo-list-purpose-regression.md) |
| 4. 跨模块使用 | 页面登记目标账号参照接口，手动保存并重新打开回读。旧修订保存和删除被引用资源均为 409。参照只返回用户 ID、用户名、显示名。受限账号调用该参照与账号详情均为 403，伪造提交目标被拒绝。移除引用后，测试页面 9428 删除返回 204。 | [页面草稿](reference-draft.png) · [重新打开](reference-saved.png) · [关联接口实测](reference-live.json) |
| 5. 正式部署与清理 | SpringLiquibase 已执行 488、489。530 项资源依赖中漏映射和错误均为 0。过滤链检查覆盖 404 个 Controller 入口与 376 个业务绑定。撤销分配申请 16 已生效，专用数据已删除。 | [迁移读回](deployment-readback.tsv) · [过滤链](controller-drift-summary.json) · [资源检查](resource-closure-summary.json) · [清理回执](restricted-user-cleanup.json) · [数据库终验](test-data-final.tsv) |

**清理结果。** 角色 4192 的权限数、展示选择数均为 0。角色保留为停用状态，账号 3299 已软删除，原会话返回 401。审批记录 15、16 保留。测试页面 9428、9429、9430 和按钮 9863 已清理。管理员、审批人的启用和内置标识与基线一致。正式角色 1040 的 190 项权限、78 项展示选择的数量与主键集合校验值一致，策略版本保持 17。[验收前基线](protected-before.tsv) · [清理后对照](protected-after.tsv)

本轮实际修复了编辑列表隐式依赖独立读权、引用保存后表单持续忙碌、账号参照排序不受支持、角色弹窗重复读取，以及部署检查使用冻结路由数据的问题。[组合授权复核](authorization-review.md) · [角色读取回归](role-permissions-read.md) · [部署复核](deployment-checks.md)

本轮跨模块实测覆盖账号选择参照。对其他业务编辑功能、其他引用用途的覆盖以各自登记和实际验收记录为准。
