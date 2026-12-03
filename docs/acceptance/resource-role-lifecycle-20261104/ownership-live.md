# 资源迁入真实验收

状态：通过。2026-11-04 00:46，原 IDEA dev DEBUG9000、前端5173、实际tiny_web，独立浏览器 `ownership-stage1`，主体platform_admin。

## 实际流程及结果

1. 正式接口创建隐藏页面9429（`rv-ownership-20261104-a`）、9430（`rv-ownership-20261104-b`），以及归属9429的专用按钮9863（`rv-ownership-20261104-button`），均返回200。没有账号或角色绑定，不操作4192及既有业务资源。
2. 实际页面进入B的“资源关联→页内页签与按钮→迁入已有资源”，输入专用按钮标识，下拉参照表显示原路由 `/rv/ownership-a`。选择后弹出“确认迁移资源所属页面”，明确A到B及原页面入口变化。
3. 点击“加入迁移草稿”后，正式GET仍回读 `parentMenuId=9429`，证明确认只更新草稿，没有自动保存。
4. 用户手动点击“保存关联”后，GET回读 `parentMenuId=9430`、`pagePath=/rv/ownership-b`，按钮ID保持9863。A的关联集合为空，B的集合包含9863。只读数据库核验三项资源的 `role_navigation_grant` 总数为0，迁入没有授予角色或账号权限。
5. 按顺序正式DELETE按钮9863、页面9429、页面9430，均204。删除后详情均受控403；只读数据库核验menu、ui_action、navigation_grant残留均0。

## 证据

- 来源确认：`ownership-source-confirm.png`
- 待手动保存草稿：`ownership-manual-draft.png`
- 保存后页面：`ownership-saved.png`
- 草稿未提交回读：`ownership-before-save.json`
- 保存后双方集合及详情：`ownership-saved.json`
- 清理回执：`ownership-cleanup.json`

最初遇到系统负载271导致启动读取超时，负载恢复后原服务响应并继续成功；没有重启或替代后端，没有调整权限。该环境过程截图 `ownership-bootstrap-timeout.png` 不作为功能失败。
