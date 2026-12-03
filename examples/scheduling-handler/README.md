# 可选调度 Handler 示例

业务权限与任务数据范围验收使用 [四模式授权验收示例](AUTHORIZATION_ACCEPTANCE.md)；含A/B两组命令草稿生成器、拒绝/撤权矩阵及正式回收边界。历史演示脚本的直接SQL清理不能用于当前共享dev验收。

本模块只依赖调度 API 和显式框架依赖，不依赖 OAuth 宿主或 Boot。
Java、Shell、HTTP、gRPC 的回环演示不属于平台组合根或调度领域规则。

从仓库根运行真实通信测试：

```sh
JOB_HANDLER_DEMO_TEST=1 mvn -Pscheduling-handler-examples -pl examples/scheduling-handler -am test
```

集成构建使用 `-Pscheduling-handler-examples -pl tiny-platform-boot -am`。
运行仍需要 `dev,job-handler-demo` 和 `tiny.scheduling.demo.enabled=true`，并禁止 prod/production。
默认生产构建不包含此模块。详细使用见 `docs/TINY_PLATFORM_JOB_HANDLER_DEMO.md`。
