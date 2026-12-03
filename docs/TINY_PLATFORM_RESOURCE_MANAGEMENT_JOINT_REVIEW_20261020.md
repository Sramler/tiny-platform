# 资源管理模块多角色产品设计与交互体验联合评审

评审日期：2026-10-20。范围：当前 tiny-platform 工作树、资源管理页面、实际 tiny_web 只读数据及现行授权实现。结论用于后续开发排序，不是功能完成声明。

**联合结论：统一工作台、分类维护、关系关联的方向合理；当前不宜将所有概念合并成一张“万能资源表”或一棵授权树。先补创建与关系契约，再改善任务连续性，最后做视觉收口。** 当前存在三个明确P1缺口：TAB正常创建缺失、ID类型导致所属页签候选为空、父链CRUD与导航领域规则冲突。另有草稿在授权刷新时被重置的P1风险，需独立动态验收。

## 1. 当前实现现状及证据边界

### 1.1 评审方式和基线

三位并行worker分别承担产品/信息架构、UI/HCI、权限/软件架构两个独立视角，保留六份角色意见；完成独立评审、相互质疑、领域证据校正与联合结论。主审补充实际只读页面操作与数据库盘点。不是六个专家各自产生完全隔离代码环境，独立意见及交叉记录附后。

运行基线：IDEA DEBUG dev后端 PID 77111，启动21:35:11、9000端口；npm run dev前端PID26619、5173端口；MySQL localhost:3306/tiny_web。分支sb4，HEAD b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b。工作树有大量此前变更，因此HEAD仅是定位点，不代表报告针对干净提交或“最终HEAD全绿”。

证据分四类：①本轮页面与数据库实测；②源码确认；③同日此前验收截图/结果，仅作历史佐证；④待验证。只打开表单、选择候选、查询及切换视图，没有提交创建、移动、删除、要求或角色授权；没有绕过TOTP/PBAC。读取审计不清理。本轮不声称已完成写操作或越权测试，不重跑与本轮只读报告无关的应用构建。

### 1.2 真实结构

资源管理有“资源层级、目录与页面、页签与按钮、后端API”四视图。前两类由menu承载(type0目录/type1页面)，TAB与BUTTON复用ui_action且以presentation_kind区分，HTTP入口由api_endpoint承载。主键是独立命名空间。树聚合导航和UI入口，API通过关系维护，不应按裸ID跨表递归。

现有独立入口包括属性、访问要求、调用接口及API反向关联；目录/页面仍使用菜单控制面/sys/menus，UI动作/sys/ui-actions，API/sys/api-endpoints。统一页面不意味着恢复/sys/resources聚合写入口。资源定义不是低代码生成器：前端只能装载已构建组件，API登记不会创建Controller或替换业务实现。

当前读库汇总：menu平台启用页面21、目录4、停用页面15；租户启用页面38、目录11、停用页面7。ui_action平台启用TAB2、普通动作36、停用46；租户启用普通动作32、停用85。api_endpoint平台启用257、停用97；租户启用1267、停用167。这些是跨当前数据的定义行数，不是当前用户的授权数量，不意味着停用资源都应清除。

用户治理页面menu295，资源页面路径/platform/users，浏览器入口/platform/users/governance；两个路径字段属于配置与实际路由层，不能仅凭字符串不同判漂移，需按实际运行投影核验。该页有2个启用TAB（平台用户5752、租户用户代管5760）、14个启用按钮。新增平台用户5754、修改平台用户状态5755在平台用户下；新增账号5765已停用且无页面归属。不能因“新增账号”停用就认定“新增平台用户”应该消失，两者业务意图不同。

实际关联样例：GET /platform/users由平台用户TAB及查询按钮共享；POST /platform/user-provisions由新增平台用户依赖；GET /platform/users/{id}由查看平台用户依赖。现有启用父链中普通按钮包含子项或TAB嵌套异常为0，未发现存量污染；写契约仍存在冲突。

### 1.3 本轮实际操作证据

- 打开新增目录/页面表单：无显式类型选择；未保存。[截图](./reviews/resource-management-20261020/menu-create.png)。
- 打开新增页签/按钮表单：类型只读显示“按钮”，无TAB入口；未保存。[截图](./reviews/resource-management-20261020/ui-action-create.png)。
- 选择用户治理页面后，所属页签候选持续“暂无数据”；后端列表200，数据库有2个启用TAB。源码证实字符串Long与number严格比较过滤。[截图](./reviews/resource-management-20261020/parent-candidates.png)。
- 用platform-users-create查询得到对应行；切后端API再返回，查询字段清空。确认跨视图丢状态，无数据写入。
- API反查可显示TAB和按钮、所属页面/页签的既有同日验收为历史佐证；本轮未重新提交依赖变更。

待验证：真实创建/修改/移动/删除，TOTP过期/撤权动态过程，双编辑冲突，租户侧相同表单，复杂详情/主子表完整业务流程，生产大规模性能、全部数据库完整性约束及所有写链覆盖。源码可达不等于线上已发生。

## 2. 资源语义评审

### 2.1 目录 Directory

定义为导航分组，业务意义是组织入口；管理员需要感知，普通用户只需理解分组名称。适合树中独立维护，拥有排序、显示、启停生命周期。项目要求显式导航选择，目录有展示授权价值，但不应因此虚构目录对应的数据操作权限。父子属于导航关系；勾选目录不授予全部子页面。交互宜在目录上下文新增目录/页面；无业务要求时无需独立业务Action替代它。

### 2.2 页面 Page

定义为可路由进入的UI组合；可以在菜单显示，也可以隐藏。适合树及独立属性维护，路由、组件、页面准入和导航可见性需要分开。页面有独立生命周期与访问价值，读取数据仍依具体API与最终对象PBAC。详情拥有独立URL/授权边界时可独立Page，纯抽屉不必制造侧栏入口。当前动态配置引用已有组件，不能让管理员误以为填写路径就实现页面。

### 2.3 页签 Tab

定义为页面内部业务子视图。具有独立查询、内容边界或操作集合时，值得作为可授权UI入口；仅布局切换无需登记。当前以ui_action承载TAB的取舍可行，不必立刻拆新表，但创建、领域规则及列表必须一致。TAB在页面内，不能成为侧栏目录；当前领域要求直接归PAGE，TAB不可嵌套。独立启停、排序、显式选择有价值，但选中不代表其中业务查询自动允许。

### 2.4 按钮 Button

定义为交互入口而非业务许可本身。适合所属页面/页签下的叶节点，编码与actionKey映射已实现UI动作。查询、新增、删除等可具有独立展示价值；取消、展开、刷新等纯UI行为不必全部权限化。可独立停用与维护，但页面代码没有对应入口时，登记按钮不会生成实现。与API可多对多，与业务Action也不能按文案一一推导。

### 2.5 后端API

定义为HTTP方法+URI模板所代表的协议入口，适合专用列表、要求编辑及多对多依赖关系。API生命周期与部署实现相联系，具有独立准入/访问要求治理价值，不能靠前端按钮隐藏保护。一个API可被多个页面复用，不适合作为唯一UI父节点。应显示方法与路径分列、实际Controller/注册状态可追溯；无证据不能称所有动态配置立即生效。

### 2.6 业务操作 Business Action

稳定的业务意图及最终执行点契约，由OperationRegistry等领域/模块声明持有，条件与授权来源由策略治理。不是按钮显示名、API方法或任意可改编码的同义词。开发者需理解，业务管理员主要感知可读意图与条件。应通过关联及只读技术详情追踪，不应塞入导航parent_id；客户可定制文案分类，不能借修改数据库将真实接口重绑为更弱动作。当前资源管理不是完整Action CRUD控制台。

### 2.7 数据资源 Data Resource

PBAC中的具体业务对象、可信属性及数据谓词存在于领域模型与PolicyModel，不等于menu/ui_action记录。对象有自己的业务生命周期和数据授权价值；业务用户感知项目/订单等实体，无需理解通用元资源。对象范围不应放进导航树或为每个表格区域创建万能资源记录。本轮未证实统一DataResource管理界面或所有业务域覆盖，不将目标文档当已实现。

## 3. 信息架构评审

推荐保持“同工作台、不同关系”：menu.parent_id组织导航；UI归属页面、TAB包含按钮；调用依赖为MENU/UI_ACTION→API多对多边；访问要求关联permission；角色显式选择与业务条件是授权关系；最终Action+对象事实由PDP/PEP裁决。这些不能全部装进parent_id，也不能从UI父链推导角色继承。

现存树只适合目录、页面及可授权页签/按钮的包含投影。API、稳定业务动作、数据对象以关联及专门视图呈现。共享API不复制定义；当前没有真实跨页面复用同一UI节点的需求证据，不增通用图编辑器。未来如有嵌套TAB/操作组，需要从页面组合、授权父闭包、存储验证到投影同步演进，不能仅放开父字段。

### 七场景结论

1. 简单管理：页面→查询/新增/修改/删除叶子结构成立，查询不承载其他按钮。多个API依赖与当前业务判断分别保留。
2. 多页签：用户治理是合适实例。两TAB分别有查询/操作，独立导航选择合理；当前正常创建TAB是缺口，不能用迁移种子代替。
3. 主子表：主/子记录是业务对象，区域默认只是布局。仅独立查询或操作的区域登记相应动作/入口；当前无REGION类型不是缺陷。
4. 详情：独立URL可隐藏Page，已有页面内抽屉可维持操作入口；附件、审批记录按实际动作控制，不强制各区都是菜单。当前复杂实例运行行为待验证。
5. 复杂操作：一个按钮可以调用多个API；多端点依赖不提供跨API事务或最终业务许可，预检/提交/异步均需各自原始凭据与最终PEP。
6. 共享API：一个端点关联多个owner，反查仅显式登记入口；未登记、后台调用不在图内，不得宣称完整调用图。
7. 不同用户：系统管理员看结构及完整关系；权限管理员默认看入口/要求/角色关联；业务管理员看受管意图与条件；普通用户不需控制面；前端开发看路由/组件/组合；后端开发看HTTP/动作/执行点。推荐差异化信息层级而非六套页面或额外六类权限。

## 4. 产品设计评审：独立意见与任务定位

产品设计师认为产品价值是回答“入口在哪里、依赖什么、为何配置后未生效”，当前分类维护有价值，不属于无意义拆分。缺口是用户无法完成宣称支持的TAB创建，以及关联名称与真实能力边界不清。

信息架构师独立强调“统一管理”不能等同“统一类型树”；目录/页面是导航和组合，按钮是交互，API是协议入口，业务Action是意图，数据对象是业务事实。可以在一个工作台调查，但不应强行同字段同生命周期。

职责边界：资源管理维护定义、组合和显式依赖；菜单管理若保留应复用同一menu写链，不建立第二真相源；角色配置权限负责显式导航选择及业务授权来源；策略治理负责条件、发布和独立治理。不建议为降低一次授权操作点击而在资源保存时暗中发布策略或授角色。

创建后的效果需明确：新增目录影响组织；新增页面引用已有路由组件；TAB/按钮只是已实现入口定义；API只是已部署入口登记。资源保存、角色分配、业务条件满足是不同环节，不能许诺“一次新增立即所有人可用”。

## 5. UI设计评审

合理：四视图为不同任务提供列表与结构视角；方法/URI已拆列、层级有缩进、省略可查全文，数据区独立滚动方向正确。UI设计师建议名称优先中文title，内部name改称资源编码；actionKey统一叫操作标识。

表单按身份（名称/编码/类型）、归属（页面/页签）、运行映射（路径/组件/方法）、状态分组。MENU和API不同表单合理；TAB/BUTTON可共享条件表单。无需为视觉统一给API加菜单图标、给按钮加HTTP字段。

信息密度及操作大小不一致属于P3，除非实际窗口发现关键操作不可达。现有截图只证明表头换行和局部裁切，不能据此宣布功能不可用。主列表保持行快捷入口，树/详情复用维护组件；API反查“重新读取”全宽的视觉权重可减，但不是安全缺陷。

状态应区分加载、网络失败、无结果、无读权、不可见/不存在、字段错误、版本冲突、停用及关联异常。未找到或不可见是必要的非披露表述；不为“更清楚”泄露隐藏资源。通用503独立页与局部列表读取失败应按依赖范围区别，不能把任何局部失败都踢走整个工作台。

## 6. 交互体验评审：十项任务走查

下述“步骤”为当前入口及源码推演，不等于写入成功。标明实走范围，所有优化仍需要服务端授权。

### T01 创建目录

目标组织入口；入口目录与页面→新增。步骤填编码、标题、父目录及显示项，当前component空推断目录。实走到表单，未提交。预期成功应提示对象及保持父定位；异常为必填、父不可见、同名/路径或权限拒绝。认知负担在隐藏的类型推断，可能把漏填组件的页面建成目录。建议显示类型决定与字段错误，不增加无价值确认。

### T02 在目录下创建页面

目标挂载已实现页面；入口目录上下文新增或列表新增选父。填路径、组件、父、显示配置；实走表单，保存未验。当前编辑保留type而新建依component推断，需解释。组件不存在不能假装生成成功；需组件选择/受控校验与返回原目录。外链、重定向页面真实支持范围待验证。

### T03 页面配置多个页签

目标拆分独立业务视图；入口页签与按钮→新增。实际类型只读按钮，流程在类型选择即阻断，不能完整模拟成功。应创建时选TAB、归属PAGE、排序；无嵌套TAB。验收创建两个TAB、读回、树及角色配置显示、运行页面按授权投影，再清理。

### T04 页签配置按钮

目标为平台用户添加入口；入口新增→选用户治理→所属页签。实际候选空，尽管真实列表200和DB有TAB，流程阻断；根因见R02。修复后只列同页可读启用TAB，按钮允许直接归PAGE。父不可见时保留已有关系并明确限制，不自动清除；后端重新验证同作用域及合法关系。

### T05 为业务操作关联后端API

现有入口实际是MENU/UI_ACTION行“调用接口”，不是独立BusinessAction编辑器。读取声明、查端点、多选、携expectedRevision保存。源码具备CAS及独立读取/写入，真实变更未做；同日反查读证据存在。异常包括403、TOTP、端点不可读、409；建议在面板内分别反馈并允许重读对比，不把选择API当授业务权。

### T06 修改资源层级

入口编辑所属父项；不是拖拽树。后端有循环、同页/同作用域及引用保护，但合法父类型未对齐。用户期望保存后树与授权一致，当前R03可能破坏；未提交。先修契约，再显示影响、校验失败定位，不因改父自动补角色授权。

### T07 移动资源

当前是修改父字段的任务，没有已证实独立移动命令。跨页需新页面/路径及父关系，UI更改页面会清父。已有显式授权的拓扑改动被阻断是安全取舍。提示需说明受控解除路径；不能把普通拖拽当安全无中断迁移。原子迁移如确有需求，另设逐角色/父链授权、修订号、审计及版本的专用命令。

### T08 删除有引用资源

入口选择删除→确认；本轮未点确认、未删。源码对子项、API依赖、显式导航引用有保护。当前确认只描述对象/数量，用户难知为何拒绝。建议只读影响摘要及可见解除入口，保持无权引用非披露；取消无写，失败原数据不变。没有“删除后撤销”证据，不宣称支持undo。

### T09 查询API使用方

入口后端API→关联资源。当前显示显式页面/页签/按钮owner、所属页面/页签；已有同日读取200证据。目标若是所有业务Action/后台调用，当前不能完成。必要来源权限不足可能整体403，不是已实现部分结果模式。建议命名“关联页面与操作入口”，可授权定位回原对象；空状态不声称绝无引用。

### T10 查询页面涉及的权限资源

入口树选页面→页面关联、访问要求；按钮要求与API依赖需继续进入。源码支持分散调查，不是全量权限汇总。多抽屉切换且页签被叫按钮增加成本；建议页面只读关系摘要，显示范围及继续定位。汇总必须当前PBAC可读且分开导航/要求/业务最终判断，不能把可见集合当全集。

HCI结论：先修流程阻断，保留上下文、就地反馈及风险解释，再谈少点一步。取消/关闭不等于删除撤销；权限变化保草稿也不能保留已失读权内容。

## 7. 权限架构与工程实现评审

权限架构师确认：HTTP绑定承担方法/路径/ID及作用域准入，统一目录未知/歧义默认拒绝；CarrierTransaction进一步校验当前主体、scope、原始认证/TOTP并调用最终PBAC。导航选择、业务来源条件、数据对象策略并未被统一成一个checkbox。没有足够证据在本轮宣称存在已证实越权漏洞。

软件架构师确认：MENU、UI_ACTION、API分别维护，依赖关系有revision CAS，变更有审计和runtime版本；这不等于定义属性全部有客户端CAS或完整版本回滚。JSON Long→字符串与TS number声明造成真实候选缺失，是边界契约问题，不是PBAC拒绝。

稳定业务动作与执行点应由模块拥有并通过唯一注册目录消费；数据库可维护资源属性、要求与依赖，不能不受控改变Controller实际行为或将其绑定为弱动作。资源层级父链应复用现有领域契约，不新增重复Manager，也不为每个按钮生成新的授权类。

资源要求的分组、否定及依赖声明须完整保留。前端CONDITIONAL投影不等于最终允许；显示按钮、API可读、对象操作允许是不同判断。一个复杂操作调用多个API时，各端点及最终对象PEP仍执行，不凭导航勾选放行；列表输出和计数仍受当前可信范围谓词约束。

定义写入未有expectedRevision造成陈旧表单覆盖风险，锁只串行化，不识别旧意图。规模方面API反查受有界读取预算保护，但需实测大目录成本；不能为性能移除逐来源授权或返回隐藏引用数。数据库FK/唯一约束全覆盖及旁路写链，本轮未完整审计，标待验证。

## 8. 八类一致性联合结论

1. 概念：基础分类合理，name/title、载体/资源、TAB统称按钮存在可证混用；R06/R08。
2. 视觉：已有层级及分列基础，同任务密度未统一；视觉偏好不升级为安全缺陷，R14。
3. 交互：独立属性/要求/依赖正确；切视图丢查询已复现，草稿watch风险源码确认，R04/R05/R09。
4. 结构：保存允许关系与领域目录不一致，是真实契约问题；当前启用数据未发现违规，R03。
5. 权限：导航与最终PBAC分离合理；需以实际撤权/恢复验收证实所有入口，不能据本轮只读证明全覆盖。
6. 数据：Long字符串与number比较已导致候选缺失；定义CAS风险与现有依赖CAS须分开，R02/R11。
7. 生命周期：启停、引用阻断、审计存在；无完整撤销/版本恢复证据，移动影响解释不足，R10。
8. 认知：专业控制面对管理员/开发有价值，但不是普通业务用户需要理解的模型；分层信息优于一刀切隐藏技术信息。

## 9. 多专家交叉质疑与联合决议

### 争议A：只允许TAB做按钮父项会否牺牲扩展性

产品/IA担心未来操作组与嵌套TAB；权限/工程指出现有RoleNavigationCatalog已明确按钮叶子、TAB归页面。争议根源是把未来可能性当当前合法关系。最终按现有契约修CRUD和候选；GROUP/嵌套TAB仅真实需求时另评完整演进。代价是未来扩展需要改多处契约，但优于当下保存破坏授权目录。

### 争议B：统一详情是否更易用

产品/IA希望页面上下文集中，HCI反对强制树→详情→编辑→关联增加步骤。最终保留行快捷入口，并与详情共享对象上下文和维护组件；调查复杂关系用详情，单次改属性直接进入。代价是状态管理更复杂；不复制第二写链，也不承诺单详情必然更快。

### 争议C：保草稿还是撤权立即清理

HCI优先不丢输入，权限专家要求撤读后不能继续看旧数据。最终同主体同作用域且仍可读才保留；撤写禁提交，撤读清敏感对象与草稿，换身份/作用域全清。恢复权限后重验版本、当前PBAC/TOTP，绝不自动提交。查询词/展开ID也可能敏感，默认内存、不跨身份持久化。代价是动态授权状态机更细，需要迟到响应及并发测试。

### 争议D：统一管理是否应合并表和权限含义

UI希望简洁，工程/权限强调不同生命周期和最终PEP。最终统一工作台/术语/定位，保留分类模型、专用控制面、多对多依赖；不造万能资源表或把所有业务对象树化。代价是用户仍须理解“定义、分配、条件”三件事，需渐进说明而非隐藏语义。

### 争议E：API反查叫业务操作使用情况是否更直观

产品认为短词好读，架构指出当前只有MENU/UI_ACTIONowner，非所有Action/调用方。最终称关联页面与操作入口，一次说明显式依赖范围，未来有真实Action绑定时另分区。代价是标题略长，但避免影响分析错误。

### 争议F：动态灵活配置与稳定代码绑定

业务定制需要改名称分类及要求；权限专家不接受任意重绑真实API至较弱动作。最终显示属性可治理，业务意图/执行点契约由模块声明，客户新增行为通过明确扩展及策略流程。配置不能代替实现，稳定契约不等于每次文案修改都改源码。

## 10. 问题清单与开发验收标准

严重程度P1为核心流程/领域契约优先修复，P2为重要可用性或一致性风险，P3为低风险视觉收口。严重性与证据强度分别记录；P1源码风险不冒充已复现故障。以下均为建议任务，未在本轮实施。

### R01 新建页签契约不完整

- 严重程度 / 优先级：P1。
- 性质与证据强度：实际功能缺陷；页面与源码确认。
- 当前实现依据：[ResourceForm.vue:6](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:6)；[CarrierCommands.java:12](/Users/bliu/code/tiny-platform/tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/dto/CarrierCommands.java:12)；[CarrierRows.java:28](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/CarrierRows.java:28)。
- 问题及影响范围：无法通过普通创建流程完成页面→多个页签；数据种子能建不等于产品能建。
- 推荐改进：类型贯通表单、TS、DTO、服务及持久化；创建显式选择 TAB/BUTTON，类型转换另设边界。
- 验收标准：创建 TAB→重读仍为 TAB→授权树展示→可作为同页按钮父项；不生成侧栏菜单；TOTP/PBAC/清理均验。

### R02 所属页签候选因 JSON ID 类型不一致而为空

- 严重程度 / 优先级：P1。
- 性质与证据强度：本轮实际页面复现并由源码闭合。
- 当前实现依据：[JacksonConfig.java:48](/Users/bliu/code/tiny-platform/tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/jackson/JacksonConfig.java:48)；[carrier.ts:9](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/carrier.ts:9)；[ResourceForm.vue:50](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:50)、[ResourceForm.vue:78](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:78)。
- 问题及影响范围：用户治理有2个启用页签，选择页面后父项仍暂无数据，阻断核心归属配置。
- 推荐改进：统一 ID 边界契约。建议 BIGINT 全链字符串；若局部转 number 必须校验安全整数。禁止用 == 或无检查 Number 掩盖。
- 验收标准：真实字符串响应下候选出现；新建/编辑父链、Set/选择键一致；超安全整数不丢精度；同页同作用域约束保留。

### R03 父链写入与授权目录领域规则冲突

- 严重程度 / 优先级：P1。
- 性质与证据强度：源码确认可达风险；未提交非法结构。
- 当前实现依据：[ResourceForm.vue:78](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:78)；[PbacCarrierAdministration.java:144](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java:144)；[RoleNavigationCatalog.java:43](/Users/bliu/code/tiny-platform/tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/navigation/RoleNavigationCatalog.java:43)。
- 问题及影响范围：CRUD允许同页普通按钮成为父项，领域目录却拒绝按钮子项，可能阻断后续授权目录读取；当前启用异常关系数为0。
- 推荐改进：按现有契约统一 PAGE→TAB/BUTTON、TAB→BUTTON、BUTTON叶子；TAB不可嵌套。后端、候选、树、列表同一语义。
- 验收标准：直接API提交按钮父项/嵌套TAB拒绝；合法父链保存重读；跨页/跨作用域/循环拒绝；存量盘点为0，不自动补授权。

### R04 普通授权版本变化可能清空未保存草稿

- 严重程度 / 优先级：P1。
- 性质与证据强度：源码风险；本轮未触发授权写入实测。
- 当前实现依据：[CarrierManagement.vue:195](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/CarrierManagement.vue:195)；[ResourceForm.vue:39](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:39)；[PageRelations.vue:51](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/PageRelations.vue:51)。
- 问题及影响范围：context含permissionsVersion，watch关闭抽屉并重置；影响长表单连续性，但不能据此认定本轮已复现数据丢失。
- 推荐改进：同身份同作用域重新授权后保留仍可读草稿；撤写禁提交，撤读清敏感数据，换身份/作用域全清；提交重验TOTP/PBAC/版本。
- 验收标准：无关版本更新不关抽屉；撤写立即拒绝提交；撤读/换身份无旧数据闪现；迟到响应不回填；认证时间不续签。

### R05 切换资源视图丢失筛选上下文

- 严重程度 / 优先级：P2。
- 性质与证据强度：本轮实际页面确认。
- 当前实现依据：[resource.vue:4](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/resource.vue:4)。
- 问题及影响范围：精确查询新增平台用户后切API再返回，查询字段清空；跨视图调查需重复定位。
- 推荐改进：同稳定主体同作用域保存内存中的页签/查询/页码/展开；数据重新PBAC读取，身份作用域切换清理，不默认localStorage。
- 验收标准：往返四视图定位保留；结果缩减页码校正；退出/换域无缓存结果或敏感查询泄漏。

### R06 页面关联视图与主列表解释同一关系不一致

- 严重程度 / 优先级：P2。
- 性质与证据强度：源码确认；跨页情形待构造验收。
- 当前实现依据：[PageRelations.vue:4](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/PageRelations.vue:4)；[PageRelations.vue:39](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/PageRelations.vue:39)。
- 问题及影响范围：TAB被统称按钮，父项仅当前50条内解析；另一页父项显示未加载，主列表却有跨页解析。
- 推荐改进：统一资源名称/类型/所属页面/所属页签；复用受控父名称解析及不可见语义，不复制第二关系算法。
- 验收标准：父项跨分页仍显示可读名；TAB/按钮可辨；无权不泄露存在及名称；全部入口同一结果。

### R07 目录/页面类型由组件字段隐式决定

- 严重程度 / 优先级：P2。
- 性质与证据强度：认知及契约取舍；不能称目录无法创建。
- 当前实现依据：[MenuForm.vue:447](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/menu/MenuForm.vue:447)。
- 问题及影响范围：新建有component为页面、空为目录，编辑保留原type；用户难预判漏填组件的结果。
- 推荐改进：先明确显示最终类型；按真实路由支持决定显式目录/页面及路由方式。类型转换独立评估引用，不开放无约束转换。
- 验收标准：新建前可辨类型；空组件误建有字段反馈；合法外链/重定向路由先确认再覆盖；编辑不意外转换。

### R08 内部编码、显示名称和操作标识术语混用

- 严重程度 / 优先级：P2。
- 性质与证据强度：源码及现有页面事实。
- 当前实现依据：[ResourceForm.vue:3](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:3)；[PageRelations.vue:4](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/PageRelations.vue:4)。
- 问题及影响范围：name称名称、title称标题；树主要显示中文，列表主要显示英文；载体/资源、按钮/页签混称增加学习成本。
- 推荐改进：统一资源名称(title)、资源编码(name)、操作标识(actionKey)、所属页面、所属页签、访问要求、调用接口；高级代码细节折叠。
- 验收标准：用户治理同一对象在四视图与配置权限的中文名称/类型/归属一致；技术编码仍可查。

### R09 查找仅内部名称精确匹配且失败恢复不足

- 严重程度 / 优先级：P2。
- 性质与证据强度：源码确认；未将当前页过滤误当全局查询。
- 当前实现依据：[CarrierManagement.vue:4](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/CarrierManagement.vue:4)；[ResourceForm.vue:54](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:54)；[ResourceForm.vue:93](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:93)。
- 问题及影响范围：使用者按中文名、方法、URI找资源困难；必填return可能无字段定位；候选读取失败缺就地重试，抽屉外错误可能被遮挡。
- 推荐改进：服务端提供有界title/code/method/URI筛选；字段校验与抽屉内错误；候选重试不清已有关系，403/409/网络失败区分。
- 验收标准：跨分页按中文与路径可定位且计数口径一致；缺字段聚焦提示；失败保留仍可读输入；无权与不存在不泄露。

### R10 移动/删除的保护存在，但缺少可理解的影响说明

- 严重程度 / 优先级：P2。
- 性质与证据强度：设计取舍；后端保护源码确认，删除未执行。
- 当前实现依据：[ExplicitNavigationReferenceGuard.java:21](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ExplicitNavigationReferenceGuard.java:21)；[PbacCarrierAdministration.java:84](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java:84)；[ApiDependencyStore.java:16](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ApiDependencyStore.java:16)。
- 问题及影响范围：显式授权引用阻断拓扑修改，子项/API引用阻删合理；通用失败难指导管理员处理。
- 推荐改进：只读预检并解释可见引用、阻断原因和解除入口；隐藏引用不泄露。短期不自动级联撤权、重授或移动。
- 验收标准：有引用删除/移动被拒且数据不变；提示合法下一步；无权不返回隐藏角色清单；取消确认无写入。

### R11 资源属性定义缺少陈旧客户端版本检测

- 严重程度 / 优先级：P2。
- 性质与证据强度：源码一致性风险；未双会话复现。
- 当前实现依据：[CarrierCommands.java:12](/Users/bliu/code/tiny-platform/tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/dto/CarrierCommands.java:12)；[PbacCarrierAdministration.java:82](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java:82)。
- 问题及影响范围：事务锁串行化当前写入，但不能识别旧表单覆盖；不能泛称全系统没有CAS，API依赖和角色导航已有修订号。
- 推荐改进：先双编辑复现，再为定义写入增加明确version/ETag及冲突处理；与既有依赖修订号分域。
- 验收标准：A改标题后B用旧表单改排序获409且不覆盖A；重新读取/合并明确；PBAC/TOTP仍在提交时校验。

### R12 API反查范围易被误解为完整业务调用图

- 严重程度 / 优先级：P2。
- 性质与证据强度：当前能力边界；容量风险待验证。
- 当前实现依据：[PbacMenuAdministration.java:57](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/PbacMenuAdministration.java:57)；[ApiDependencyStore.java:29](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ApiDependencyStore.java:29)。
- 问题及影响范围：当前仅反查显式MENU/UI_ACTION依赖，不含所有业务动作、Worker、内部调用；读取所有可见候选再过滤存在规模预算。
- 推荐改进：命名关联页面与操作入口并说明范围；保留受控读取。另按真实规模评估候选预算和按依赖ID查询，不能改为泄露全量引用。
- 验收标准：共享API返回多个可见owner；缺必要读源403而非伪空；不报隐藏总数；规模测试与查询成本单独记账。

### R13 访问要求编辑器暴露技术细节，语义说明不足

- 严重程度 / 优先级：P2。
- 性质与证据强度：产品可理解性；分组与否定能力已存在。
- 当前实现依据：[CarrierRequirementsEditor.vue:5](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/CarrierRequirementsEditor.vue:5)。
- 问题及影响范围：数字权限ID、组号及取反难读；空要求/未声明API依赖/当前业务允许不能混为一谈。
- 推荐改进：按可读权限名与编码、分组AND/OR及否定预览表达；保持原始完整结构，无权名称不补查泄露。
- 验收标准：含多组否定保存重读无语义丢失；空/未声明/不可见分别说明；不把条件预览当实际PDP允许。

### R14 列表密度、表头和操作视觉权重不统一

- 严重程度 / 优先级：P3。
- 性质与证据强度：视觉取舍；现有截图部分确认，非已证实功能阻断。
- 当前实现依据：[CarrierManagement.vue:20](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/CarrierManagement.vue:20)；[ResourceHierarchy.vue:11](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceHierarchy.vue:11)。
- 问题及影响范围：不同操作按钮尺寸、资源类型表头换行、反查重新读取全宽；截图局部裁切不证明操作不可到达。
- 推荐改进：统一同层级工具栏与单行标题优先；各表按任务分配宽度，长内容全文可达；避免为统一强塞相同列。
- 验收标准：常用窗口及缩放下标题可辨、操作键盘可达、数据区滚动且表头稳定；若真有遮挡再升级P2。

## 11. 优化方案、成本与执行顺序

### 方案A 最小改动

修R01/R02/R03；统一PageRelations类型与父名解析；补候选失败与字段错误。沿现有MENU/UI_ACTION/API和注册目录，不增Manager/通用资源表。收益是管理员能完成页面→TAB→按钮的真实流程；工程复杂度中等，类型字段贯通需要DTO/前端/持久化同步，是否DDL按真实现有列判断。已有presentation_kind不代表无需应用重启验证；如新增迁移必须真实SpringLiquibase启动验收。父规则修正前只读盘点存量，现有异常0不能免除提交校验。此方案改善核心建模，不完整解决草稿/版本/长任务体验，长期维护负担较低。

### 方案B 渐进优化（推荐）

在A后修R04/R05/R06/R08/R09，统一受控关系解析和ID适配；页面为调查上下文，列表保留快捷维护；增加安全保草稿、冲突恢复及可见影响预检，按R11补定义客户端版本。收益覆盖真实工作连续性；工程复杂度中等到较高，主要在授权状态变化、迟到响应、ID接口契约和并发，而非列宽。迁移成本以API契约和必要版本列为主，不整库重建、不自动重授。采用统一注册目录及领域父链规则可减少重复判断，长期维护更可控。

### 方案C 长期架构演进

仅出现明确业务需求时加入复合页面/操作组、受控无中断移动及更丰富Action→API关联。以类型化关联与模块拥有的动作模型演进，不默认做通用图引擎、低代码DSL或万能DataResource CRUD。收益是支持确需独立治理的复杂组合；复杂度、迁移和维护成本最高，需类型/策略/角色父闭包/运行时/审计一起改。没有真实任务与规模证据时不作为A/B前置；现有架构可作演进基础，当前契约缺陷未修之前不应宣称生产级闭环。

### 推荐任务顺序及实际验收计划

1. 先记录用户治理相关载体/依赖/角色选择基线；修ID及TAB字段，使用真实Jackson响应fixture，不以TS类型断言代替运行值。
2. 按当前领域合同修父约束，单测覆盖非法关系，但交付须在IDEA DEBUG/npm dev实际创建临时PAGE/TAB/BUTTON、保存重读及配置权限树核对；租户与平台分别验，不能以共享逻辑代替。
3. 同会话验证显式导航授权、最终API/对象PBAC拒绝、恢复；必要写入保持近期本人TOTP，不绕过。测试对象使用项目命名规范，写前基线，已提交通过业务接口补偿，保留审计并核残留。
4. 动态验证无关权限版本不丢仍可读草稿、撤写立即禁提交、撤读/换域清理；真实双编辑验证CAS。不要靠延长超时或关闭刷新解决。
5. 再做检索、关联定位、影响预检和视觉；按常用窗口及键盘路径验收，而非截图看起来整齐即可。

本轮为评审未执行上述写入验收，不能标“已完成待用户首次启动”。后续含DDL/seed的开发必须实际启动SpringLiquibase；若环境缺失明确记阻塞，不能以测试绿替代。

## 12. 最终评审结论：十个问题的明确回答

1. 当前资源分类是否合理？基本合理，反映导航、交互和协议入口差异；TAB普通创建及术语仍不完整。业务Action、数据对象不是新增两类UI节点的理由。
2. 当前资源层级是否合理？PAGE→TAB/BUTTON、TAB→BUTTON合理；CRUD与领域约束不一致必须修。当前没有证据证明已有非法启用数据。
3. 目录、页面、页签、按钮、API是否统一管理？可统一工作台与检索上下文，不应合并所有表、字段、父关系与授权含义。
4. 哪些适合树形？目录、页面、具有独立展示价值的页签和按钮；树只表达导航/组合投影，按钮叶子。
5. 哪些适合关联管理？UI入口→API、API→多个owner、访问要求→permission、稳定Action→执行点；数据对象按领域模型治理。
6. 哪些需要独立授权？独立页面/子视图/业务入口可显式导航授权，API及业务Action/对象需相应准入与最终PBAC。是否拆独立权限由业务边界而非每个控件决定。
7. 哪些仅UI组织结构？无独立业务边界的布局区、纯样式TAB、展开/取消等可仅UI；项目现有显式目录选择仍保留，不把UI组织等同业务权。
8. 是否概念混淆？有。TAB统称按钮、内部name称名称、Action与UI动作、API反查与完整调用图容易混淆，应统一语言与范围说明。
9. 是否支持复杂业务页面？现有模型可表达多页签、多个按钮/共享API；不是主子表/嵌套组合的通用构建器。具体复杂页面运行及覆盖仍待验证。
10. 是否适合长期架构？分类控制面、统一注册目录、最终PBAC与多对多关联适合作为基础；先修契约和安全状态连续性，再按实需渐进演进。不建议推倒重做或无限泛化。

## 附录A 关键源码索引

- [resource.vue:4](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/resource.vue:4)
- [ResourceForm.vue:6](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:6)
- [carrier.ts:9](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/carrier.ts:9)
- [JacksonConfig.java:48](/Users/bliu/code/tiny-platform/tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/jackson/JacksonConfig.java:48)
- [CarrierCommands.java:12](/Users/bliu/code/tiny-platform/tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/dto/CarrierCommands.java:12)
- [CarrierRows.java:28](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/CarrierRows.java:28)
- [PbacCarrierAdministration.java:144](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java:144)
- [RoleNavigationCatalog.java:43](/Users/bliu/code/tiny-platform/tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/navigation/RoleNavigationCatalog.java:43)
- [PageRelations.vue:39](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/PageRelations.vue:39)
- [MenuForm.vue:447](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/menu/MenuForm.vue:447)
- [ApiDependencyStore.java:29](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ApiDependencyStore.java:29)
- [ExplicitNavigationReferenceGuard.java:21](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ExplicitNavigationReferenceGuard.java:21)
- [CarrierTransaction.java:52](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/CarrierTransaction.java:52)
- [RoleNavigationGrants.java:68](/Users/bliu/code/tiny-platform/tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/RoleNavigationGrants.java:68)
- [HttpOperationBindings.java:12](/Users/bliu/code/tiny-platform/tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac/HttpOperationBindings.java:12)
- [PbacHttpBindingCatalog.java:99](/Users/bliu/code/tiny-platform/tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac/PbacHttpBindingCatalog.java:99)
- [OperationRegistry.java:14](/Users/bliu/code/tiny-platform/tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/OperationRegistry.java:14)
- [PolicyModel.java:142](/Users/bliu/code/tiny-platform/tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyModel.java:142)
- [PbacMenuAdministration.java:57](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/PbacMenuAdministration.java:57)

现行规则使用AGENTS.md、.agent/src及授权文档地图；PBAC目标设计是目标契约，不将尚未实现部分写成当前态。PBAC_V4_PROJECT_IMPLEMENTATION_REVIEW_20261018.md已按用户要求视为未来方向，不作为本轮当前实施证明。

## 附录B 独立意见、交叉记录与证据

- [产品设计师 / 信息架构师：独立与交叉意见](./reviews/resource-management-20261020/product-ia-independent-and-cross-review.txt)
- [UI设计师 / HCI专家：独立与交叉意见](./reviews/resource-management-20261020/ui-hci-independent-and-cross-review.txt)
- [权限架构师 / 软件架构师：独立与交叉意见](./reviews/resource-management-20261020/authorization-engineering-independent-and-cross-review.txt)

独立稿中的早期假设保留作审议轨迹，最终以本报告及稿末校正为准：特别是父链合法类型、目录可以创建、API反查范围、草稿风险未实时复现。未把专家标签当真实外部专业人士背书。

本轮新增的仅为评审文档、截图和摘要；无应用源码重构、无新增业务授权、无业务测试数据提交。无需清理临时角色/资源；临时浏览器验收标签应关闭，审计保留。真实性尚未验证的写入任务已列入后续验收标准，不能据此认定整体功能通过。

## 附录C 本轮页面截图

只读打开表单，未保存。下图可直接核对类型只读为按钮，以及选择用户治理后父页签候选为空；截图不是创建或权限变更成功证据。

![选择用户治理后的父页签候选为空](/Users/bliu/code/tiny-platform/docs/reviews/resource-management-20261020/parent-candidates.png)

## 后续实施记录

2026-10-20：R01/R02/R03已按两worker实施并完成本地平台、租户页面创建/重读/授权树及清理验收；另修复实际发现的Ant Form model缺失。原评审保留为修复前快照，具体范围与尚未执行矩阵见[实施验收记录](./TINY_PLATFORM_RESOURCE_TAB_CREATION_ACCEPTANCE_20261020.md)。
