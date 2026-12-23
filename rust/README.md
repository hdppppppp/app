# 加密产物接入

Rust 核心、JNI / N-API 绑定与构建工作流唯一位于 [hdppppppp/crypto](https://github.com/hdppppppp/crypto)。
本目录只保存版本锁和产物准备工具，不保存 Rust 源码，也不执行 Cargo。

构建前运行 `node rust/sync.mjs`，按完整提交、大小与 SHA-256 校验后准备 Android 原生库和 Kotlin 绑定。
GitHub CI 缓存这些固定产物；每次命中仍重新校验，不信任缓存本身。
生成的 JNI 库与 NoiseNative.kt 已被 Git 忽略，禁止作为第二份源码维护或提交。
