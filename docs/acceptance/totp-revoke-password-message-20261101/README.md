# 解绑两步验证：近期密码拒绝提示（2026-11-01）

状态：提示及错误展示修复、后端6项／前端10项回归、类型检查通过；实际页面只读确认框验收通过。未实际执行解绑。

## 原因及处理

NativeTotpCommands.RecentPasswordRequired被绑定、激活、解绑三类命令共用，但消息写成“请重新登录验证密码后继续设置两步验证”。解绑进入NativeIdentityAuthority.requireRecentPassword时，缺少近期原始PASSWORD证明会返回428 / RECENT_PASSWORD_REQUIRED；TOTP成功不会更新PASSWORD的真实认证时间。这不是要求重新绑定，也不代表解绑已成功。

公共异常文案改为操作无关的“此操作需要近期密码验证，请重新登录验证密码后重试”。个人设置对RECENT_PASSWORD_REQUIRED提供解绑上下文提示：“解绑尚未执行：需要近期密码验证，请重新登录验证密码后，再次确认解绑。”错误显示于确认框内，保留勾选与受控凭据，不自动跳转、提交或重放。不修改期限、原始密码与TOTP协议、资源配置、当前凭据代次及全账号失效规则。

前端兼容服务端旧文案，依据稳定错误码显示正确上下文；不依赖文字匹配。其他错误保留服务器实际消息。

## 验证和边界

后端6项通过：NativeTotpRecentPasswordResponseTest校验428、RECENT_PASSWORD_REQUIRED、操作无关消息、no-store，且不调用命令；原认证证明／验证绑定／TOTP label回归保留（backend-tests.log）。

前端10项通过，新增模拟428旧绑定消息时展示解绑原因、保留确认框及勾选、请求仅一次、不清除身份或自动重登；原代次绑定和成功失效测试保留（frontend-tests.log）。vue-tsc --noEmit -p tsconfig.app.json通过。

沿用原DEBUG PID383和真实tiny_web，未冷重启导致本人MFA会话失效。实际页面读取当前TOTP并打开解绑确认框，确认近期真实密码／动态验证码说明，随后取消，没有勾选或提交，见revoke-dialog-readonly.png。428错误后的交互由组件测试模拟证明，不能称为实际账号解绑写入验收。

尝试通过IDEA Apply HotSwap更新公共文案，但未取得明确类重载回执，因此不宣称运行态服务端消息已热更新；源码／编译与控制器响应测试通过。现有浏览器中的前端错误码映射已可处理旧服务端文案，不需要为文案强制重启并反复要求本人MFA。

十二组before/after指纹一致，未修改账号、密码、认证因子、授权或安全配置。未发送实际解绑写请求，没有测试账号或因子需清理。
