# UI_ACTION 存量接口关联静态复核

基线是 `../resource-action-relations-20261106/after/snapshot.json`，不是重新读取的当前数据库。863 条边覆盖 441 个启用操作：859 条确认分类，4 条确认属于已替换的 HTTP 调用依赖。四份原 reviewed manifest 覆盖 819 条，499、502、503、504 正式迁移补充 44 条。每行保存当前源码路径、行号、文本及 SHA256；复用组件仍逐边核对 owner 作用域、tenant 和执行映射。此证据不等于已跑完 863 次浏览器调用。

可复跑命令：

```sh
python3 docs/acceptance/resource-action-relations-closure-20261106/classify-ui-actions.py
```

- `ui-action-classification.json`：逐边身份、旧字段前置、新用途/动作、完整 requirements、声明与当前调用链证据。568 条 CURRENT_ACTION 全部满足每个 owner 分组的正向必需动作交集；295 条为 INDEPENDENT_ACTION，其中包括待归档的 4 条。
- `ui-action-requirements-equivalence.json`：对 441 个 owner 按实际 `NavigationRequirementGroups` 的 AND/OR、否定、固定条件逻辑计算规范 DNF；仅作859条分类时，全部前后相等。用途分类不会修改 role grants、owner/API requirements、策略或最终 PEP。
- `ui-action-obsolete-dependencies.json`：4 条已替换边的完整调用链、替代关系及展示前置影响。归档是独立变更，不能混称 DNF 完全等价。

4 条旧边分别为：

| 旧 owner/API | 当前替代 | 归档影响 |
| --- | --- | --- |
| 5793 / 21697，TENANT 1 | 同 owner 5793 / 21989，PUT navigation-grants | 移除旧 HTTP grant-condition 写前置；实际组合命令仍同事务执行逐权限 grant-condition PEP |
| 5794 / 21704，PLATFORM | 同 owner 5794 / 21994，PUT navigation-grants | 同上；现有选择该入口的角色为1040、1050、1396 |
| 9440 / 1055，PLATFORM | requirements-change owner 9444 / 1055 | 菜单创建已只提交 definition；权限选项查询属于独立业务权限编辑 |
| 9445 / 1054，TENANT 1 | requirements-change owner 9449 / 1054 | 同上 |

角色旧写边的检查覆盖 ResourceTransfer → NavigationGrantEditor → NavigationBusinessLinks、PolicyConditionEditor/PolicyConditionNode、GrantAuthorityLimitsEditor；子组件只读取/暂存草稿，唯一提交为 writeRoleNavigationGrants。后端 RoleNavigationGrants 调用 writeBatchInTransaction，后者仍执行 writeInternal 与当前 grant-condition PEP。独立 DataScope 页面仍可使用原 HTTP 接口，不能删除 API 本身。菜单创建检查覆盖 MenuForm 的实际挂载、菜单树读取、definition-only emit/submit，以及独立抽屉中的 MenuRequirementsEditor。

两条 OPTIONAL_GESTURE 视口边保持受管用途及独立动作。`POST /scheduling/execution-log/{instanceId}/control` 的 HTTP 目录入口映射为 pause，最终执行按 payload 继续裁决 pause/resume/terminate；分类只表达 DIRECT_ENTRY_ONLY，不将 pause 当作完整运行控制许可。平台字典历史 owner 的 dict:* 与实际 platform:dict:* 不因分类自动视为同一动作或补授权限。

旧 purpose/relation/action 来自505正式迁移与基线快照的推导，快照本身不含新增三列。正式迁移必须针对真实 tiny_web 逐行断言旧字段、owner revision、作用域、边身份、requirements 和当前执行映射；不允许把此静态证据当作当前库无漂移的结论。本次脚本不连接或修改数据库。
