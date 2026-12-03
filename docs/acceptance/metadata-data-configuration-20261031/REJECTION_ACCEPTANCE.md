# 配置提案拒绝与草稿保留验收

2026-10-31，原 IDEA dev DEBUG、实际 tiny_web、前端 5173。

- 管理员真实会话主体为 1481，读取当前配置成功。
- 点击“载入当前配置”后，仅将一个执行点替换为未登记的 `unregistered.acceptance.probe`，手动提交。
- 正式提案接口返回 HTTP 400；等待错误处理结束后，路径仍为 `/platform/policies`，输入文档与提交前逐字一致，没有跳转或自动重放。
- 截图：`configuration-rejection-draft-preserved.png`。
- 拒绝前后账号、角色权限、授权来源、条件、执行配置、基线规则及启用状态的行数与 SHA-256 完全一致，见 before-publication-fingerprints.json、after-rejection-fingerprints.json。提案计数与发布版本仍为原基线15。

修复：提案/审批写接口的可处理 400/403/409/429 在当前表单展示；401、作用域错误及通用二次验证仍保留既有处理。90项前端定向测试与 vue-tsc 检查通过。

此处记录的是发布前阶段结果。后续已完成版本16临时关闭、17恢复：两份提案均由1481提交、3289独立审批204，恢复后基线revision3、PENDING0。最终提案ID、回执及边界见README.md与runtime-acceptance.json。
