# Permission Refactor Dev Smoke 10M Report

> 文档治理状态：历史 / 阶段记录（就地归档）；适用分支：`sb4`；校准日期：2026-09-20。
> 正文中的“当前”“最终”“已完成”“下一步”仅属于原记录窗口，不是最新运行态或新增设计依据；旧操作命令执行前必须重新核验当前版本前置条件。保留原路径供历史引用。
> 统一入口：[权限文档地图](./TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)；最终演进目标：[PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)。

## 1. Execution Window

- Start: 2026-03-25 12:26:03
- End: 2026-03-25 12:26:18
- Duration: ~10m automation window (active trigger mode)
- Tenant scope: 1, 3
- Scope types: PLATFORM, TENANT

## 2. Action Checklist

| action | result |
| --- | --- |
| PLATFORM login path | PASS |
| TENANT switch path | PASS |
| role_assignment change linkage | PASS |
| permission.enabled toggle + restore | PASS |
| role_hierarchy change linkage | PASS |

## 3. Core Signals

| signal | count |
| --- | ---: |
| DENY_DISABLED | 24 |
| DENY_UNKNOWN | 0 |
| ROLE_ASSIGNMENT_CHANGED | 0 |
| OLD_PERMISSION_INPUT_CHANGED | 0 |
| ROLE_PERMISSION_CHANGED | 0 |
| PERMISSION_MASTER_CHANGED | 0 |
| ROLE_HIERARCHY_CHANGED | 0 |

- Total matched events: 24
- Signal detail file: `test-results/dev-smoke-10m-signals.md`

## 4. SQL Snapshot

- SQL output file: `test-results/dev-smoke-10m-sql.log`
- Includes:
  - permission enabled distribution
  - active role_assignment bucket summary
  - role_hierarchy edge summary

## 5. Non-Menu Guardrail

- Menu chain migration: not touched
- /sys/menus/tree SQL path: not touched

## 6. Conclusion

- Result: **PASS**
- Decision:
  - PASS -> proceed to integration/testing stage
  - FAIL -> fix and rerun 10m smoke
