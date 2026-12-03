# 正式常态策略治理授权（2026-10-22）

状态：离线完整回滚、正式来源提交、双方本人会话导航与读取、管理员提案及独立审批人正式发布已完成实际验收。

用户明确指定platform_admin（1481）为日常查看/提案负责人、platform_governance_reviewer（3289）为查看/独立审批负责人，包含必要导航，保留TOTP、审计和撤销能力；不复活旧临时来源。

## 实际提交

- 不可变provision回执：`b15989b5-6b41-481a-8de9-06b9fa07b7c8`。
- 提案岗位：角色4181（`policy-standing-b15989b5-proposer`），分配4248→1481；仅`platform:policy:propose`、`platform:policy:read`，条件绑定SUBJECT.id=1481。
- 审批岗位：角色4182（`policy-standing-b15989b5-reviewer`），分配4249→3289；仅`platform:policy:approve`、`platform:policy:read`，条件绑定SUBJECT.id=3289。
- 两份分配ACTIVE，start_time=2026-10-22 12:25:38上海时间、end_time=NULL，表示正式常态权益，非验收窗口。导航均仅MENU312（系统管理）及4411（策略发布），不扩大其他业务动作。
- 正式策略保持12；未插入提案或发布新版本。未修改用户资料、密码、TOTP材料或代签认证因子。
- 旧4170/4171/4177/4178须持续角色禁用、分配REVOKED且有永久撤销回执，工具在事务内强制核验。
- 普通角色/分配/条件控制面受human governance不可变回执保护；专用撤销命令见`scripts/platform/bootstrap/STANDING_POLICY_GOVERNANCE.md`。

## 验证与审计

边界测试检查精确本机部署、版本及摘要；完整实际事务验证包含两来源、条件、导航、审计、回执写入，专用撤销及重复撤销，再整体回滚。随后同一冻结计划apply提交。回滚生命周期回执数最终为0，正式来源保留ACTIVE。

冻结计划及运行依赖保存在`.local/pbac/standing-governance/`（本机证据，不提交秘密）；操作者bliu、专用票据STANDING_POLICY_GOVERNANCE_20261022，绑定tiny_web、服务器UUID、本机IDEA部署标识及实际Java与运行依赖摘要。

实际发布命令继续使用原始认证、当前来源及原提案证明，常态分配不延长TOTP或原认证有效期。详见下述在线证据。

## 恢复后的真实在线验收

用户完成双方密码/TOTP后，已通过现有Chrome（platform_admin）和内置浏览器（platform_governance_reviewer）核验。原命名Playwright浏览器已不存在，没有将旧会话假定为仍有效。

- 两个实际页面均可读取策略列表和详情，系统管理下均有“策略发布”。管理员显示候选文档/提交表单，审批人无提交表单。
- 管理员以正式12版可见详情为基线，仅将epoch改为13后提交；正式POST返回201。提案：`d6f841fc-b2f5-46d5-aaa0-df03606acde6`；baseEpoch=12；proposedBy=1481；摘要：`1a9c16d836f1fffe36438e732621e63454900307365a9e4689b9ca83942a894e`。
- 管理员审阅自己的PENDING提案，没有批准按钮；独立审批人读取相同提案及摘要，有“批准并发布已审阅版本”按钮，无提交按钮。这是实际页面投影验证，未将隐藏按钮外推成反向写API的403证据。
- 审批人通过页面批准；数据库核验status=APPLIED、approved_by=3289、approved_epoch=13，当前策略头为13。正式发布未绕过原始认证、来源证明和独立审批。
- 完整文档逐字段比较，唯一差异为`/release/epoch:12→13`，596条策略及平台约束全部一致。MySQL直接JSON等值比较曾返回false，随后以完整解码对象递归比较核实，不能把该SQL表达式作为语义差异结论。
- 常态角色4181/4182保持enabled=true，分配4248/4249为ACTIVE且end_time=NULL；旧4177/4178保持禁用/REVOKED。正式初始化审计STANDING_POLICY_GOVERNANCE_PROVISION恰好1条。专用撤销及重放已在提交前完整事务回滚中实际执行，当前正式授权没有被撤销。
- 截图：`output/playwright/standing-policy-admin-20261022.png`、`output/playwright/standing-policy-reviewer-published-20261022.png`。
- 本机差异证据：`.local/pbac/standing-governance/release-diff.json`；冻结计划、类文件、运行classpath须保留供以后专用永久撤销使用。

本次不修改管理员/审批人资料、密码或TOTP材料，不恢复旧临时来源。历史撤权验收中的“版本仍12”是当时的基线，本次常态治理双人流程验收后当前版本正式为13。

## 常态职责交叉写接口验收与拒绝顺序修复（2026-10-22）

用户要求保留正式授权，直接验证管理员不能批准、审批人不能提案，前后无新增提案且版本仍13。开始时基线提案4条、发布13条/头13，角色4181/4182均启用、分配ACTIVE且无end_time。

首次实际请求（双方当前用户接口200，实际1481/3289，携带正常CSRF）：

- 管理员POST `/platform/policies/proposals/d6f841fc-b2f5-46d5-aaa0-df03606acde6/approve`，正确摘要，实际返回409版本冲突（requestId `eb0c92141a174b6a87cb05c0b2e59e2e`），未将此误记为权限403。
- 审批人POST `/platform/policies/proposals`，expectedEpoch=13、候选14仅递增epoch，返回403（requestId `7af20e7a89c74222a97ecbaefe47197c`）。

原因：批准方法先以READ读取提案，再进入发布器版本检查，APPROVE来源校验在后，导致无审批权限的人先收到版本冲突。修复在批准详情读取的同一持锁事务内先验证当前APPROVE来源与控制策略，再保持原READ要求；最终发布事务仍重新校验双方原始证据、当前来源、版本及独立性，未弱化TOTP或审计。

新增`PolicyApprovalAuthorizationOrderTest`两例（既有提案ID及不存在提案ID）：无审批来源时先抛AccessDenied，不读取提案、不进入发布，并记录policy-release.approve DENY。两例通过，既有PolicyPublicationTest七例通过，Maven BUILD SUCCESS。没有运行会创建/删除隔离数据库的IT。

已通过IDEA现有dev DEBUG重启加载修复，随后由本人重新完成双方认证并取得下述最终403证据。初轮响应证据：`.local/pbac/standing-governance/cross-write-initial.json`。

### 修复后实际直接写接口复验结果

两次调用均复用各自浏览器HttpOnly Session、读取正常CSRF令牌后直接POST；没有修改页面、Cookie、认证材料或正式授权。

- 管理员当前身份接口200、主体1481；POST `/platform/policies/proposals/d6f841fc-b2f5-46d5-aaa0-df03606acde6/approve`，携带原提案正确摘要，返回**403 Forbidden**。requestId：`017c866dc92e41fda9c8aa6532f1c59d`。
- 审批人当前身份接口200、主体3289；POST `/platform/policies/proposals`，expectedEpoch=13，文档仅epoch=14、其余与13版相同，返回**403 Forbidden**。requestId：`e37a85e21bcd4b3d9286c68bd54b0d17`。
- 批准使用已有APPLIED提案，未为本轮新增PENDING提案。修复后的审批来源预检查在提案加载/版本检查之前执行；配合回归测试证明403不再由先前409的状态路径替代。未声称执行了新PENDING提案的批准测试。
- 首轮测试前与最终测试后基线文件逐字节cmp一致：提案数量4，按ID排序的ID/状态/摘要集合SHA-256为`8ec3fc299bd67affa2a51f06fd2f918ab535af2970876d9fc2bf253820fa47a8`；发布记录13条，最高及当前头epoch=13，版本/摘要集合SHA-256为`fc8b27b7793866d9697d248aba4260ac59833c4eaab4d921e6fabb170a5ea494`。没有新增提案、状态变化或发布版本。
- 角色4181/4182仍enabled=true，分别绑定1481/3289，分配ACTIVE且end_time=NULL；本轮保留正式常态授权，未重新授权、撤销或修改账号。
- 本机证据：`.local/pbac/standing-governance/cross-write-before.txt`、`cross-write-after-final.txt`、`cross-write-final.json`。仅包含状态、摘要和请求ID，不保存Cookie或CSRF值。

本项“管理员不能批准、审批人不能提案”的直接写接口403验证已完成，拒绝顺序缺陷已修复；9项定向测试和真实IDEA DEBUG复验通过。

## 近期TOTP过期写入保护补齐（2026-10-22，已验证）

用户要求验证近期TOTP过期时提案与审批被拒绝，版本保持13且保留常态来源。基线：4条提案、13条发布、头13，角色4181/4182启用且分配ACTIVE、end_time=NULL。

检查发现：此前原始凭据校验和风险事实提供器虽存在，控制策略及来源条件仅限制主体，未强制所有提案/审批写操作满足5分钟TOTP；因此此前“保留TOTP”不能外推为已证明近期过期拒绝。未向旧实现发送可能成功创建新提案的有效请求。

补齐：在真实原始凭据与当前动作来源核验后，PROPOSE/APPROVE强制读取该主体GLOBAL/FACTOR_TOTP原验证时间。缺少、未来时间、达到或超过原验证时间+5分钟均抛RecentTotpRequired；响应428、code=RECENT_TOTP_REQUIRED。READ不新增近期认证要求；缺少对应业务来源仍先403。提案截止及提交前复验、独立审批重验均受原TOTP截止限制，读取/刷新不能制造近期性。

定向Maven测试17项通过：近期TOTP4、428响应1、HTTP元数据3、审批顺序2、既有策略发布7。没有操作账号、凭据、常态授权或发布策略。已在现有IDEA dev DEBUG重启加载，并完成下述自然过期真实HTTP验证。


### 自然过期真实写接口结果

2026-10-22上海时间23:29:51及23:30:02，分别使用Chrome管理员和内置浏览器审批人的真实HttpOnly Session及正常CSRF直接调用。双方最近登录时间分别为23:24:12及23:24:23；等待期间未重新验证TOTP、未改动认证时间或Cookie。调用前各自`/sys/users/current`均200，主体分别1481、3289。

- 管理员POST `/platform/policies/proposals`：expectedEpoch=13，候选文档仅将已发布内容epoch改为14，返回**428**、`RECENT_TOTP_REQUIRED`。requestId：`669f71b0216141d6ad8e5a99f076e37c`。
- 审批人POST `/platform/policies/proposals/d6f841fc-b2f5-46d5-aaa0-df03606acde6/approve`：携带原正确摘要，返回**428**、`RECENT_TOTP_REQUIRED`。requestId：`438166a0ba4840188cf29b0503a7803f`。
- 审批使用已有APPLIED提案，近期认证预检查先于提案加载及版本状态检查；本轮没有新建PENDING提案，不能外推为新PENDING提案的完整审批流程验证。此前正式12→13双人发布验收单独保留。
- 测试前后数据库基线逐字节cmp一致：提案仍4条，ID/状态/摘要集合SHA-256仍`8ec3fc299bd67affa2a51f06fd2f918ab535af2970876d9fc2bf253820fa47a8`；发布仍13条、最高及当前头13，版本/摘要集合SHA-256仍`fc8b27b7793866d9697d248aba4260ac59833c4eaab4d921e6fabb170a5ea494`。
- 正式角色4181/4182仍启用、绑定1481/3289、分配ACTIVE且end_time=NULL。本轮没有重新授权、撤权或修改账号；仅保留必要请求和拒绝审计。
- 本机证据：`.local/pbac/standing-governance/expired-totp-before.txt`、`expired-totp-after.txt`、`expired-totp-final.json`。不保存Cookie或CSRF值。

结论：近期认证过期的提案和审批真实写接口拒绝验证通过；响应428用于要求近期TOTP，与职责越权403、未登录401区分。17项定向测试及真实dev HTTP复验通过，版本保持13，正式常态授权保留。
