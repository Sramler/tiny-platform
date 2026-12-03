# 字典读取锁范围：本轮实现与未闭环项

依据规则93平台字典§173，保留持有当前来源围栏、实际对象最终PEP、显式验证和事务一致性。没有运行Maven或写真实数据库。

本轮收敛类型详情(id/code)、按类型/编码查询条目、覆盖查询：使用对应父类型共享锁；租户编码须同时锁平台基线与本租户同名类型以稳定namespace选择。平台和租户全部条目/覆盖写命令先以该父类型FOR UPDATE，再改条目及baseline关系（PlatformDictionaryMutations:46/54/63–76，TenantDictionaryMutations:35–68）。因此去除重复的全域dict_item锁及10001条目预算，不削弱这些写链的并发保护。按编码锁同时有索引等值与binary精确比较。

未完成：无筛选类型/条目列表及id-only条目详情仍走全类型锚点；平台覆盖摘要仍锁全部参与租户生命周期。不能将本次部分收敛称为全部整域锁解决。不能直接在含ROW_NUMBER/MAX的派生查询外加FOR SHARE并认为基表已锁；RR早期read view与候选当前锁后的复核需要进一步统一协议。

## 真实并发验收方案（待执行）

通过正式接口准备两个专用类型A/B及各自测试条目，记录基线。独立连接只在回滚事务持有B类型排他锁，同时请求A类型详情、A条目按type列表、A覆盖详情，应正常完成且不等待B。反向持有A父类型锁，A读取应等待或受控锁超时；释放后返回当前数据并再次执行PEP。撤销测试角色来源并保持原Cookie，读取应拒绝，不能复用旧投影。A/B清理走正式接口，审计保留；不得对现有业务对象注入故障。无筛选列表并发性能不在此用例中宣称通过。

已准备两个定向锁选择测试，验证指定父类型和租户同名namespace查询不会调用额外全域锁；不能用此替代真实MySQL执行计划和锁等待证据。

## Remaining snapshot proof (2026-11-05)

The unfiltered-list and override-summary reduction is **not implemented**. The owner transaction is repeatable-read. `JdbcPlatformRoleGrantFence` lines 66–80 and `JdbcTenantRoleGrantFence` lines 53–67 require an owned writable repeatable-read transaction and a transaction-bound datasource connection. Consequently, a candidate SELECT followed by row locks and another ordinary SELECT is not a current-state validation: both ordinary reads can reuse the earlier snapshot established while loading authorization.

The tenant merged projection also uses window functions (`ROW_NUMBER` and namespace precedence `MAX`). An outer `FOR SHARE` cannot be assumed to lock every underlying parent and overlay participating in that result. Removing the parent locks while retaining that SQL would weaken the current-object guarantee.

A separate read-only RC projection connection was considered, then explicitly withdrawn before any build or execution: it introduces a second business snapshot outside the source-fenced transaction and a second pooled connection. Passing the existing connection assertion alone does not establish conformance to the same-transaction contract. No separate-connection implementation remains in source.

The remaining implementation must first establish a supported same-transaction read protocol across the source fence, policy head, source conditions and object projection. Supporting RC requires proving that **all** facts used by the source fence remain protected by current locks, including absent relationships and concurrent grants/revocations; changing the isolation assertion alone is insufficient. After that proof, a bounded candidate → ordered exact-parent/tenant locks → single-statement current rows/count → complete candidate/fact/order/count comparison can be used. Drift exhausts a bounded retry and returns a controlled concurrency rejection; it never returns unlocked candidates. Final object PEP consumes only the stable current projection. Required real concurrent tests include revoke against the old session, a namespace winner changing while a candidate is discovered, and a page/count-changing insert or deletion. Until that is implemented and tested, the remaining whole-type/whole-tenant locks remain visible limitations, not a completed fix.

## Implemented current-projection protocol (supersedes the earlier withdrawn proposal)

Further audit found an existing formal precedent: `JdbcCurrentPlatformRoleGrantReader` and `JdbcCurrentTenantRoleGrantReader` already acquire an independent read-only RC connection **after** the owning RR transaction locks source facts. The main review approved applying that same protocol to dictionary projections without changing either source fence's RR contract.

`DictionaryCurrentProjection` now applies that protocol to all platform/tenant dictionary reads and platform overlay projections. It requires the owning transaction/datasource; rejects receiving its transaction-bound connection; sets the projection connection read-only and RC; performs one parameterized SELECT with a five-second statement timeout; rolls it back and closes it. Candidate results never reach the final PEP or DTO. The owner locks the candidate parent type IDs or overlay tenant IDs in sorted order, then obtains a new committed projection. It compares every column, ordering and total count, including merged namespace/overlay facts. Only the identical second snapshot is passed to the final PEP and response mapper. Drift retries at most three times, then safely denies. The old RR entity view is never used as output.

Paginated reads use one CTE statement for filtering, count and page, with a real first-row proof for an out-of-range positive-count page. Thus count and page come from the same statement snapshot; empty results still pass the explicitly configured action security gate earlier in the query flow. No fabricated object is used. Output row/byte budgets remain; whole-domain 10,001 type/tenant locking budgets are removed.

Unfiltered lists now lock only returned parent types (plus the real proof row when applicable). An item detail locks its actual parent discovered from the candidate. Overlay summaries keep the exact type relationship anchor and lock only candidate tenant IDs. Explicit type/code reads retain their namespace locks. All owned mutations still require the type parent lock, and source fences, policy locks and transaction completion checks remain unchanged.

Tests added: stable post-lock candidate only reaches mapping, changed candidates retry before mapping, persistent drift returns denial without mapping, read failures still rollback/close, and missing owner transaction is rejected. These tests have been prepared, **not yet run by this worker**. Real MySQL/HTTP concurrency validation remains required; unit/source checks do not establish that outcome.

Additional real concurrency scenarios: query an unfiltered page while an unrelated out-of-page type is write-locked (must complete); force page membership/namespace winner changes between candidate and owner locks (must either return the second stable current snapshot or deny); lock an unrelated tenant while reading overlay summary restricted to another tenant (must not wait); revoke the current source concurrently (must block behind its owner fence or deny the later request). Connection-pool sizing must account for one short additional current-read connection, matching the existing grant reader pattern.

## Final review corrections

The implementation now performs **one** candidate discovery, sorted candidate locks, and **one** current re-read. Any drift rejects the entire transaction; it does not lock a new smaller-ID candidate while retaining old locks. A caller must explicitly retry the request.

Current dictionary reads use a separate Spring-managed `DictionaryProjectionPool`, not the primary pool. `tiny.dict.current-read-pool.maximum-size` defaults to 4 (1–16), and `connection-timeout-ms` defaults to 3000 (250–10000). It copies the actual primary JDBC target/connection properties, is read-only RC with no minimum idle connections, and closes during application shutdown. It is a wrapper bean rather than a `DataSource` bean, so it cannot replace Boot's primary datasource. Exhaustion is bounded and never falls back to borrowing a second primary connection. A mock-driver pool test holds the primary pool's sole connection while independently obtaining a projection connection; it also checks managed shutdown. This is a capacity/lifecycle test, not a substitute for the pending real MySQL concurrency checks.

## HTTP-only executable acceptance

`python3 docs/acceptance/authorization-product-review-20261105/verify-dictionary-current-reads.py` uses `ACCEPTANCE_USERNAME` / `ACCEPTANCE_PASSWORD` from the environment and the existing formal Session/CSRF helper. It creates exactly one uniquely named platform dictionary type and item, runs two ordinary concurrent HTTP streams (12 item updates; 12 filtered reads), verifies each successful page has one consistent row and matching label/description versions, checks an out-of-range page preserves count without exposing a row, performs unfiltered list reads, and deletes/read-verifies both dedicated records in `finally`. Each cleanup step is independent; failed/ambiguous requests and residual IDs remain in a per-run journal. It does not change authorization, accounts, global configuration or inject database faults. Login MFA is not bypassed. Script syntax checked only; not executed by this worker.

The normal race test does **not** prove a deterministic candidate-switch interleaving or old-cookie revocation: it changes no authorization. A 403 during the race is recorded as requiring audit evidence, never automatically labeled the expected projection-drift rejection. Stable post-race reads must still succeed. Tenant overlay/revocation scenarios need existing appropriately scoped sessions and separately authorized dedicated test fixtures; this script does not create those permissions or imply coverage.

## Existing source-reader capacity risk (separate from this projection patch)

`JdbcCurrentPlatformRoleGrantReader.readActions` and `JdbcCurrentTenantRoleGrantReader.readActions` acquire `source.getConnection()` at line 26, set read-only RC and rollback/close. Their enclosing grant fences are already running in a transaction with a connection from that same source. If N simultaneous outer transactions occupy all N primary-pool connections before this call, all can wait for a second primary connection until acquisition timeout. The dedicated dictionary projection pool removes **its own** second-primary-connection dependency but does not cure that earlier existing source-reader pattern.

Smallest follow-up: introduce a shared managed current-authority reader pool wrapper, keep the original primary source for transaction ownership/locks and pass the dedicated read datasource explicitly to both current grant readers. Preserve the same database/namespace, bounded read-only RC connections, immutable source receipt validation, rollback/close and original fence order. Update all construction paths, lifecycle configuration and tests; do not fall back to the primary pool. Acceptance must hold all primary capacity with source-fenced requests and demonstrate grant current-read progress using the dedicated pool, plus concurrent revoke/source-generation change rejection. Simply enlarging the primary pool does not resolve the circular acquisition pattern.
