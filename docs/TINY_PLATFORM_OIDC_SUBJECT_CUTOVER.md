# OIDC 用户标识首次开通与历史补录

同一个发行者下，每个统一账号有一份长期有效的公开标识 `sub`。接入应用按 `iss` 和 `sub` 识别账号。发行者必须保留曾经发给应用的确切值，包括大小写。改名、账号停用和令牌到期都不会给该标识释放再分配的机会。

## 选择开通方式

| 部署情形 | 所需证据与处置 |
| --- | --- |
| 升级已有发行者，本机留有完整签发回执 | 迁移 614 对照原授权中的稳定账号 ID、注册客户端、令牌及持久化声明，自动保留原标识。同一账号存在互相冲突的旧标识时，迁移失败并报告待查的授权记录 ID。 |
| 本机回执缺失，接入应用或独立归档可找回原绑定 | 在变更单记录准确的发行者、原标识、当时的统一账号 ID 及可复核的对应证据。用 `REVIEWED_BINDING` 补录这笔绑定。 |
| 既有发行者，能证实单个存量账号此前从未取得该发行者的标识 | 用 `FIRST_ACCOUNT` 登记该账号，并在变更单中固定一个新 UUID。其他存量账号继续分别判定。 |
| 发行者首次对外启用，包括首次部署时已经创建的种子账号 | 用 `FIRST_ISSUER` 登记得到确认的发行者。该发行者下的账号在首次通过认证并获得用户令牌时，分别取得自己的 UUID。 |

升级时应先使旧版本停止发证，再运行 614 和受审的部署变更，最后启用新版发证。614 记录迁移时已存在的最大用户 ID，通过正式创建流程产生的后续账号可在首次签发时分配 UUID。对于存量账号，若本机授权记录曾被清理、接入应用还未核实，发证会返回 `invalid_grant`。账号能登录工作台、同意过某个客户端或当前用户名相同，都不能补足旧标识的证据。

## 首次部署示例

在发行者所有者确认该地址首次投入使用、从未有接入应用为它保存账号绑定后，把如下 `changeSet` 放入该环境受版本管理的 Liquibase 变更文件。将该文件按顺序包含在项目主变更文件之后。示例地址、变更编号、作者应替换为本环境经过审核的值。发行者值需与实际签发的 `iss` 完全一致，包括路径和尾部斜杠。

```xml
<changeSet id="register-first-issuer-CHG-123" author="identity-operations">
    <customChange class="com.tiny.platform.migration.OidcSubjectBindingMigration">
        <param name="mode" value="FIRST_ISSUER"/>
        <param name="issuer" value="https://login.example.test"/>
        <param name="evidenceRef" value="CHG-123"/>
    </customChange>
</changeSet>
```

审核通过后由部署的 SpringLiquibase 执行。该变更会持久保存首次开通依据。已有任何绑定的发行者会拒绝首次开通登记。相同发行者和同一依据可安全重试。对已有发行者逐账号补录时，复用上述变更格式，选择 `REVIEWED_BINDING` 或 `FIRST_ACCOUNT` 并增设 `userId`、`subject` 两个参数。账号与标识都必须唯一，任何将既有标识换绑到另一账号的变更都会失败。审核记录仅保留证据索引，避免保存完整令牌或凭据。

执行后核对该环境的 Liquibase 执行记录及 `oidc_subject_new_issuer` 或 `oidc_subject_binding` 中的对应记录。用受控应用走正式授权码流程后，核对同一账号再次认证得到相同的 `iss`、`sub`，以及该次 ID Token 与 UserInfo 的 `sub` 一致。
