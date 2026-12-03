# 受限编辑功能、独立查看与撤权闭环验收

2026-11-04，原 IDEA dev DEBUG（最终进程82248）、npm dev、实际 tiny_web。测试前该专用产品记录为0；既有4191/3298测试来源已清理。本次仅使用专用角色4192、账号3299和产品 `RV20261031DEMOAUTH`，未修改管理员或审批人。

## 真实前端授权

仅勾选“编辑示例数据”，在功能范围表单输入一次产品编码。页面从正式489配置派生21721的固定 `RESOURCE.id=dataset` 前置条件及完整导航父链；没有人工为列表填写条件，也没有选择21722独立查看。用户当次确认后点击“保存本次配置”，真实PUT返回200（trace `681108c4a31115b057829e094a24db61`）；正式回读确认22027产品范围与固定前置均匹配，21722仍不存在。分配申请15由独立审批人正式批准。

初始状态下，3299的 `purpose=edit` 列表200且含唯一测试记录7，`/7/edit`为200，独立详情 `/7` 为403。该用户确实在页面查询到记录并点击编辑，打开完整编辑表单。

## 保存及撤权

随后通过正式统一命令，仅为同一测试角色增加同一产品范围的独立查看21722，作为独立能力对照。受限用户真实prepare/commit保存200；将拟保存对象产品改为范围外时403，回读原记录修订与产品均未变。

通过统一命令同时撤销22027及编辑入口，保留21722。相同旧Cookie、撤权前已准备命令的commit403；新prepare403、编辑详情403、`purpose=edit`列表403。独立详情200、当前身份200。实际页面编辑入口消失，只剩查看，点击后只读详情正常打开。没有通过重新登录掩盖撤权结果。

## 补偿清理

正式删除记录7；独立撤销审批16清理3299→4192分配；统一命令清空所有展示与业务授权；角色4192停用保留审批历史；3299软删除。最终再次回读导航选择0、业务权限0、该产品测试记录0，旧测试会话401。账号/审批历史按既有软删除与审计设计保留，未直接改库。

## 证据

- `restricted-user-evidence.json`：白名单裁剪后的状态、修订、条件和trace，未保留预检签名、挑战/回执本体或账号资料。
- `restricted-user-cleanup.json`：测试对象、申请号与最终清理回执摘要。
- `output/playwright/resource-role-lifecycle-20261104/final-edit-range-draft.png`
- `output/playwright/resource-role-lifecycle-20261104/final-edit-save.png`
- `output/playwright/resource-role-lifecycle-20261104/restricted-edit-only-form.png`
- `output/playwright/resource-role-lifecycle-20261104/restricted-after-edit-revoke.png`
- `output/playwright/resource-role-lifecycle-20261104/independent-view-after-revoke.png`

冷启动后首次角色弹窗曾因5秒Axios超时跳503；热身重试后真实保存成功。重复permissions在途请求已交由另一worker修复并单列验证，不把本记录的成功外推为所有性能问题已消除。
