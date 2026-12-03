# 数据执行与业务字段审查

2026-11-05，只读源码审查；未执行接口写入或更改授权。本文明确区分已核查实现和待补齐覆盖，不宣称全项目每个DTO字段已验证。

## 结论

规则93及授权基线已明确：可信事实属性不等于字段读写目录；字段输出、脱敏、写变换须有相应执行器。当前记录级条件具备统一PDP和SQL编译基础；专用导出具备字段裁决。但不能由此推断普通列表、详情、编辑已支持通用可配置字段权限。

## 具体执行证据

|路径|当前实现证据|产品边界|
|---|---|---|
|演示列表|`tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java:39`：list+read/update，rowPlan先进入COUNT和分页SQL，返回行再逐对象decide|独立查看与编辑读取区分；不是任意列投影|
|演示详情|同文件:58 readForEdit使用update裁决；:61 readAuthorized锁对象并decide|编辑读取可由编辑能力覆盖；输出完整definition|
|演示修改|同文件:77-82：完整定义校验、修订号、before/proposed/actual对象裁决，循环全部FIELDS更新|对象条件能约束字段值，但没有独立按字段读/写/脱敏授权协议|
|演示批量删除|同文件:85-89：独立delete/clear及逐对象校验、修订号、事务内删除与回读|保留原子拒绝；不能以列表可见即允许删除|
|导出字段|`tiny-export/.../pbac/NativeExportRequestAuthority.java:34-35`：逐sheet字段执行field裁决|仅证明原生导出专用字段权；不证明详情/表单字段权|
|导出记录|同文件:33：SqlPolicyQueryCompiler用于行过滤预算；`JdbcNativeExportRows.java:67-94`按请求字段选择列|记录范围和字段选择是不同维度，二者都要验证|
|导出目录|`NativeExportDatasetCatalog.java:18-43`：字段白名单、scope参数服务端持有；user和demo_export_usage独立数据集|字段是否存在由实际执行代码映射，客户规则可配置不能创造未实现字段|
|账号资料|`tiny-identity-access-management/.../user/pbac/JdbcNativeIdentityProfiles.java:29-37`：displayName/email/phone整份资料变更及证明摘要|当前是资料动作＋对象条件，不应展示成已支持任意单字段配置|
|跨页面参照配置|`tiny-access-control-spring/.../menu/pbac/PbacMenuAdministration.java:62-105`：读取目标、API可读过滤；保存校验目标与接口|控制面关联可读校验，不等于实际所有参照查询已按字段脱敏|

## 精确演示字段清单

附[demo-fields.tsv](demo-fields.tsv)，直接从NativeDemoUsageDefinition提取36个字段，含类型和边界。16个文本、7个小数、3个日期、3个时间、4个JSON及3个其他类型。要求请求包含完整字段集合；11个字段必填；startDate/endDate顺序验证；JSON限制深度12、节点4096。

必须单独处理的设计点：

- apiKey 当前仅TEXT最大128字符，名称敏感不等于已有脱敏或不可回读。应先确认该演示字段是否仅示例值；不能推定已泄漏真实凭据，也不能宣称已有保护。
- metadata/tags/selectedFeatures/attachmentInfo为有界JSON；结构合法不代表内部每个key具有注册语义或字段权限。未来必须明确整字段控制还是注册子路径，未知子路径不能默认为可写。
- departmentId目前规范正整数字符串校验不证明组织对象可引用性或跨租户关系检查。身份/组织事实作为授权锚点必须另审。
- amount/unitPrice/taxRate等数值精度校验属于业务输入协议，不能替代字段编辑许可或计算字段服务端归属。
- id/tenant_id/pbac_revision/generation_id/lease等由服务端单独持有，不属于这36个可提交定义字段。不得将它们纳入客户可修改字段选择。

## 产品完整交付要求

字段目录应逐字段标明对象、稳定key、类型、来源、是否可读/可写/筛选/排序/导出、是否派生/系统持有、关系目标和执行器覆盖。没有执行器的能力不可供管理员勾选为已生效。

读取必须统一覆盖列表、详情、参照、导出及缓存输出；查询条件/排序/聚合对敏感字段的使用也要定义，不能只隐藏表格列。写入须对实际变更字段校验；未授权字段不能因全量表单提交被静默覆盖。完整定义协议与字段只读须先确定服务端保留旧值或明确拒绝策略，再同步DTO和前端，不能仅禁用输入框。

动作范围应保持同来源绑定；读和写范围可不同。字段默认值与已有授权迁移需显式决策和回执，禁止把缺字段策略自动解释成客户新授权。后台导出/委托继续重验当前来源与原始委托。

## 覆盖限制与后续验收矩阵

本轮对演示36字段完成逐字段结构清单；账号资料3字段及导出、参照执行作定点核查。流程变量、调度配置、字典JSON等全项目字段尚无统一注册目录，无法把事实属性表直接冒充完整业务字段盘点。后续正式设计需补全模块DTO/返回投影/持久字段映射，并对每个动作列出读取、可提交、服务端持有字段。

验收必须包括：隐藏字段不出现在HTTP响应；无写权字段篡改被拒且事务无部分生效；JSON子路径、批量、复制、导入、导出、参照和后台执行一致；范围内/越界、撤权旧会话、条件UNKNOWN、多个来源组合、共享动作影响可解释。本文为分析，不是这些新能力已实现或验收通过的声明。

## 全仓生产契约字段静态索引补充

使用JDK javac语法树仅parse扫描所有`src/main/java`下Java源码（排除target和测试），共1320文件，0语法解析错误。选择`dto`包、文件名或类型名以DTO/Dto/Command(s)/Request(s)/Response(s)结尾的类型，并纳入其嵌套类型：373个类型、1647个实例字段/record组件。保留8个examples主源码字段并可按路径过滤；不将其当作部署主应用已接入证据。排除static、enum常量和interface常量。

- [完整字段候选索引](contract-fields.tsv)：路径、嵌套类型、字段、Java类型、声明行、声明形式、入选依据和未业务确认标记。
- [类型覆盖索引](contract-types.tsv)：包含0字段类型，避免遗漏被误认作已审查。
- [解析错误清单](contract-parse-errors.tsv)：本次为空，只有表头。
- [扫描摘要](contract-field-index-summary.json)。
- [同名字段复用候选](contract-field-name-reuse.tsv)：577个不同字段名中269个重复出现，同名绝不自动合并为同一业务字段。
- [可重跑扫描器](IndexContractFields.java)：`java docs/acceptance/authorization-product-review-20261105/IndexContractFields.java /Users/bliu/code/tiny-platform docs/acceptance/authorization-product-review-20261105`。

这些是全仓按契约命名规则提取的候选，不是1647个已确认业务模型字段。未展开继承字段、getter-only计算属性、Jackson重命名/忽略/多态、Map动态键、代码生成输出以及不符合选取命名的业务类型；47项Map字段的内部键尤其需要独立契约。0解析错误仅说明扫描文件语法可解析，不说明上述动态及序列化边界已覆盖。必须将候选逐项映射到API输入输出、对象模型、最终执行器之后，才能确定客户可配置字段范围；不能为满足“全量”字样把技术commandId/版本/回执字段转换为业务数据权限。
