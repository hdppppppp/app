# 加密产物接入

Rust 核心、JNI / N-API 绑定与构建工作流唯一位于 [hdppppppp/crypto](https://github.com/hdppppppp/crypto)。
本目录只保存版本锁和产物准备工具，不保存 Rust 源码，也不执行 Cargo。

GitHub Actions 在云端构建前运行 `node rust/sync.mjs`，按完整提交、大小与 SHA-256 校验后准备 Android 原生库和 Kotlin 绑定。Android 禁止本地构建，详见[项目规范](../AGENTS.md)。
GitHub CI 缓存这些固定产物；每次命中仍重新校验，不信任缓存本身。
生成的 JNI 库与 NoiseNative.kt 已被 Git 忽略，禁止作为第二份源码维护或提交。

仅 Android 的三份 JNI 发布库使用 rustc v0 符号编码和源码路径映射。该处理减少构建目录信息泄露，协议与 JNI 接口保持不变。
锁文件记录同一份预发行清单。Linux 的 JNI 和 Node 模块用于 CI 互通测试，不打入 APK。服务端独立锁定原生模块，更新 App 锁不会更改服务端版本。
