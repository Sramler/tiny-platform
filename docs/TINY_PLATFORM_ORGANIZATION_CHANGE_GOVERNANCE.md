# Tiny Platform 组织变更治理专题设计

> 状态：目标态设计  
> 上位设计：`TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
> 规范对象与英文命名：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 固定决策

1. `organization_unit.parent_id` 只表达当前主行政树；辅助关系不得进入默认 DataScope 几何。
2. 组织合并、拆分、移动、撤销和类型变更必须经过 change plan；普通 CRUD 仅允许修改非结构性展示属性。
3. 组织节点一旦被历史业务引用就不得物理删除。
4. 变更生效必须是版本切换，不允许对外暴露半迁移结构。
5. 跨 tenant 重组不是普通组织合并，必须走迁出租户/迁入租户治理流程。

## 2. 组织类型能力矩阵

| 类型 | 可承载成员 | 可定义岗位 | 可作为授权空间 | 可作主行政归属 |
|---|---:|---:|---:|---:|
| GROUP | 否 | 否 | 是 | 否 |
| LEGAL_ENTITY | 是 | 是 | 是 | 可选 |
| BUSINESS_UNIT | 是 | 是 | 是 | 是 |
| BRANCH | 是 | 是 | 是 | 是 |
| DIVISION | 是 | 是 | 是 | 是 |
| DEPARTMENT | 是 | 是 | 是 | 是 |
| SECTION | 是 | 是 | 是 | 是 |
| TEAM | 是 | 是 | 是 | 是 |
| PROJECT | 是 | 是 | 按策略 | 否 |
| COMMITTEE | 是 | 可选 | 按策略 | 否 |
| VIRTUAL | 按配置 | 否 | 默认否 | 否 |

父子类型必须由矩阵配置或代码枚举统一校验；禁止 Controller/Service 各自判断。

## 3. 结构版本

```text
organization_structure_version
- tenant_id
- version
- effective_at
- status
- change_plan_id
```

所有组织闭包、scope 准入和 DataScope 几何必须绑定结构版本。历史业务保存原 unitId、structureVersion 和名称快照；不得用当前树重新解释历史审批。

## 4. Change Plan

状态机：

```text
DRAFT -> PRECHECKED -> PENDING_APPROVAL -> APPROVED
      -> SCHEDULED -> EXECUTING -> COMMITTED
                              \-> FAILED -> ROLLED_BACK
```

类型：

```text
MERGE_ABSORB
MERGE_CREATE
SPLIT
MOVE
RENAME
ABOLISH
TYPE_CHANGE
```

预检结果必须绑定：

```text
tenantId
structureVersion
source aggregate versions
impact digest
```

预检后任何相关数据发生变化，执行必须拒绝并重新预检。

## 5. 引用注册表

新增组织相关业务表时必须登记处置策略：

```text
organization_reference_registry
- reference_type
- owning_module
- entity/table
- field
- behavior
- handler
- blocking
```

标准 behavior：

```text
REPOINT_CURRENT
END_AND_RECREATE
KEEP_HISTORICAL
SNAPSHOT
MANUAL_REVIEW
BLOCK
```

最低注册范围：membership、position、assignment、role scope、DataScope CUSTOM、active context、流程候选规则、待办、业务 owner、报表维度、定时任务负责人、委托、外部同步键。

未登记的新引用默认 `BLOCK`，禁止静默忽略。

## 6. 合并与拆分

### 吸收合并

```text
A + B -> A
```

目标 A 保留身份但产生新结构版本；B 进入 MERGED。B 的所有当前引用逐项映射。

### 新设合并

```text
A + B -> C
```

A、B 均进入 MERGED；C 是新节点。敏感 role scope 和 CUSTOM DataScope 默认 `MANUAL_REVIEW`，不得自动复制。

### 拆分

```text
A -> B + C
```

人员、岗位、任职和授权不能按哈希、首个目标或组织编码自动分配。每一项必须有 allocation；未分配项阻断执行。

### 人员去重

同一 person 同时属于多个 source 时，合并后按 relationship + membership type + effective interval 裁决，不能按 userId 粗暴去重。主行政归属不得重叠，多个兼职/项目关系可按业务保留。

## 7. 执行与可见性

大规模变更采用：

```text
冻结 source 新写
-> 生成不可变迁移快照
-> 分批幂等执行
-> 全量对账
-> 原子提交新 structureVersion
-> 清理失效 active context
-> 发布事件
```

提交前查询仍读取旧版本；提交后统一读取新版本。失败批次可重试，未提交版本不得对外可见。

## 8. 安全联动

组织移动或合并后必须重新计算：

- 上级组织角色是否仍适用；
- DEPT/ORG 子树数据范围；
- RBAC3 基数、互斥和先决条件；
- active scope 准入；
- permissionsVersion 和组织结构版本；
- 菜单及运行时配置版本；
- Session/Bearer 中失效 scope。

高风险角色不得因组织映射自动扩权；默认重新审批。

## 9. 完成条件

- dry-run 影响数与执行对账数一致。
- 未登记引用、未分配项、版本漂移均能阻断。
- 变更期间外部查询不看到半迁移状态。
- 合并、拆分、移动、撤销均覆盖人员、岗位、任职、授权和 DataScope。
- 历史业务在结构变更后仍可按当时快照解释。
