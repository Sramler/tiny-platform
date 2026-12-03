# 专用受限身份验收与清理回执

2026-11-10，run `20261110130107_eb92`。本轮获准的专用测试已执行并清理；不代表六项整体、全部业务字段或后台真实运行验收已完成。正式环境与迁移见 [最终启动回执](startup-final.json)，尚缺边界见 [交叉核验](remaining-boundaries.md)。

## 对象与固定窗口

- 操作者 1481、独立审批人 3289，均沿用既有正式授权。新测试账号 **3307**，空角色 **4203 / 4204**，唯一业务记录 **12**，产品码 `RV20261031DEMOAUTH`。
- 开始 **21:01:07**；首轮 A/A2 到期 **21:11:07**；替代 B 到期 **21:26:07**；总清理截止 **21:31:07**（上海）。没有因重试、审批或重新访问页面延长。
- 账号密码只用于正常认证，不写验收文件；没有修改管理员、审批人或历史来源。未增加授予权、删除权、生成/导出权或后台工作负载权。
- [授权许可](restricted-authorization-approval.json)、[完整请求日志及回执](restricted-lifecycle-journal.json)、[已观察内容汇总](restricted-observations.json)。汇总明确是观察记录，不冒充原始网络抓包。

## 实际结果

| 场景 | 结果与边界 |
| --- | --- |
| 真页面新增 | T 正常登录、通过可选的“暂不设置”继续，不改登录 MFA。实际表单 prepare/commit 均 200，命令 b3f14c78-12d7-4750-b492-501296d27d92，D12/rev1。请求仅11个必填键，不隐式附带可选字段。本轮没有独立捕获未选字段落库全部为null的证据，不作该声明。 |
| 仅描述字段可写 | 正式 HTTP 将 update 限定 T∧D∧CODE∧PLATFORM，仅 writable description。T 保存 description 返回200/rev3；同一命令结果GET为APPLIED。记录rev2是管理员以既有权限为同一行设置无效 apiKey 标记，非T获得该写权。 |
| 不适用来源不贡献字段 | R2 read 条件 billable=false，而D为true：apiKey不返回。改为true后仅多返回固定无效标记；清除R2来源后该字段再次消失。主R的行范围不变，未给T apiKey写权。 |
| 字段越界拒绝 | 正常浏览器Session发送 apiKey prepare，403明确为“Field is not accessible: apiKey”，未commit；不是把任意403当字段校验成功。[原始工具结果](restricted-field-denial.txt)。此步骤是接口调用，不是点击页面表单。 |
| 撤销编辑，保留读取 | 清除R的update来源后，原T会话新prepare和旧update结果查询均403；独立read200，D仍rev3。真页面列表仅查看，抽屉仅获准字段、均只读，无保存/编辑。 |
| 首轮自然到期 | 21:11:07之后原T读取403；当时4264/4265物理行仍在、账号有效、D仍存在。[到期只读回执](restricted-db-naturally-expired.json)。随后才正式撤销。 |
| 申请人不能自批 | 请求35由1481自批返回403“申请人不能审批自己的申请”；3289独立确认条件报告并批准，不给1481补审批权。 |
| 精确撤销不会删替代来源 | 37/38仅撤销4264/4265世代1。39建立新的4266世代1。重放37为200原APPLIED回执，B完整行前后相同；再用旧4264预检409“来源已变化或已撤销”，没有按roleId误删B。 |
| 预览结果自然过期 | 管理员对同一D准备但未提交的命令12272d84-b248-46f9-b9a3-d03df8d7cf5f，期限前GET为200/UNKNOWN，期限后为200/NOT_APPLIED_FINAL；再提交原命令403 authority expired，D保持rev3。成功命令另有APPLIED证据。没有伪造断网或把管理员结果查询当受限T证据。 |
| 最后撤权 | 请求40精确撤销B=4266/1，21:20:29 APPLIED。删除数据前，原T的current接口200且roles为空，D读取403；数据库仍显示账号启用、D一行，证明拒绝来自撤权而非账号或数据删除。 |

字段与固定前置配置：首份草稿把主体/作用域条件重复加到已由功能目录固定的dataset前置，正式接口400拒绝，未写入；空角色的分配预检也不可确认。修正为当前目录声明的精确dataset固定前置，业务行仍保留T/D/CODE/PLATFORM条件后，正式原子保存成功。没有绕开后端检查或增加动作。审阅正文、回读见 [initial](fixed-stage-initial/reviewed-draft.json)、[row](fixed-stage-row/reviewed-draft.json)、[read-only](fixed-stage-read-only/reviewed-draft.json)。

## 审批与清理

| 请求 | 行为 | 精确分配 | 最终状态 |
| --- | --- | --- | --- |
| 35 | 首轮授予R | 4264 / 1 | APPLIED，已由37撤销 |
| 36 | 首轮授予R2 | 4265 / 1 | APPLIED，已由38撤销 |
| 37 | 撤销已到期A | 4264 / 1 | APPLIED |
| 38 | 撤销已到期A2 | 4265 / 1 | APPLIED |
| 39 | 新的只读替代分配B | 4266 / 1 | APPLIED，已由40撤销 |
| 40 | 撤销B | 4266 / 1 | APPLIED |

所有申请由1481提交、3289独立批准；使用正常Session/CSRF及正式HTTP流程。当前申请/批准展示入口未获本轮补权，**不声称已点击实际审批页面按钮**。

**21:21:31 正式HTTP清理完成，21:22:03 独立数据库复查通过，早于截止。**

- 3307软删除、禁用、revision2；旧Session current返回401/token_revoked。
- 4203/4204已停用；分配、业务绑定、展示选择、条件及当前授权来源均为0；无本轮PENDING申请。
- D12正式删除命令 `c408f95c-49ae-4461-b275-a3afeb9e38cd`，回执rev4，仅影响12；固定产品码记录数恢复0。
- [最终数据库回执](restricted-db-final.json) `clean=true`。这包含全部已观察RPids52216–52220，不只查询当前可见候选。
- [既有行对账](restricted-protected-existing-after.json)：九张受保护表均 `changedOrMissingPreexistingRows=0`。新留存2个停用角色、1个软删除账号及10份授权回执；审批和业务命令审计按设计保留，没有删除历史制造零差异。
- [最后阶段正式接口响应](restricted-final-http.jsonl)、[软删除后旧会话](restricted-after-soft-delete.json)。JSONL保留一次本地正文不匹配保护错误；之后的精确正文才实际HTTP409，二者不混淆。

## 页面与未验证范围

- [受限只读详情截图](../../../output/playwright/authorization-six-items-20261110/restricted-read-only-view.png)：实际查看入口及字段内容已人工复核。
- [自然到期页面截图](../../../output/playwright/authorization-six-items-20261110/restricted-naturally-expired.png)：配合到期HTTP403和数据库回执使用。
- 本轮受限description修改、字段负例和角色配置保存是HTTP验收；实际页面证据是创建和撤编辑后的只读查看。此前管理员真页面403保草稿、手动CRUD及清理见主README，不能混写成受限T的页面操作。
- 未执行受限T的可选创建字段表单拒绝、刷新UNKNOWN后的页面恢复、真实审批页发起/批准、两条非空记录隔离、TENANT/导出/多节点、后台有效原委托运行。这些不能由已通过的组件测试代替。

