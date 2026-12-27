# 潮汐引擎 Android 项目规范

## 构建必须走云端

**禁止本地构建。** 本仓库所有 Android 编译、打包、签名、加固，以及 Gradle 单元测试和 Lint，统一在 [GitHub Actions 的 android 工作流](.github/workflows/android.yml) 执行。此规则适用于所有模块、分支、工作树和临时副本，包括 Debug、Release、预览包、测试包及改包名的模拟器版本。

- 本地可以编辑代码、静态审查、检查 Git 差异、查看云端日志，以及下载、核对和安装对应提交的云端 APK 进行模拟器或真机验收。
- 不在本机运行 Gradle、Gradle Wrapper 或其他编译打包工具来构建项目。禁止通过 Android Studio 的 Run / Build、本地容器、离线缓存、临时脚本或本机自托管 Runner 绕过限制。缺少构建工具时无需在本机安装或生成 Wrapper。
- 云端排队、失败、无权限或缺少产物时，说明当前状态和未验证项，在云端排查或重试。不得改用本地构建，也不得用旧包证明新改动已通过验证。

## 云端验收

1. 常规验证使用 PR 或推送到 `main` 触发的 `build` 作业。仅推送普通分支不会触发该工作流。手动运行会触发签名发布包构建，`protect=none` 也会签名。仅需调试包时使用 PR 检查。
2. 在 [Actions 运行记录](https://github.com/hdppppppp/app/actions/workflows/android.yml) 核对目标提交、作业结果和产物。模拟器验收使用对应运行的 `tide-engine-android-debug-<运行号>`。安装前确认包名与签名，避免覆盖现有应用或清除用户数据。
3. 汇报时提供提交、运行链接、结果和实际使用的产物，区分云端构建与设备验收。没有对应的成功记录时明确说明尚未通过云端构建。签名凭据仅通过云端 Secrets 注入，禁止写入仓库或日志。
