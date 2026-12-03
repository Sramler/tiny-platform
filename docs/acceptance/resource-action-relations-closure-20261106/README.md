# 资源关联与按钮业务权限补齐验收

2026-11-07，实际 dev / tiny_web。此次完成此前缺失的按钮配置保存回读与 965 条历史关联分类，不将结构一致性外推为所有业务执行场景已验收。

## 结果

- 通过正式角色授权接口补齐 1040 的 `access:ui-action:requirements:view`，条件仅限主体 1481；未给其他使用者新增该读取能力，未修改账号。
- 专用按钮 9890 实际页面修改业务权限分组：PUT 204、GET 200。删除当前动作造成关联冲突返回 409，服务端原配置不变，页面草稿保留；重新加载恢复。
- 重启后 18 项正式接口检查通过，包括旧修订号拒绝、关联冲突原子拒绝、读取权仍有效；测试按钮、权限引用及接口关联全部清理，残留 0。
- 506 经真实 SpringLiquibase 执行成功。965 条历史关联留下 965 份不可变回执：961 条分类保留（目录/页面 102、页签/按钮 859），4 条有证据的旧关联归档移除。LEGACY 为 0。没有跳过鉴权开关。
- 重启后实际关联抽屉展示调用用途、授权关系、实际业务动作及执行点，映射一致。全量采集 409 动作、518 执行点，关联结构问题 0。
- 迁移前后 10 张授权/执行配置表摘要完全一致（正式补齐读取权之后为比较基线）；策略版本 17、执行配置版本 4 不变。

## 证据

- [授权边界](grant-boundary-review.json)、[正式保存](read-grant-result.json)
- [页面保存与拒绝](button-ui-results.json)、[重启后接口与清理](button-live-results.json)、[清理标记](button-fixture.json)
- [页面截图](screenshots/button-business-saved.png)、[冲突草稿](screenshots/button-rejected-draft.png)、[重启后分类](screenshots/post-restart-classified-links.png)
- [启动证明](startup-evidence.txt)、[数据库结果](migration-live.txt)、[全量复核](after/summary.json)
- [迁移前摘要](protected-before.json)、[迁移后摘要](protected-after.json)
- [独立复审](migration-independent-review.md)、[页签按钮证据](ui-action-review.md)、[替代关系](ui-action-obsolete-dependencies.json)

## 验证范围与限制

最终后端定向回归 77 项通过；前端 46 项通过；分类生成器 2 项通过；TypeScript 类型检查通过。506 是绑定本机部署身份和冻结快照的正式补偿迁移，不是任意客户数据库的通用初始化种子，错目标或漂移会拒绝。本轮没有重新执行二次验证 428 或新增角色分配验收，也没有声称这些场景完成。
