# 角色授权交互只读评审

日期：2026-11-05。仅静态阅读当前源码与规则源93；未修改实现、授权或数据库，未执行页面写入。当前实现与建议目标分别记录。

## 当前结论

两个页签是同一角色业务来源的两种编辑路径，并非“功能权限”和“数据权限”的清晰分工。功能页已经保存业务条件；业务页仍可增加/撤销业务permission，同时编辑通用条件和授予上限。因此重叠确实存在，但不能据此取消数据权限维度。

- `tiny-platform-ui/packages/access-control-ui/src/pages/role/ResourceTransfer.vue:7`：两个radio页签。14行是业务permission穿梭树；28行起按permission编辑授权条件JSON及授予上限。
- `NavigationGrantEditor.vue:315`：将展示增减与businessConditions/removeBusinessPermissionIds一起发给writeRoleNavigationGrants。它不是纯展示配置。
- `NavigationBusinessLinks.vue:10`：从入口requirements按组选择完整方案，再逐permission配置范围。当前简易范围只支持全部、特定产品编码、特定平台账号；已有自定义条件只读保留。不能称为已完成通用数据权限编辑器。
- `ResourceTransfer.vue:288`：第二页生成GrantConditionBatch，经`role.vue:857`调用writeGrantConditions；870行成功后关闭整个抽屉。
- `api/role.ts:96`：GrantConditionView/Addition/Batch保存permission及条件；121行NavigationGrantDelta同时含导航和条件。后端`RoleNavigationGrantUseCase.java`接收复合命令，`RoleNavigationGrants.java:67-87`同事务复用条件写入服务，并非两套独立后端授权模型。

## 草稿与同步缺口

1. 第一页自持selected、businessConditions和businessRemovals，第二页自持rightKeys和conditionDrafts。切换仅v-show，没有共享同一草稿。
2. 第一页保存只重读自身permissions；第二页只在open/roleId变化时重载（ResourceTransfer:333），没有显式跨页保存同步。旧条件修订应由后端拒绝，不能因此认为交互已经闭环。
3. 第二页保存成功关闭父抽屉，会连带卸载第一页未保存草稿。缺少整份变更摘要与明确的草稿处置。
4. 父抽屉关闭和顶部切换以父saving控制；子NavigationGrantEditor自己的saving没有统一汇总，存在操作状态不一致。
5. NavigationGrantEditor:348在permissionsVersion变化时复查读取并保留草稿；ResourceTransfer:108将同一版本变化视为上下文变化直接清空并关闭。两个策略不一致。
6. 重新读取会清空第一页面草稿，当前没有统一的未保存更改确认。
7. 二次验证异常两条路径均保留草稿并要求手动重提，这项已有；应在统一草稿后保留。

## 最小产品目标

- 功能权限回答允许的业务动作；数据权限回答这些动作对应记录范围和字段能力。可以分成两个视图，但共同编辑一份授权草稿。
- 功能视图选择能力；数据视图展示已选能力及其作用对象和动作，不再次独立勾选同一permission。后台无UI入口能力仍须有明确入口，不能遗漏。
- 导航是可见入口选择；选择功能所需父链、前置读取及共享动作影响在提交摘要中展示，不把每个API交给客户选择。
- 授予上限回答“可授给别人什么”，与业务使用范围分区，继续遵守独立治理来源，不能自动从本人数据权限推导。
- 通用主体/环境约束不应全部标成数据范围；没有对象属性支持的目录资源不展示伪数据权限表单。
- 现有自定义条件保留原义；字段可读/可改/脱敏在本组件中没有完整配置证据，需明确标未实现而非靠重命名宣称完成。

## 完整交付验收标准

1. 同一动作在两个视图看到同一草稿范围，切换不重复配置；查看与编辑能配置不同范围。
2. 增加功能、导航依赖、条件修改和明确撤销在一次提交摘要中可核对，原子保存成功后两个视图同时回读。
3. 任一来源修订/目录修订冲突时整次不部分生效，草稿保留并提供可理解的差异和手动重提。
4. 保存中所有视图切换、关闭和重复提交状态一致；关闭/重新读取有未保存草稿保护。
5. 二次验证完成仅更新验证状态，保存仍由用户确认；撤权及身份作用域变化正确失效，不能误提交旧草稿。
6. 范围内读取保存成功，越界拒绝；撤销编辑后旧会话不能保存，独立查看继续按自身范围工作。
7. 后台能力、共享permission、否定要求、多授权方案和自定义条件都有回归，不能因简化客户界面弱化语义。
