# 65 个未激活来源逐项复核（2026-10-27）

本记录来自已运行 479/480 后实际 tiny_web 的只读查询；当前策略版本 14。未写库、未授权、未删除来源。

## 结论

65 项均为角色启用、权限启用的既有绑定，不是已停用临时授权。479 未激活的直接原因一致：历史版本 13 缺少同作用域、同动作的 ALLOW，且不属于已明确确认的两个正式来源 52150/52151。缺少证明时保持拒绝，不能把表中已有绑定解释为可新增激活的授权同意。

24 项是平台治理工作流启动；41 项属于租户 7 的 ROLE_TENANT_ADMIN，覆盖编号、调度、人员组织等。不能按统一清理脚本删除，也不能按角色名自动激活。

## 分组

| 角色 ID | 角色 | 数量 | 角色/权限状态 | 作用域 |
|---|---|---:|---|---|
| 1040 | ROLE_SUPER_ADMIN | 8 | 启用/启用 | PLATFORM |
| 1050 | ROLE_PLATFORM_ADMIN | 8 | 启用/启用 | PLATFORM |
| 1397 | ROLE_TENANT_ADMIN | 41 | 启用/启用 | TENANT:7 |
| 2018 | ROLE_PLATFORM_PRODUCT | 4 | 启用/启用 | PLATFORM |
| 2019 | ROLE_PLATFORM_OPS | 1 | 启用/启用 | PLATFORM |
| 2020 | ROLE_PLATFORM_SECURITY | 3 | 启用/启用 | PLATFORM |

## 逐项清单

`原始映射`为首份已审发布回执的 USER capability/sourceRelationIds 命中数；不能替代当前匹配规则的覆盖。`管理回执`仅检查当前 ManagedGovernanceRoles 使用的两类所有权回执：human_policy_governance 与 role_reviewer_initialization。未命中不代表没有其他审计历史。

| 来源 ID | 角色 ID | 权限 ID / 动作 | 条件 | 修订 | 原始映射 | epoch13覆盖 | 管理回执 |
|---|---|---|---|---:|---:|---:|---|
| 2789 | 1040 | 1941 / `workflow:platform:config-change:start` | Cbf1064208d74 | 1 | 0 | 0 | 无命中 |
| 2795 | 1040 | 1935 / `workflow:platform:connector-publish:start` | Cbc2118085ca3 | 1 | 0 | 0 | 无命中 |
| 2801 | 1040 | 1929 / `workflow:platform:permission-publish:start` | C2e85512d4f10 | 1 | 0 | 0 | 无命中 |
| 2807 | 1040 | 1932 / `workflow:platform:role-baseline-change:start` | Cdf2f5824404c | 1 | 0 | 0 | 无命中 |
| 2813 | 1040 | 1938 / `workflow:platform:template-publish:start` | Cf8fdd7cb7409 | 1 | 0 | 0 | 无命中 |
| 2819 | 1040 | 1920 / `workflow:platform:tenant-onboarding:start` | Cede9e7e02c5a | 1 | 0 | 0 | 无命中 |
| 2825 | 1040 | 1923 / `workflow:platform:tenant-plan-change:start` | C8a741fc8726d | 1 | 0 | 0 | 无命中 |
| 2831 | 1040 | 1926 / `workflow:platform:tenant-suspend-restore:start` | C0a1aa692663d | 1 | 0 | 0 | 无命中 |
| 2790 | 1050 | 1941 / `workflow:platform:config-change:start` | C2293375cd8cd | 0 | 0 | 0 | 无命中 |
| 2796 | 1050 | 1935 / `workflow:platform:connector-publish:start` | Cd9494475dafd | 0 | 0 | 0 | 无命中 |
| 2802 | 1050 | 1929 / `workflow:platform:permission-publish:start` | C535767701795 | 0 | 0 | 0 | 无命中 |
| 2808 | 1050 | 1932 / `workflow:platform:role-baseline-change:start` | C47a9cb2cc53e | 0 | 0 | 0 | 无命中 |
| 2814 | 1050 | 1938 / `workflow:platform:template-publish:start` | C4d034fbb67d5 | 0 | 0 | 0 | 无命中 |
| 2820 | 1050 | 1920 / `workflow:platform:tenant-onboarding:start` | Cdd492d638c25 | 0 | 0 | 0 | 无命中 |
| 2826 | 1050 | 1923 / `workflow:platform:tenant-plan-change:start` | C3b177a7bcd77 | 0 | 0 | 0 | 无命中 |
| 2832 | 1050 | 1926 / `workflow:platform:tenant-suspend-restore:start` | C6db20e3ff812 | 0 | 0 | 0 | 无命中 |
| 50300 | 1397 | 18760 / `numbering:rule:publish` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50301 | 1397 | 18761 / `numbering:rule:preview` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50302 | 1397 | 18762 / `numbering:rule:create` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50309 | 1397 | 18771 / `numbering:rule:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50316 | 1397 | 18780 / `numbering:rule:update` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50348 | 1397 | 18819 / `numbering:rule:retire` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50349 | 1397 | 18820 / `numbering:rule:delete` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50405 | 1397 | 18972 / `numbering:regulatory:post` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 50413 | 1397 | 18971 / `numbering:regulatory:request` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51285 | 1397 | 21026 / `workforce:organization:list` | C411791ddcdbe | 0 | 0 | 0 | 无命中 |
| 51286 | 1397 | 21033 / `workforce:organization:read` | C411791ddcdbe | 0 | 0 | 0 | 无命中 |
| 51287 | 1397 | 21352 / `workforce:affiliation:read` | C2823a7d4175d | 0 | 0 | 0 | 无命中 |
| 51566 | 1397 | 21217 / `scheduling:chain-version:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51567 | 1397 | 21224 / `scheduling:chain-version:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51568 | 1397 | 21169 / `scheduling:chain:list` | C4c8d0b428ec9 | 0 | 0 | 0 | 无命中 |
| 51569 | 1397 | 21176 / `scheduling:chain:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51570 | 1397 | 21073 / `scheduling:executor:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51571 | 1397 | 21385 / `scheduling:instance:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51572 | 1397 | 21393 / `scheduling:instance:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51573 | 1397 | 21401 / `scheduling:log:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51574 | 1397 | 21005 / `scheduling:run-control:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51575 | 1397 | 21369 / `scheduling:run:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51576 | 1397 | 21377 / `scheduling:run:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51577 | 1397 | 21409 / `scheduling:stats:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51578 | 1397 | 21081 / `scheduling:task-type:list` | C4c8d0b428ec9 | 0 | 0 | 0 | 无命中 |
| 51579 | 1397 | 21088 / `scheduling:task-type:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51580 | 1397 | 21121 / `scheduling:task:list` | C4c8d0b428ec9 | 0 | 0 | 0 | 无命中 |
| 51581 | 1397 | 21128 / `scheduling:task:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51643 | 1397 | 20597 / `numbering:rule:audit:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51652 | 1397 | 20844 / `numbering:allocation:export` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51653 | 1397 | 20837 / `numbering:allocation:history:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51654 | 1397 | 20830 / `numbering:allocation:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51655 | 1397 | 20851 / `numbering:sequence:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51658 | 1397 | 20963 / `numbering:governance:template:derive` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51663 | 1397 | 20949 / `numbering:governance:quota:read` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51664 | 1397 | 20956 / `numbering:governance:template:diff` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51669 | 1397 | 20935 / `numbering:flow:external:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51670 | 1397 | 20942 / `numbering:flow:relation:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51675 | 1397 | 20921 / `numbering:flow:external:register` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51676 | 1397 | 20928 / `numbering:flow:relation:link` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 51679 | 1397 | 20914 / `numbering:regulatory:list` | C46208226937e | 0 | 0 | 0 | 无命中 |
| 2848 | 2018 | 1920 / `workflow:platform:tenant-onboarding:start` | C052b831f2589 | 0 | 0 | 0 | 无命中 |
| 2850 | 2018 | 1923 / `workflow:platform:tenant-plan-change:start` | C3b177a7bcd77 | 0 | 0 | 0 | 无命中 |
| 2853 | 2018 | 1935 / `workflow:platform:connector-publish:start` | Cd9494475dafd | 0 | 0 | 0 | 无命中 |
| 2855 | 2018 | 1938 / `workflow:platform:template-publish:start` | C4d034fbb67d5 | 0 | 0 | 0 | 无命中 |
| 2862 | 2019 | 1941 / `workflow:platform:config-change:start` | C2293375cd8cd | 0 | 0 | 0 | 无命中 |
| 2864 | 2020 | 1926 / `workflow:platform:tenant-suspend-restore:start` | C6db20e3ff812 | 0 | 0 | 0 | 无命中 |
| 2866 | 2020 | 1929 / `workflow:platform:permission-publish:start` | C535767701795 | 0 | 0 | 0 | 无命中 |
| 2868 | 2020 | 1932 / `workflow:platform:role-baseline-change:start` | C47a9cb2cc53e | 0 | 0 | 0 | 无命中 |

## 清理边界

- 当前 role_permission 外键子表：pbac_grant_condition 和 pbac_source_authorization，均 ON DELETE CASCADE；不可变 source_authorization_receipt 无删除级联。
- 65 项当前没有 source proof；删除绑定会一并删除条件，仍属于真实撤权变更，不能因暂未生效直接清除。
- 初始发布回执、迁移回执、历史策略版本与审计应保留，禁止改写回执为已激活或删除映射来伪造清理。
- 平台 workflow 24 项须核对业务动作注册/工作流现状及替代关系；租户 7 的 41 项须按租户基线、实际持有人和业务意图另行确认。这里只报告缺口，不推定废弃。
- 如确认应保留生效，需明确来源约束及治理同意后走统一生效命令；不得再补一个重复 ALLOW。若确认废弃，走原有受审撤销接口并核对依赖、版本及残留。

## 条件原文（结构归一化展示，未更改存储）

### Cbf1064208d74

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_config_change"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_config_change"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### Cbc2118085ca3

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_connector_publish"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_connector_publish"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### C2e85512d4f10

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_permission_publish"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_permission_publish"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### Cdf2f5824404c

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_role_baseline_change"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_role_baseline_change"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### Cf8fdd7cb7409

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_template_publish"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_template_publish"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### Cede9e7e02c5a

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_tenant_onboarding"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "conditions": [
            {
              "attribute": {
                "name": "processKey",
                "namespace": "RESOURCE"
              },
              "expected": {
                "kind": "text",
                "value": "platform_tenant_onboarding"
              },
              "kind": "equal"
            },
            {
              "conditions": [
                {
                  "attribute": {
                    "name": "processKey",
                    "namespace": "RESOURCE"
                  },
                  "expected": {
                    "kind": "text",
                    "value": "platform_tenant_onboarding"
                  },
                  "kind": "equal"
                },
                {
                  "condition": {
                    "attribute": {
                      "name": "processKey",
                      "namespace": "RESOURCE"
                    },
                    "expected": {
                      "kind": "text",
                      "value": "platform_tenant_onboarding"
                    },
                    "kind": "equal"
                  },
                  "kind": "not"
                }
              ],
              "kind": "any"
            }
          ],
          "kind": "all"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### C8a741fc8726d

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_tenant_plan_change"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_tenant_plan_change"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### C0a1aa692663d

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_tenant_suspend_restore"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "id",
            "namespace": "SUBJECT"
          },
          "expected": {
            "kind": "text",
            "value": "1481"
          },
          "kind": "equal"
        },
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_tenant_suspend_restore"
          },
          "kind": "equal"
        }
      ],
      "kind": "all"
    }
  ],
  "kind": "any"
}
```

### C2293375cd8cd

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_config_change"
  },
  "kind": "equal"
}
```

### Cd9494475dafd

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_connector_publish"
  },
  "kind": "equal"
}
```

### C535767701795

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_permission_publish"
  },
  "kind": "equal"
}
```

### C47a9cb2cc53e

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_role_baseline_change"
  },
  "kind": "equal"
}
```

### C4d034fbb67d5

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_template_publish"
  },
  "kind": "equal"
}
```

### Cdd492d638c25

```json
{
  "conditions": [
    {
      "attribute": {
        "name": "processKey",
        "namespace": "RESOURCE"
      },
      "expected": {
        "kind": "text",
        "value": "platform_tenant_onboarding"
      },
      "kind": "equal"
    },
    {
      "conditions": [
        {
          "attribute": {
            "name": "processKey",
            "namespace": "RESOURCE"
          },
          "expected": {
            "kind": "text",
            "value": "platform_tenant_onboarding"
          },
          "kind": "equal"
        },
        {
          "condition": {
            "attribute": {
              "name": "processKey",
              "namespace": "RESOURCE"
            },
            "expected": {
              "kind": "text",
              "value": "platform_tenant_onboarding"
            },
            "kind": "equal"
          },
          "kind": "not"
        }
      ],
      "kind": "any"
    }
  ],
  "kind": "all"
}
```

### C3b177a7bcd77

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_tenant_plan_change"
  },
  "kind": "equal"
}
```

### C6db20e3ff812

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_tenant_suspend_restore"
  },
  "kind": "equal"
}
```

### C46208226937e

```json
{
  "kind": "constant",
  "value": true
}
```

### C411791ddcdbe

```json
{
  "conditions": [
    {
      "conditions": [
        {
          "condition": {
            "kind": "same",
            "left": {
              "name": "creatorId",
              "namespace": "RESOURCE"
            },
            "right": {
              "name": "id",
              "namespace": "SUBJECT"
            }
          },
          "kind": "not"
        },
        {
          "kind": "same",
          "left": {
            "name": "creatorId",
            "namespace": "RESOURCE"
          },
          "right": {
            "name": "id",
            "namespace": "SUBJECT"
          }
        }
      ],
      "kind": "any"
    },
    {
      "kind": "same",
      "left": {
        "name": "creatorId",
        "namespace": "RESOURCE"
      },
      "right": {
        "name": "id",
        "namespace": "SUBJECT"
      }
    }
  ],
  "kind": "all"
}
```

### C2823a7d4175d

```json
{
  "conditions": [
    {
      "conditions": [
        {
          "condition": {
            "kind": "same",
            "left": {
              "name": "userId",
              "namespace": "RESOURCE"
            },
            "right": {
              "name": "id",
              "namespace": "SUBJECT"
            }
          },
          "kind": "not"
        },
        {
          "kind": "same",
          "left": {
            "name": "userId",
            "namespace": "RESOURCE"
          },
          "right": {
            "name": "id",
            "namespace": "SUBJECT"
          }
        }
      ],
      "kind": "any"
    },
    {
      "kind": "same",
      "left": {
        "name": "userId",
        "namespace": "RESOURCE"
      },
      "right": {
        "name": "id",
        "namespace": "SUBJECT"
      }
    }
  ],
  "kind": "all"
}
```

### C4c8d0b428ec9

```json
{
  "kind": "same",
  "left": {
    "name": "createdBy",
    "namespace": "RESOURCE"
  },
  "right": {
    "name": "id",
    "namespace": "SUBJECT"
  }
}
```

### C052b831f2589

```json
{
  "attribute": {
    "name": "processKey",
    "namespace": "RESOURCE"
  },
  "expected": {
    "kind": "text",
    "value": "platform_tenant_onboarding"
  },
  "kind": "equal"
}
```

## 三方交叉核查补充

引用审查确认49个动作全部仍有注册定义和启用载体引用。谱系审查进一步确认65条目标全部命中转换批次a133fd2b-9874-440b-b5a4-b30bde92b959，共69行；这里的“原始映射0”仅指首份策略发布USER映射，不代表无转换回执。详见inactive-source-reference-review.md及inactive-source-lineage-review.md。最终处置为0清理、65保留未激活，不能把新转换目标误当成退休源。

## 转换与首次发布之间的历史断点复核

进一步查询发现：65 项全部在正式转换批次 `a133fd2b-9874-440b-b5a4-b30bde92b959` 中有谱系，共 69 条。转换来源不是凭空创建；但转换成功也不等于首份有限主体策略已批准全部来源。**不能用缺少 ALLOW 证明此前未授权，也不能只用转换谱系证明应立即激活。**

- 69 条绑定世代全部与当前相同。57 个目标的 61 条谱系条件摘要仍相同；角色 1040 的 8 个 workflow 目标条件后来变化，必须另核对变更回执和条件等价，不能直接复用初始摘要。
- 首次发布的 USER capability 映射不包含这 65 项；epoch 13 没有同 scope/action ALLOW；479 因缺覆盖且不在两个显式正式来源清单而保持 inactive。
- `build_human_first_policy_candidate.py` 第 16 行会跳过无 actors 的 aggregation；第 11、23–26 行排除不在 FINITE_NATIVE_EFFECTS / FINITE_NAVIGATION_ONLY 审核集合及混入排除分支的整组。
- `prepare_first_policy_intent.py` 的完整性检查只覆盖候选 ALLOW 与 capability，一旦前一步跳过，没有检查转换来源逐项有“纳入或排除”回执。这意味着排除原因需结合原审核产物解释，不能仅看候选数量判断遗漏。
- 当前租户 7 角色没有 assignment 与历史无 actors 证据相符；24 个 workflow 动作仍有效不否定当时明确的阶段性排除。
- 已在部署本地持久产物目录找到原审核、aggregation、首次来源快照及 human-component；原 `/tmp` 路径不存在不代表证据缺失。以下核对替代先前待证判断。
- 审核文件 SHA256 `53e51ddcbde3e125e872a15ddcff3a7cf33beaf9bfa7194b6447a2a8c3934c0d`，与 human-component 405 项审核摘要全部一致，并存在于实际首次发布不可变回执。来源快照的 source/fence/workload 三项摘要全部与实际首次回执一致。
- **41 项租户 7 来源**：原审核为 FINITE_NATIVE_EFFECTS；按精确 scope/action/condition 匹配原 aggregation 后，actors 全部为空，明确命中候选构建第 16 行的无主体排除。
- **24 项平台 workflow 来源**：对应原来源审核全部为 PRESERVE_PHASE_ONLY，明确不在允许纳入的两个 disposition 中；共享条件组命中第 23–25 行整组排除。来源 2820 另包含原来源 584 的 FINITE_NATIVE_EFFECTS，但同时包含 2820 的 PRESERVE_PHASE_ONLY，故不能将混合 union 当作全部已批准。部分组同时没有 actors。
- 因而这些来源是**正式转换保留、首次有限主体发布明确排除**，不是 479 漏迁证明。当前运行能力是否应重新纳入是新的产品/治理决定；现有“无扩大授权”范围内应保留 inactive，而不是自动删或激活。

持久证据位置（仅列文件及摘要，不发布完整部署材料）：

| 文件（相对 deploy/standard_cluster/.local/pbac） | SHA256 |
|---|---|
| `actual417-execution-semantic-review-20261009.json` | `53e51ddcbde3e125e872a15ddcff3a7cf33beaf9bfa7194b6447a2a8c3934c0d` |
| `actual417-source-aggregation-input-20261009.json` | `60637a797fb59f108a79597b0673308a4d6ade1e43a412cc8d0ba63891f85bfc` |
| `main-cutover-r24-20261011-window2/first-policy-all-committed-source.json` | `3fb0ea75179223746e42c6573ff0628a34599515fd398de6c7ee14eeb51e1d94` |
| `main-cutover-r24-20261011-window2/first-policy-human-components/human-component.json` | `e85e27911b2e0806fb7235be05bfbd9c6329ccbd42e8b51349479b0a13d7090b` |

交叉核查见 [引用关系复核](inactive-source-reference-review.md)：65 项均至少存在一个启用载体 requirement，49 个动作全部存在执行声明；当前 0 项可证明冗余。

|目标来源|原来源|原权限|scope owner|世代一致|条件摘要一致|
|---|---|---|---|---|---|
|2789|2789|1941|0|True|False|
|2790|2790|1941|0|True|True|
|2795|2795|1935|0|True|False|
|2796|2796|1935|0|True|True|
|2801|2801|1929|0|True|False|
|2802|2802|1929|0|True|True|
|2807|2807|1932|0|True|False|
|2808|2808|1932|0|True|True|
|2813|2813|1938|0|True|False|
|2814|2814|1938|0|True|True|
|2819|2819|1920|0|True|False|
|2820|584|194|0|True|True|
|2820|2820|1920|0|True|True|
|2825|2825|1923|0|True|False|
|2826|2826|1923|0|True|True|
|2831|2831|1926|0|True|False|
|2832|2832|1926|0|True|True|
|2848|2848|1920|0|True|True|
|2850|2850|1923|0|True|True|
|2853|2853|1935|0|True|True|
|2855|2855|1938|0|True|True|
|2862|2862|1941|0|True|True|
|2864|2864|1926|0|True|True|
|2866|2866|1929|0|True|True|
|2868|2868|1932|0|True|True|
|50300|50300|18760|7|True|True|
|50301|50301|18761|7|True|True|
|50302|50302|18762|7|True|True|
|50309|50309|18771|7|True|True|
|50316|50316|18780|7|True|True|
|50348|50348|18819|7|True|True|
|50349|50349|18820|7|True|True|
|50405|50405|18972|7|True|True|
|50413|50413|18971|7|True|True|
|51285|533|188|7|True|True|
|51285|534|189|7|True|True|
|51286|533|188|7|True|True|
|51286|534|189|7|True|True|
|51287|533|188|7|True|True|
|51287|534|189|7|True|True|
|51566|3954|3106|7|True|True|
|51567|3954|3106|7|True|True|
|51568|3954|3106|7|True|True|
|51569|3954|3106|7|True|True|
|51570|3954|3106|7|True|True|
|51571|3954|3106|7|True|True|
|51572|3954|3106|7|True|True|
|51573|3954|3106|7|True|True|
|51574|3954|3106|7|True|True|
|51575|3954|3106|7|True|True|
|51576|3954|3106|7|True|True|
|51577|3954|3106|7|True|True|
|51578|3954|3106|7|True|True|
|51579|3954|3106|7|True|True|
|51580|3954|3106|7|True|True|
|51581|3954|3106|7|True|True|
|51643|50309|18771|7|True|True|
|51652|50323|18798|7|True|True|
|51653|50323|18798|7|True|True|
|51654|50323|18798|7|True|True|
|51655|50323|18798|7|True|True|
|51658|50375|18925|7|True|True|
|51663|50379|18926|7|True|True|
|51664|50379|18926|7|True|True|
|51669|50390|18944|7|True|True|
|51670|50390|18944|7|True|True|
|51675|50394|18943|7|True|True|
|51676|50394|18943|7|True|True|
|51679|50409|18973|7|True|True|
