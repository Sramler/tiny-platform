# 本机正式常态策略治理授权

用户2026-10-22明确指定平台主体1481为查看/提案岗位、3289为查看/独立审批岗位，包含系统管理与策略发布两节点导航。此为独立新增正式权益，分配无end_time；不复活旧限时来源，不签发认证因子，不修改账号/密码，不直接发布策略。正常操作继续验证当前原始凭据、TOTP、独立审批及审计。

工具：StandingPolicyGovernance.java。计划固定tiny_web、显式本机IDEA部署标识、服务器UUID、版本12摘要、双方资格/凭据元数据摘要、真实Java及完整冻结运行依赖摘要、操作人bliu与专用票据。仅离线运行，停写排空并在提交前再次核验；prepare只读，verify-rollback完整插入来源/条件/导航/审计/不可变回执后回滚，apply原子提交。当前正式控制策略不变；角色由human governance不可变回执保护，普通角色写入口不得改动。

命令（在项目根目录）：

```sh
JAVA=/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home/bin/java
"$JAVA" -cp "$(cat .local/pbac/standing-governance/classpath)" StandingPolicyGovernance prepare .local/pbac/standing-governance/plan.json bliu STANDING_POLICY_GOVERNANCE_20261022 LOCAL_IDEA_DEV:/Users/bliu/code/tiny-platform:tiny_web
"$JAVA" -cp "$(cat .local/pbac/standing-governance/classpath)" StandingPolicyGovernance verify-rollback .local/pbac/standing-governance/plan.json
"$JAVA" -cp "$(cat .local/pbac/standing-governance/classpath)" StandingPolicyGovernance apply .local/pbac/standing-governance/plan.json
```

专用永久撤销：同一冻结工具、原计划及停写排空条件，执行 `StandingPolicyGovernance revoke .local/pbac/standing-governance/plan.json`，禁用两角色、撤销两分配、写不可变生命周期回执。撤销后不允许重跑初始化恢复。保存冻结依赖和计划以保证撤销可执行。

验证要求：双方本人登录，实际策略页/读取可用，提案人与审批人分工及自身审批拒绝、近期认证和正式流程另验。不能只凭写入角色宣称闭环。普通角色授权的“正式平台治理审批员”负责角色审批，与此策略发布岗位是不同权限。
