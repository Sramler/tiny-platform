# 全动作授权：当前证据与剩余事项

更新：2026-11-10。沿用原本机 dev、Vite 和 tiny_web。策略 epoch **17**，操作配置修订 **6**。当前事实以下述回执为准；历史记录中的 1181 条未审、字典页签缺选择及旧启动 PID 不再代表当前状态。工作区未提交，测试以源码指纹绑定，不称为交付 SHA 全绿。

## 本轮已核对结果

- **API 契约全量核查**：525 个安装执行点中 456 个已核对完整 HTTP 执行契约。1607 条启用 API 行为 1585 条 REVIEWED、2 条认证协议、20 条非运行模板；未审和配置不一致均为 0。69 个无独立 HTTP 契约的内部/其他执行点单列，不算 HTTP 漏项。见[最新只读回读](full-entry-contract-after-513.json)与[范围说明](full-entry-contract-scope-review.md)。这证明登记、复合动作及载体配置一致，不代表每个动作都执行了真实增删改、异步或撤权验收。
- **复合接口修复**：512 正式迁移修复确认的 72 条 API / 120 项访问要求，保留原主键、分组、否定和既有授权；511 保存行政处置不可变回执。两项已由原 dev 的真实 SpringLiquibase 执行，见[启动记录](full-goal-final-restart.json)。此前 509 密码重置的复合要求和页面错误配置拒绝仍见[历史实施](next-continuation.md)。
- **字典页签**：角色 1040 通过正式展示编辑器增加既有 9435、9436、9437 三项选择，修订 25→26，未增加业务权、条件或成员。三个实际页签和四个读取接口均通过；最终重启后再次打开三页签，截图见[最终证据索引](finite-disposition-final-evidence.json)。见[验收](dictionary-display-repair.md)、[HTTP/UI 证据](dictionary-display-repair.json)及[保护对账](dictionary-display-protected-after.json)。
- **锁范围收敛**：来源围栏限当前主体闭包，资源查询锁返回对象，角色约束、组织、编号及工作流查询锁直接相关行或受影响拓扑；保留锁后当前读、对象鉴权、提交前复核及必要写入锚点。423 项定向回归通过，其中真实 MySQL 12 项按非空/空结果分别记账；实际工作流 Session 读取通过，部署列表 PLATFORM 准入403保持。见[锁范围验收与边界](full-goal-lock-review.md)。
- **受限编辑与拒绝草稿**：按钮/API 仅编辑、范围内保存、越界403、撤编辑后旧会话写403且独立查看200及正式清理已有[总验收](../README.md)。API 错执行契约配置400、独立回读不变、草稿保留和重新加载清理见[页面证据](next-continuation-ui.json)。

## 916 / 920 有限处置

用户批准仅管理员1481对916、920的第1次执行、epoch1放弃结果并保留占用，由3289独立审批，完成撤销。独立行政动作不借物理 TERMINATE 的历史来源，不接受原结果、不释放占用、不终止进程。

513/514 已真实执行：动作配置修订6、有限分配申请持久绝对截止；[迁移回读](finite-migration-readback.json)保存版本和回执摘要。准备后首次正式窗口为 **00:49:39—01:19:39（上海时间）**，恢复执行不得重新计时。

首次[执行回执](finite-disposition-20261110004937_A6F6CB58.json)中，GRANT31由3289独立批准，916返回200并保存回执3；随后原命令重放因空链字段序列化缺陷返回409。程序立即批准REVOKE32、清空来源并停用4201，未继续操作920。修复仅归一明确可空字段，必要字段缺失及非空漂移仍拒绝，见[字段对照](disposition-replay-field-review.json)及[51项回归](disposition-replay-test-receipt.json)。

[原窗口恢复验收](finite-disposition-20261110010459_7A8ABAB7.json)已完成：新角色4202/来源52215/分配4263经过GRANT33独立审批，截止仍为01:19:39。916完整原命令重放200、仍为回执3且不新增写入；920保存及幂等重放均200、唯一回执4。两个实例最终为BLOCKED / RESULT_DISCARDED_OCCUPANCY_RETAINED，nextRetry为空；原结果、租约、回调摘要、RUNNING状态及executionActive=1保持。

REVOKE34由3289独立批准，**01:05:08** 完成清理，角色4202停用；4201旧来源未复活。原登录Session读取本人仍200，再提交916/920原命令均403。两角色的分配、业务绑定、来源、导航、继承及待批申请均0。见[最终只读对账](finite-disposition-final-readback.json)、[既有账号与授权保护](finite-protected-after-final-cleanup.json)及[完整实施记录](finite-disposition-implementation.md)。一次性执行脚本已退休，成功回执缺失或变更也拒绝重新执行。

实际审批列表已展示两轮相同截止及撤销：[截图](../../../../output/playwright/finite-approval-final-cleanup-20261110.png)。撤销后两实例摘要、字典展示投影、API列表均200，见[HTTP回读](finite-post-cleanup-http.json)。当前管理员的调度页签展示未覆盖新处置按钮，本次未额外补读权或导航，因此不宣称真实调度按钮操作已验收；行政处置实际HTTP和组件交互证据分别记账。

## 验证与保护

- [有限处置定向回归](finite-final-test-receipt.json)：后端114项通过，另有513生产DML事务回滚1项、23表行摘要恢复；前端83项及类型检查通过。幂等修复后新增定向批次51项、执行脚本退休后29项离线回归均通过，不将重跑批次累加为覆盖总数。
- [锁与契约门禁](full-goal-final-test-receipt.json)：44类423项通过，含真实库只读/回滚案例；它与其他批次重叠，不累加。
- 原dev最终PID8863于01:00:33启动，Liquibase确认已最新，见[启动回执](disposition-replay-restart.json)。
- 正式结构迁移、审批和不可变审计保留。用户仅批准两实例有限来源；已有账号、原角色业务权和原委托均不改变，16份专用调度任务保持停用及关闭自动调度。

## 尚未外推的边界

本批不证明全产品所有动作的真实生命周期、主集群多节点撤权、全部异步协议或任意容量下并发竞争；工作流七个空作用域案例不算非空行锁证明。916/920的物理退出及占用释放明确不在本次行政处置范围内。

[逐动作索引](current-evidence-index.json)及[可筛选表](current-evidence-index.tsv)仍保留生成时的历史结构/响应快照，不能用其旧数量覆盖本页最新契约回读，也不能把HTTP观察数量当成完整业务验收。原[API核查工作单](full-entry-contract-review.md)保留初始清单，当前结论以最新回读为准。
