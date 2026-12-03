# 新一轮有限验收审阅方案（未授权、未执行）

旧4254/4255及旧窗口已关闭。本方案不使用旧角色、旧分配、旧来源、旧准备命令或旧批准。

## 待用户明确批准的范围

- 主体固定：1481提案及执行，3289独立审批；不修改两者账号或现有角色。
- 正式创建两个新的空测试角色。管理员角色仅本轮原用户generate、workload-source read/propose/revoke；审批人角色仅read/approve，附对应必要展示父链，不添加策略发布或角色审批的新业务权。
- 仅PLATFORM、工作负载demo-generator、产品RV20261031DEMOAUTH、一个generate命令、最多两行。
- 首次generate授权写入前开始固定30分钟；所有分配和新服务来源截止同一时刻，不续期、不补第二任务，不因失败重置。
- 原用户generate限定产品及selectedCount<=2。服务generate/create及fail/expire/cleanup只绑定该正式prepare返回的job、产品、行ID范围及摘要；propose/approve同时具有同一来源BOUNDED授予上限。
- 成功或失败后精确撤销分配、清空新角色权限和展示、停用保留审计；新服务来源永久撤销。测试业务行通过正式业务清理接口删除，禁止直删库；已有审计/准备记录保留。

## 执行前条件

1. 用户新许可归档为独立approval.json，status=APPROVED且userApprovalReference指向本次明确许可。scope必须精确等于Console.approved_scope()，runId为全新UUID；DRAFT不能启动。
2. 新证据目录不得存在journal；使用Console.new_approved_run，而非旧历史resume方法。正式核对两主体、当前授予上限、权限ID及展示父链。两新角色必须由本run的201创建回执产生。
3. 全部DTO及准备摘要部署、审批提交期限修复已加载；先验证脚本测试、服务健康及登录会话，再固定时钟。
4. 已核验现有删除权：见existing-delete-authority-readback.json。1040启用、1481的分配4212 ACTIVE且无到期；22029绑定52161的正式来源及回执、条件和世代均一致，范围仅1481/PLATFORM/RV20261031DEMOAUTH。HTTP读取200由root核对。生成后仍需读取实际修订号，走正式prepare/delete及commit，不可凭该预检跳过最终鉴权。对应DTO契约已由独立worker核对，见末节本地测试证据。

## 一次性顺序

1. 创建两空角色并读回无权限、无导航；此时尚不计时。
2. begin_generation：在首个授权写入前固定截止。正式保存管理员generate条件，独立审批分配，记录确切assignmentId/revision。
3. prepare_generation仅一次。用bind_formal_generation_plan绑定原HTTP generationPlan，不接受外部job/hash、不读取DB正文。检查原command、产品、请求数量、行范围、内部inputHash/definitionHash、公共inputHash/sourceHash、原prepare期限。
4. 基于同一plan保存两新角色治理条件、同源BOUNDED上限及必要导航；独立审批审批人分配。任何错误停止正向阶段并精确清理，不能再prepare另一job。
5. 读取当前headRevision，1481正式提案；3289读取并批准同一definitionSha256/headRevision。新凭据摘要由服务端绑定部署认证，不由客户端提供。
6. 原prepare有效期内（300秒内）且新来源startsAt已到，手动提交原preview/command。不得自动重放。回读job/结果和两行仅作实际证据；失败不冒称完整成功。
7. 先完成业务行/任务正式清理，再撤销新服务来源、精确撤销本轮两分配、清空导航/权限并停用角色。无分配角色使用新鲜权威零关系证据清理，不伪造撤销审批。
8. 到期后仅允许本轮精确撤销清理，不再新增/延长。只读DB最终核对角色/分配/来源/业务行及策略版本，记录真实保留审计。

## 操作器与当前状态

操作器：../finite-20261117/formal_console.py；测试：../finite-20261117/test_formal_console.py。新路径只复用代码，不改旧journal或结果证据。新run API不创建任何实际授权，导入和测试不发HTTP。

方案和DTO交叉核查已完成，新窗口许可已在聊天中请求、尚未收到回复。未创建新角色、未开启计时、未调用本轮实际写接口。旧call_29585许可对应4254/4255已关闭，不可用于新窗口。

## 结果回读和清理工具核查（11月17日，只准备）

操作器已补generation_status()（仅原job），read_generated_row(id)（仅原预留行范围及产品），prepare_row_delete(id)与commit_row_delete(id)。普通删除要求当前回读PUBLISHED，以现行修订号构造input.targets单行，复用已有delete授权；prepare不会自动commit，commit不自动重放。到期后仍可尝试精确业务补偿，服务器最终鉴权独立执行。

产品没有delete命令结果GET：NativeDemoUsageController仅公开create/update的commands/result。删除后回读拒绝不能独自证明删除成功，须结合原commit回执及只读数据库精确行不存在对账。网络结果不明时禁止重放，保持unresolved并先对账。

FAILED/EXPIRED私有暂存行不能借普通delete清理。JdbcNativeDemoGenerationWorker.execute在异常时调用正式technical.fail/cleanup；NativeDemoGenerationLifecycle.poll负责失败/过期及失租约恢复清理。操作器仅回读，不能伪造physicalOwner/epoch或调用内部bean。必须在有限来源尚有效时确认这些正式清理完成再撤销；若窗口到期仍有暂存残留，记录准确残留，停止正向执行，不延长或复活来源，也不把清理记为成功。需要新的正式处置许可时另行提出。

21项操作器测试通过，含到期后仅精确删除补偿、当前revision、prepare不自动提交、二次commit拒绝、越行范围及FAILED普通删除拒绝。未调用HTTP，未产生新授权。

## 清理异常交叉核查（11月17日，本地测试）

独立核对生产DTO后，操作器清理预览校验原命令、UUID、摘要、策略版本及期限；成功删除回执核对唯一目标行和revision递增。状态读取失败不复用旧PUBLISHED。500、传输异常及不匹配的200均保留unresolved和一次提交标记，禁止重放或继续写入，但允许只读核对。根代理执行 `python3 -m unittest discover -s docs/acceptance/workload-source-governance-20261116/finite-20261117 -p 'test_formal_console*.py'`：26项通过，其中未知结果测试含3个子场景。该结果仅证明验收工具的本地契约，不是实际后台、实际删除或产品全链路通过；本次未调用写接口、未开启新窗口。
