# 验收证据

各专题目录保留自己的场景、执行结果和清理记录。查找当前授权验收状态时，从[授权任务清单](../TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)进入对应专题。

## 共用快照

下表保留各验收阶段原有路径与对应快照的关系。同一组文件的内容逐字节相同。以原路径复现历史验证时，可从提交 `534a7b3c0` 取回原文件，例如 `git show 534a7b3c0:docs/acceptance/resource-live-crud-20261025/inventory-after.json`。

| 专题与原文件 | 保留的快照 |
| --- | --- |
| 资源在线 CRUD · `resource-live-crud-20261025/inventory-after.json` | [资源标识收口后的快照](resource-identifier-standard-20261025/inventory-after.json) |
| 资源写路径验证 · `resource-write-validation-20261025/inventory-before.json` | [资源标识收口后的快照](resource-identifier-standard-20261025/inventory-after.json) |
| 退役载体收尾 · `retired-carriers-completion-20261025/inventory-after.json` | [资源标识整治前的快照](resource-identifiers-20261025/inventory-before.json) |
| 资源标识整治 · `resource-identifiers-20261025/inventory-after.json` | [资源标识标准化前的快照](resource-identifier-standard-20261025/inventory-before.json) |
