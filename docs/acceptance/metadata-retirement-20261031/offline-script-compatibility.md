# 离线工具编译兼容核对

本轮对 scripts 下全部51份 Java 源码使用实际已编译应用类路径执行 javac，退出0。未运行任何初始化、apply、恢复、授权写入工具，也未运行 Maven、连接或修改数据库。两份 runner 的 Python 语法与指定文件格式检查通过。

## 发现与修复

- PlatformInitialRoleTransition 及其测试在属性内联后缺少 PolicyModel 外层 import；补齐后编译通过。
- ValidateHumanSelfPlan 曾把纯 ExecutionContract 加入 OperationRegistry.Operation 集合；ValidateHumanPolicyGovernancePlan 曾对纯契约调用 requireAction，均为旧声明退役后的编译断点。
- 两份只读官方codec桥现在必须显式提供绝对计划路径、实际应用 schema 导出路径、已独立审核的schema SHA-256。既有runner传入原来已绑定intent摘要的--schemas文件，不读取Frozen种子、Java默认目录或隐式配置。两桥复用一个摘要/结构/类型/执行点一致性读取逻辑，按现有冻结工具一起编译打包。缺参、摘要不符、空schema、重复映射或业务执行契约漂移均拒绝。

## 入口状态与边界

这两套 human-self / policy-governance426 的历史来源写入实现不是当前tiny_web的正式授权入口：apply第一步已在pbac_source_authorization存在时明确拒绝，并要求原始bootstrap条件（human-self还要求head0且无发布记录）。本轮未解除这些退休门禁、未复活来源、未重新授权。只读codec桥的编译兼容不代表允许重新运行历史写工具。当前授权仍走统一来源授权与正式提案/独立审批。

脚本来源及运行包必须重新冻结，不能复用旧classroot或旧审核摘要。本轮仅取得编译证据，不宣称对历史写工具完成真实执行验收。

## 最终源复验

在重复模块包装收敛为既有 OperationContracts.requireModule(id) 后，再次对最终51份脚本Java统一javac，退出0；offline-script-javac.json与.log已刷新。没有运行任何apply、写入维护工具或Maven。只读复核确认requireModule只返回已安装实现契约，未知模块拒绝；配置权限与账号基线仍从显式数据库/已审核schema输入提供，不因模块查找产生授权。两份历史codec桥仍要求显式schema摘要，原写工具退休门禁未变。
