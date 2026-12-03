# 资源写入失败的草稿闭环

2026-11-05。基线 current-after-500/summary.json（17:23:22）共409动作，268 UI_LINKED、85内部能力、56无直接入口；这些分类不等同所有写动作已逐一实测。

确认缺口：CarrierManagement.vue 的 save 在400/403后保留form，但 carrier.ts未标记本地错误处理，request.ts全局400/403跳异常页会卸载组件。menu.ts及apiDependencies.ts同类。409原本只提示，428原本启动通用挑战并拒绝原请求、不重放；本轮未改变这些行为。

修复限定菜单、页签/按钮、API定义的新增/编辑/删除及requirements、sort、页面/按钮api-dependencies写入。API wrapper显式选择resourceWriteErrorsLocally，拦截器再次校验精确/sys路径和写方法，只有400/403原样拒绝交表单处理。读取及其他业务端点不适用，401和missing_tenant/invalid_tenant/invalid_scope/tenant_unavailable仍交既有全局处理。未新增授权、未修改账号、未重新提交任何失败请求。

验证：request、CarrierManagement、carrier三套127项通过，追加认证失效负向用例后request76项通过；真实DOM点击编辑/保存、400或403保留原草稿，仅第二次点击保存才再请求。vue-tsc --build --force通过。日志/private/tmp/resource-write-draft-tests.log、resource-write-request-tests.log、resource-write-typecheck.log。

边界：这是准确修复已证明的资源表单缺口，不代表409个动作的全部实际写入验收。真实后端拒绝页面验收仍由主线补证，不制造故障或追加权限。

实际新建未知禁用API拒绝验收另外发现分页Long字符串警告：CarrierManagement直接将totalElements传给APagination。已在listCarrierPage传输边界按number|string解析非负安全整数，支持0和MAX_SAFE_INTEGER，拒绝超限值而非舍入；API/页签按钮共用读取均生效，不转换授权字段。carrier.test.ts 18项通过，日志/private/tmp/carrier-pagination-count-tests.log；类型检查日志/private/tmp/carrier-pagination-typecheck.log。

真实页面补证：未登记禁用测试API提交403后仍保留完整草稿，无自动重放（一次POST），数据库残留0。见resource-draft-live.json及其截图路径；最终重载资源列表total=284，无组件总数类型警告。
