# 授权执行与资源二次验证配置一致性修复

2026-10-31，sb4 工作区。承接 `../authorization-review-20261031/README.md` 的 A1、A2（交互增删改）与 A5 分类问题；不是全系统授权安全验收。

## 实施范围

- 头像与演示数据适配器构造时必须接收 `OperationVerification.Gate`，正式 Spring 装配传入同一个 `NativeOperationVerification`。局部认证事实提供器仍负责原始凭据事实及事务围栏，但不再默认遗漏资源配置 Gate。业务 ALLOW 后、业务回调及提交检查前执行附加验证，验证不能代替业务授权。
- 演示数据普通 create/update/delete/clear 及确认阶段移除固定近期 TOTP 调用。确认单保留自身五分钟生命周期、原始认证/来源截止点、CAS、输入摘要、实际对象 PEP 与回执；普通操作不因登录 TOTP 恰好临界过期而缩短确认单期限。
- **后台生成协议保持独立**：生成提交、原始有限委托、Worker、重试的既有 TOTP/同意期限校验保留，并明确命名为 generation 校验。其签名凭据与有限委托未迁移为交互 Session 回执；新增接线不会允许后台伪造交互二次验证。该部分不宣称已取消固定要求，也未作真实生成写入验收。
- `GrantConditionContainment.mayBeUnrestricted` 统一分类直接授权、工作流快照及委派授权的 `proposedUnrestricted`。主体条件、环境条件、作用域字段、同属性自比较不能单独证明对象范围受限；未知表达式及无法证明的并集按可能全范围处理，不能凭 UNKNOWN 被编码成 false 通过受限授权策略。独立逐角色/逐权限授予 PEP 保留，不从业务使用权推导授予权。
- 此分类不是完整的集合包含证明。原工作流转授仍保留 `covered` 的独立来源包含检查；本轮未新增任意委托范围配置模型，也未通过真实授权写入证明所有自定义管理策略安全。

## 自动化证据

Java 21，顺序执行 `mvn -pl tiny-platform-boot -am -Dtest=GrantConditionContainmentTest,OperationVerificationExecutionTest,NativeOperationVerificationTest,NativeAvatarPreviewEvidenceTest,GrantConditionSourceActivationTest,NativeAvatarAuthorityVerificationTest,NativeDemoUsageAuthorityVerificationTest,NativeDemoPreparedExpiryTest -Dsurefire.failIfNoSpecifiedTests=false test`。

26 项、8 个类通过；详见 `tests.log`。覆盖局部 Gate 接线、最终 PEP 拒绝与回调隔离、OFF/PASSWORD、错误方式/修订/凭据/过期回执、原始因子时间、临界 TOTP 对普通确认单无影响、原始来源期限仍有效、生成协议仍拒绝缺失证据、范围误分类及并集保守判断。新增局部接线测试使用真实 PEP、明确测试 Gate 和内存策略，不接数据库，不等同于全部业务 HTTP 验收。

前端 5 个定向文件、39 项通过，详见 `ui-tests.log`：通用验证 Host、工具、资源表单、草稿保留与验证后手动提交。前端本轮未改代码。退休机制守卫通过，见 `legacy-guard.log`。

## 本机实际验收

原 IDEA TinyPlatformBootApplication dev DEBUG，PID 10531；正常 npm run dev，5173；实际 tiny_web，服务器 UUID `dc67ad14-9914-11f0-8286-9863279b9310`，策略版本 15。原始启动证据见 `actual-runtime.json`。

管理员 1481 通过现有密码会话登录，沿原允许暂不绑定验证器的正常选项进入，未绑定 TOTP、未修改账号。仅临时修改 `platform:user:avatar:read` 的附加验证配置，不上传或删除头像，不改变业务授权。

- 原配置未登记（revision 0、OFF）；头像读取 204（当前无头像）。配置原始列表见 `config-before.tsv`。
- 正式配置接口 `/sys/api-endpoints/21918/operation-verification` 保存 PASSWORD/60 秒 200；局部头像读取返回 428 / OPERATION_VERIFICATION_REQUIRED。证据 `live-enable-and-reject.txt`。
- 独立密码挑战及验证 200，返回 manualResubmitRequired=true；再次手动读取 204。证据 `live-verification.txt`、`live-manual-read.txt`。未自动重放业务命令。
- 首次恢复前的读取发生在 60 秒内，仍为 204；此结果**不能**用作自然过期拒绝证据。已恢复 OFF，revision 2，见 `live-expiry-and-restore.txt`。随后以 PASSWORD/30 秒重新进行自然过期验证，见后续证据。

配置恢复以当前修订号 CAS 保存，原未登记状态等效恢复为 OFF/空方式/0 秒，保留正式配置修订及审计行，不直接删库中配置记录。未写角色授权、未发布策略、未修改账号。最终状态见 `config-after.tsv`、`account-and-policy-final.tsv`。

## 实际验收限制

演示数据真实增删改尚未执行；不为验收新增业务权限。授予范围改动通过领域及已有来源激活回归验证，未提交真实增权命令。实际页面曾因后台当前用户请求 500 跳转 503，日志同时存在断连处理异常；不据此认定为本轮二次验证缺陷，也不宣称已修复，页面恢复及截图单独记录。A3 整域锁与 A4 账号编辑能力投影不在本轮范围。

## 最终回执

PASSWORD/30 秒验证于 10:36:38 完成，10:37:57 手动读取返回 428 / OPERATION_VERIFICATION_REQUIRED（revision 3）；正式恢复保存 200，回读 revision 4、required=false、methods=[]、maxAgeSeconds=0，头像读取恢复 204。见 `live-natural-expiry-and-final-restore.txt`。新增的关闭配置行及其修订/审计保留，原四行配置未改变。

实际资源页 `/system/resource/api-endpoints` 已重新打开，精确查询 current-avatar-read 后，通过“更多操作→二次验证配置”打开抽屉，自动加载显示未启用、两项验证方式未勾选、有效期为空。截图 `config-restored.png`。页面曾出现的503未单独修复；恢复后当前用户接口200、资源列表及配置读取200。

演示数据只读探测 `/demo/export-usage?page=0&size=1` 返回500，后端原因为 `JdbcPlatformRoleGrantFence.SourceRejected: No current platform authority source`。因此真实演示CRUD验收受现有正式业务授权限制，未尝试补权或提交数据；该拒绝映射为500也是既有错误处理缺口，本轮不宣称已闭环。授予范围的真实新增/撤销写入未做，避免产生业务授权变更。上述限制与通过的头像 Gate 实际验收分别记账。

后续：演示数据无来源500已在 `../demo-authorization-source-20261031/README.md` 完成修复及真实403核验。仍未授予演示业务能力，正向CRUD验收限制保留。

## 后续当前状态

后续后台收敛：固定生成/导出/委托TOTP门禁已转为资源配置及签名独立回执重验，保留有限委托和真实原始凭据。演示生成及清理真实验收见`../grant-and-generation-closure-20261031/README.md`，以上“后台生成协议保持固定TOTP”仅为本记录当时边界。
