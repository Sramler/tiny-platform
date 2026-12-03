# 资源引用部署核验

2026-11-04，原本机 tiny_web，服务器 UUID dc67ad14-9914-11f0-8286-9863279b9310。本记录只核验正式迁移与读取门禁，不将结构登记作为业务允许结论。

## 实际迁移读回

- 488-cross-module-reference-contract 与 489-fixed-navigation-prerequisites 均为 EXECUTED。
- menu.usage_reference_revision、api_resource_binding.usage_contract/usage_target_path 及 menu_usage_reference 已实际存在。
- 平台角色管理308（/system/role）与平台角色审批653（/platform/role-assignment-requests）分别登记平台用户页5752（/platform/users/governance）提供的参照API22247（GET /platform/users/reference-options）。两条登记均为 REFERENCE_PICKER。
- 使用登记控制面GET/PUT均沿用当前菜单载体read/update执行点；参照接口沿用平台用户list执行点，仍由该查询的策略谓词过滤记录。返回只包含userId、username、displayName。
- PLATFORM及TENANT1的menu-api-dependencies-read/change操作新增使用登记GET/PUT关联，原api-dependencies关联保持，关联修订及对应MENU_CONFIG推进。
- 候选仅由持久化协议及目标页面路径匹配生成，并经过目标页面与API对象读取检查。完整编辑快照要求已登记目标及API全部可读，不能将过滤结果作为完整集合保存。反向投影只返回当前可读来源和接口。

完整只读结果见 [deployment-readback.tsv](deployment-readback.tsv)。

## 运行门禁

Controller/API漂移门禁最终通过：2项测试成功、0失败。门禁不再读取冻结的迁移前Fixture；独立提取实际MVC Controller清单，以直接SQL读回的绑定与变量类型检查存在性/唯一性，并独立计算认证/作用域期望，对实际SecurityFilterChain逐路由执行矩阵核对。当前持久目录snapshot仅用于执行点投影，不计算自身准入期望。

测试已补齐e2e上下文所缺的既有dev前置（PT8H、PT10M、scheduling-worker与权限0700的独立导出目录），未修改业务授权、未启用工作线程。本次使用原Surefire真实classpath及定向javac后的同一测试，通过JUnit Launcher执行，未安装依赖或重编后端主类。脱敏结果、库存摘要及新路由矩阵见 [controller-drift-summary.json](controller-drift-summary.json)。原冻结Fixture误报的407/408现已同时通过。

资源/API依赖闭包全量门禁通过：目录/页面94、页签/按钮460、API1587、关联910；mapped530、unmapped0、errors0、invalid0、excluded20（目录节点）。脱敏汇总见 [resource-closure-summary.json](resource-closure-summary.json)。命令：`bash scripts/platform/verify-resource-api-dependencies.sh tiny_web <独立输出目录>`。

## 删除与范围边界

源/目标页面删除、页面类型或路径改变、参照API删除或路由身份改变均检查有效使用登记。删除登记只修改使用关系，不迁移资源所属页面，也不创建业务授权。

目标页面的“跨模块使用”提供可读来源反查。API详情的既有“关联页面／关联页签与按钮”仍展示直接调用依赖；本轮没有为其增加使用登记第三页签。
