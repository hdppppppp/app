# 潮汐引擎 Android 客户端

Jetpack Compose + [COUI](https://github.com/suqi8/coui) 的 Android 客户端，
对接现有 NestJS 后端的 `/api` 契约。

本目录是独立 Git 仓库，不参与上级 npm workspaces，也不影响 `server/` 与 `client/`。

**Android 必须使用 GitHub Actions 云端构建，禁止本地构建。** Debug、Release、预览包和模拟器测试包均适用。详见[项目规范](AGENTS.md)。

## 目录

```text
mobile/
├─ shared/          # Android library：DTO、Ktor 客户端、Token 存储、COUI 页面
├─ nativeBridge/    # 原生单 WebView 游戏容器（Bin 注入、localStorage）
├─ hotupdate/       # 热更新模块（vendor 自 hdppppppp/hot-update）：整包更新 + DEX 热修运行时
├─ build-logic/     # 热修复插桩插件 com.taotao.hotfix（vendor 自同仓库）
├─ androidApp/      # Android 宿主：Application、MainActivity、签名与版本配置
└─ .github/workflows/android.yml # GitHub Actions 云端构建 APK
```

## 版本

| 组件 | 版本 |
| --- | --- |
| Kotlin | 2.4.21 |
| AGP | 9.3.1 |
| Gradle | 9.6.1 |
| COUI | 2.1.0 |
| Compose Multiplatform | 1.11.1 |
| JDK | 21 |
| compileSdk / targetSdk / minSdk | 37 / 34 / 26 |
| Build Tools | 36.0.0 |

COUI 2.1.0 的 coui-nav 提供 JVM 21 的内联导航 API，因此 Android 模块使用
JDK 21 与 JVM target 21；热更新 vendor 模块仍可保持 JVM 17。

COUI 2.1.0 的 Android AAR 声明 `minCompileSdk=37`，因此必须使用 compileSdk 37
与 AGP 9.3.1。AGP 9 默认会启用内置 Kotlin 与新 DSL；本项目在
`gradle.properties` 中设置 `android.builtInKotlin=false`、`android.newDsl=false`，
继续使用 Kotlin Gradle Plugin 2.4.21，才能读取 COUI 的 Kotlin 2.4 元数据。

## 构建

编译、打包、Gradle 单元测试和 Lint 由 [android 工作流](.github/workflows/android.yml) 在 GitHub 托管的云端运行器上执行。仓库不提供本地构建入口。

1. 提交 PR，或查看推送至 `main` 后触发的 [Actions 运行记录](https://github.com/hdppppppp/app/actions/workflows/android.yml)。只推送普通分支不会触发构建。
2. 核对提交和 `build` 作业的结果，从该次运行的 Artifacts 下载 `tide-engine-android-debug-<运行号>`。手动运行也会构建签名 Release 包，普通调试请使用 PR。
3. 本地模拟器或真机只安装对应提交的云端 APK。构建失败、权限不足或产物过期时，在云端解决，不得回退到本地编译。

### API 地址

启动时自动探测局域网内的服务端，不再要求把 IP 构建进 APK：

1. **记忆地址快连**：上次成功连接的地址（SharedPreferences）先短超时验证；
2. **UDP 广播探测**：向 `255.255.255.255:31001` 与各网卡定向广播发送魔数包
   （与服务端 `LAN_DISCOVERY_PORT` 对齐），服务端单播回服务摘要；
3. **HTTP 子网扫描兜底**：广播被 AP 隔离等拦截时，对本机所在网段并行探测
   3100 端口，请求 `GET /api/v1/app/discover` 确认；
4. **构建期默认地址兜底**：以上全部失败时回退 `gradle.properties` 的
   `tideApiBaseUrl`（写入 `BuildConfig.API_BASE_URL`）；
5. **手动输入**：探测中的界面始终提供「手动指定服务地址」，支持 `IP:端口`
   或完整 http(s) 地址，验证通过后保存。

探测只决定业务 API 与登录使用的地址。热更新服务与业务 API 相互独立：客户端读取
构建期 `tideUpdateBaseUrl`（写入 `BuildConfig.UPDATE_BASE_URL`），在 `Application`
启动时立即检查，不等待局域网探测完成，也不会向业务服务请求已移除的
`/api/v1/app/bootstrap`。未配置热更新地址时跳过检查。

业务服务协议细节见主仓 Wiki「移动端局域网服务发现」。服务端需同时托管
Web 前端的 `/game/game.html`，多开管理器会加载该页面。

业务请求统一使用独立 App API `/api/app/v1/*`，不再调用 Web API。
各 Repository 只传 `/auth/me` 这类资源路径，由 `ApiClient` 添加 App 前缀；
旧共享或 Web 前缀会被拒绝。头像静态文件与 `/api/v1/app/discover` 保持原地址。
App 登录令牌的 `aud` 为 `tide-app`，不能用于 Web API；旧版令牌需要重新登录。

### 应用层加密

App 业务接口强制加密。客户端只接受 `required` 和唯一的协议配置，拒绝 `off`、`optional`、普通业务响应和未认证的外层错误。
JWE 使用 `/api/app/v1/transport`（RSA-OAEP-256 / A256GCM），Noise 使用 `/api/app/v1/transport/noise`。
原方法、资源路径、查询、JWT 和 JSON 请求体进入密文。JWE 为每次请求生成独立响应密钥，Noise 使用会话内独立的收发方向密钥。
JWE 响应只接受规范的五段无填充 base64url，直接加密模式的密钥段必须为空。请求结束、解析失败或取消时都会清理响应密钥字节数组。
响应通过认证解密并检查本次请求编号、App 标识后，才交给原 JSON/401 处理。
握手或解密失败不会明文重试，不自动重发写操作；取消协程保持取消语义。
切换服务地址后按捕获的地址重新协商，旧地址的迟到 401 不会清理新地址会话。

升级这版 App 前，服务端必须配置独立密钥并启用 `API_APP_ENCRYPTION_MODE=required`。
服务端仍可为旧客户端保留迁移窗口，这版 App 在 `off`、`optional` 或配置端点缺失时会停止请求。
生产使用可信 HTTPS 获取配置。局域网 HTTP 仅核对下载的公钥与其摘要时，无法防止两者同时被替换。
公开头像仅允许无令牌、无查询参数的同源 GET。局域网发现、游戏页面及独立热更新使用各自的协议。
RSA 密钥传输不提供前向保密，密钥轮换需配合客户端重新启动及服务端部署。

### 独立部署固定 Noise 公钥

服务端选择 `API_APP_ENCRYPTION_PROTOCOL=noise` 后，可从受信任的部署管理员取得原始 X25519 公钥的 SHA-256 指纹。服务端密钥生成工具会显示相应的 Gradle 参数。指纹采用 43 位无填充 base64url 编码，不能传入私钥或私钥路径。

如需固定指纹，由云端 Release 工作流将已核对的公开指纹作为 Gradle 参数 `-PtideNoiseKeyId=<公开指纹>` 传入。当前手动运行表单不提供此输入项。

仅 release 构建使用该参数。设置后只能连接使用这个公钥的 Noise 服务，切换地址也会执行相同校验。无法匹配、切换到 JWE、错误套件或异常会话期限都会停止请求。轮换前须协调更新 App 和服务端。未指定时仍支持多个部署及 JWE，首次配置的可信来源由 HTTPS 保证。

### 安全边界与公共网络模式

`app == "tide-engine"` 只是协议约定，不是身份认证——不可信 Wi-Fi 下恶意设备
可以伪装探测应答，把登录凭据引到假服务端。App 端两道防线：

- **公共网络模式**（连接页开关，持久化）：开启后跳过 UDP 广播与子网扫描，
  只信任记忆地址、构建期默认值与手动输入；公共 Wi-Fi 下建议开启。
- **候选硬上限**：UDP 应答候选 ≤ 8、验证数量 UDP ≤ 5 / 扫描 ≤ 8，应答里的
  name / version 截断展示——假应答洪泛最多造成有界的启动延迟，不会无界膨胀。

云端构建时可通过 `-PtideApiBaseUrl=http://192.168.1.10:3100` 覆盖业务默认兜底地址；
热更新地址使用独立的 `-PtideUpdateBaseUrl=https://...`，两者不能混用。

## 已实现

- 登录（用户名/邮箱 + 密码）、注册、邮箱验证码、Token 使用 Android Keystore AES-256-GCM 加密保存
- 密码登录与邮箱验证码支持 CAP 无感验证及滑块兜底：1dp、alpha 0.01、无触摸和辅助功能焦点的 WebView
  加载当前服务端的 `/cap-embed.html`；局域网 HTTP 通过单次隔离的本地 HTTPS 来源运行，
  不显示验证码、网页或验证弹窗；
  只在现有按钮 loading 内完成，结果通过一次性 `capToken` / `nextCaptchaToken` 提交给后端
- 会话恢复：启动读取 `/api/app/v1/auth/me`，401 自动回到登录页
- 局域网服务发现：启动自动探测服务端（记忆地址 → UDP 广播 → 子网扫描 → 构建期默认值），
  探测中显示连接页并支持手动输入地址，命中后持久化
- 用户头像：我的页显示服务端头像（加载失败回退首字母）、本地选图（系统照片选择器，
  无需存储权限）后居中裁切为 256×256 JPEG 上传 / 恢复默认，与 Web 端能力一致
- 任务列表、启用/停用、立即执行；`seven_day_reward` 任务支持切换 `dryRun` 参数
- 游戏账号列表、设为默认、解绑（二次确认）、账号任务开关；展示账号服务有效期并支持
  激活码激活 / 续期
- 站内邮件：查看站内奖励、发放与领取状态、邮件通知结果，并手动领取可领取奖励
- 操作日志列表
- 任务、账号、日志与站内邮件列表统一顶部下拉刷新，不再显示顶栏刷新按钮
- 修改密码、退出登录
- 单账号游戏容器：拉取 Bin 后由同源包装页按多开管理器协议向 `/game/game.html` 子页
  postMessage 下发，仅在游戏 iframe 内存中使用，不写入 localStorage；全屏沉浸显示，
  左上角提供可拖动的悬浮返回按钮
- 热更新：启动时检查独立热更新服务器的 `/api/v1/app/bootstrap`，支持整包升级（下载断点续传 +
  sha256 校验 + 系统安装器）、DEX 方法级热修补丁（即时生效 + 自愈回滚）与远程配置
- COUI 主题：跟随系统浅色 / 深色，底部导航、卡片、开关、输入框均为 COUI 组件

## COUI 界面适配

所有现有安卓入口使用固定版本 COUI 2.1.0：连接页、启动状态、登录与协议展示、
任务、游戏账号与任务开关、日志、个人中心、资料编辑、更新门禁及游戏 WebView 外壳。
统一入口主题覆盖连接与更新阶段，跟随系统浅色/深色；Android 13 以下关闭材质模糊，
使用主题实底。暗色浮动导航保持实底，避免正文与导航标签重叠。

- 桌面、连接页、启动页、登录注册页和后台通知共用 `shared/src/main/res/drawable/ic_tide_logo.xml`。
  更新图形时同步 Web 仓库 `web-shared/src/assets/tide-engine-logo.svg` 的两条路径和视窗原点。
  桌面图标的留白单独在 `ic_launcher_foreground.xml` 中调整，通知小图标保留透明底。
- 登录页将图标和应用名居中，账号和密码共用一组输入区。登录密码默认遮挡，点眼睛可切换显隐。
  「保持登录状态」位于输入区下方，协议紧随操作区，服务地址置于页尾。可用高度较小或使用大字体时，
  图标与应用名排成一行，整页可滚动。
- 登录与注册页通过 coui-nav 打开独立的《用户协议》和《隐私政策》阅读页。固定小顶栏提供
  返回和目录，正文展示版本、生效日期、分级标题与重点条款。点目录可跳至开头或指定章节，
  直接返回保留原位置。在同一次登录或注册流程中，两份文档分别记录阅读位置。
- 常规页面使用独立 COUI Scaffold、可折叠顶栏、背景录制与滚动行为；资料子页通过
  coui-nav 提供页面过渡、系统返回和侧滑返回。
- 偏好卡片使用 CardListGroup、BasicComponent、ArrowPreference、SwitchPreference，
  外边距与卡片间距统一 16dp；长内容可滚动，按钮点击高度至少 44dp。
- 手机使用单个浮动导航，列表末端预留导航空间；宽度至少 840dp，或宽度至少 600dp
  的横屏窗口，使用 NavigationRail 和固定小顶栏，列表居中且最大宽度 840dp。
- 解绑、退出登录、恢复头像使用标准 COUI 确认弹窗；可选更新使用标准 COUI 更新弹窗，
  下载中显示确定性进度，可隐藏后后台继续下载；强制更新保持门禁并允许滚动查看发布说明。
- 控件文案放在 shared/src/main/res/values（英文）与 values-zh（中文）。项目为
  Android-only library，因此使用 Android stringResource；内置协议正文和服务端返回
  的任务名、说明及错误仍沿用原始内容。
- 密码只保留在页面内存，不写入 rememberSaveable。游戏页面继续使用原有 WebView，
  只替换原生导航和加载状态；未增加游戏多窗口能力。

GitHub Actions 的 build job 构建 debug 和未签名 release APK，执行 shared 单元测试、JWE 与 Noise 互通、
发布包校验和 shared、nativeBridge、androidApp 三个模块的 lintDebug，并上传 debug APK 和 lint 报告。
云端 Debug 包使用 `com.tideengine.mobile.debug`，可与正式版 `com.tideengine.mobile` 在同一设备上并存。
两者的应用数据各自独立。安装前请核对包名和签名，不要卸载正式版。
手动运行 protect=none 会同时生成签名 release APK 并校验签名。真机交互仍需独立验收。

真机验收范围：浅色/深色、手机/平板/横屏、大字体与键盘避让、登录与协议返回、
任务执行与开关、解绑确认、头像选图与恢复、资料侧滑返回、更新下载/安装和游戏容器。

## 未实现 / 待验证

- 多开管理器目前是单账号单 WebView；Web 端的网格布局、分组、多窗口坐标同步、
  静音/全屏拦截尚未迁移。
- Gitea 登录、任务创建/编辑、登录会话管理未做界面。
- 响应式布局已支持手机浮动导航和宽屏侧栏；大字体、分屏和无障碍读屏仍需真机验收。
- `shared` 已有 CAP 来源、静态资源映射与容量边界单元测试；其他业务纯函数后续补 Kotlin 测试。
- `androidApp` release 已启用 R8 优化；热修复目标、WebView 桥接和 Noise JNI ABI 由 keep 规则保留。
  发布版 API 请求在调用前检查 Java 调试器与 `/proc/self/status` 的 `TracerPid`，检测到附加调试器时拒绝请求。
  该检查只增加动态分析成本，不能替代服务端鉴权，也不保护被控制进程中的业务明文；验收构建可用
  `-PtideAntiDebugEnabled=false` 显式关闭，debug 构建始终不执行。
- Manifest 开启 `usesCleartextTraffic` 以兼容可能的内网 http 服务；生产应改为
  `network_security_config` 白名单。
- PVM2 加固已接入手动 workflow，canary / business 已在 CI 跑通；尚未真机验证；
  上游 KMP/Ktor 兼容问题未关闭。

## 安全

### CAP 隐藏验证容器

- 服务端需部署主仓 CAP 接入版本及用户端多入口构建，提供
  `/cap-embed.html` 与 `/assets/*`，CAP API 使用独立的 `/api/app/v1/auth/cap/*`。
  H5 使用官方 invisible 模式，widget 和 WASM 随站点构建，不走外部 CDN。
- HTTPS 服务直接加载同源验证页和打包资源；HTTP 服务为每次验证生成独立的
  `https://<随机值>.tide-cap.invalid` 渲染来源，原生层仅映射所选服务端的同路径静态资源。
  不跟随重定向，不附加登录凭据或 Cookie；单文件 4 MiB、单次累计 8 MiB、最多 32 次资源请求，
  连接/读取超时 5 秒且响应体读取限时 10 秒。该来源仅提供安全渲染上下文，不为 HTTP 传输加密。
- WebView 不允许直接访问任何 API；挑战与兑换
  通过当前尝试绑定的消息桥交给原生 `AuthRepository` 发起，校验用途、账号、客户端、
  挑战令牌格式和答案数量。原生任务在尝试结束时取消，不保留验证结果。
- 登录时读取 `/api/app/v1/auth/options` 的 `capEnabled`；启用时先无感求解再提交登录，
  每次登录尝试使用新挑战和令牌，失败不复用。旧服务端或显式关闭 CAP 时不创建 WebView。
- H5 加载后先发送 ready，经已校验来源的原生 reply 通道获得登录用途和账号标识，
  账号不写入 URL；后端把令牌绑定到用途与账号摘要，TTL 为 120 秒。移动端使用 12 bit
  目标前缀，挑战补偿限流为每 IP 每分钟五次；业务另按 IP 和账号标识限制。
- 只启用 JavaScript、DOM Storage 与普通网络请求；关闭文件/内容访问、混合内容、
  地理位置、自动播放与弹窗，拒绝相机/麦克风等权限、文件选择、下载及 JS 对话框。
- 只使用 AndroidX `WebViewCompat.addWebMessageListener`，不降级到
  `addJavascriptInterface`。桥接规则只包含本次精确渲染源（含端口），
  回调同时校验主框架、页面 URL、随机请求 ID、协议版本及令牌格式；令牌只存在当前请求内存。
- WebView 禁止所有页面导航，只允许加载验证页与同源打包脚本/CSS/WASM；
  H5 CSP 进一步限制脚本、Worker 和请求源。证书错误与客户端证书请求一律取消。
- 1dp 容器保持挂载、VISIBLE 且不为 GONE，不占用焦点、不弹出窗口；60 秒超时、退出登录页、
  取消协程或渲染进程退出后销毁 WebView、移除消息桥并终止 Worker。
- CAP 开启时兼容 HTTPS 与局域网 HTTP 服务地址；HTTP 不开放混合内容或直接 HTTP 页面加载，
  也不关闭 CAP、忽略证书错误或在验证失败时放行。过旧 WebView 仍拒绝验证；
  登录失败沿用原表单错误，不显示验证码内容。
  云端单元测试与 lint 不代表完成厂商 WebView、省电策略或真机端到端验收。

- 不提交 `.env`、token、Bin、LoginBuffer、密码、抓包数据。
- Bin 只在内存中使用，不写入磁盘；`GameManagerActivity` 销毁后即释放。
- Token 以 Keystore 加密存储；Bin 由服务端按账号鉴权后下发。
- 日志不输出 token、Bin、请求体。
- 热更新补丁是动态加载执行的代码：下载地址强制 https（明文拒绝）、sha256 校验、
  与宿主 versionCode 严格绑定，且系统安装/加载层还有签名与只读 dex 两道防线。

## 热更新

源码 vendor 自 <https://github.com/hdppppppp/hot-update>（v1.0.0，GPL-3.0，许可证见
`hotupdate/LICENSE`），包含三部分：

| 位置 | 内容 |
| --- | --- |
| `hotupdate/` | 运行时模块：`com.taotao.music.update`（整包更新/远程配置）+ `com.taotao.music.hotfix`（DEX 热修）。包名固定不可改：插桩白名单、R8 keep 与补丁方法键都以它为前缀 |
| `build-logic/` | 编译期插桩插件 `com.taotao.hotfix`：在可热修方法入口插入补丁分发判断 |
| `androidApp` 的 `TideUpdateHost` | 宿主契约实现：令牌（TokenStorage 当前值，不续期）、稳定设备号、远程配置落盘、划掉记录 |
| `androidApp` 的 `ui/update/UpdateGate` | 门禁 UI：强制更新拦截页 + 可选更新横幅（COUI 组件）。放在 androidApp 而非 shared——它 import `:hotupdate` 的 `UpdateStatus` 类型，shared 是底层模块不能反向依赖 hotupdate |

接入约定（与上游 README 一致，不可省略）：

- `TideApplication.onCreate` 先 `HotUpdate.installPatches(this)`，返回值传给
  `HotUpdate.create(..., initialPatchVersion = ...)`，再 `launchCheck()`。
- 补丁自愈的另一半在 `MainActivity` 渲染正常后调用
  `updateManager.confirmPatch(activePatchVersion)`（当前接入了可选更新横幅与强制门禁；
  confirmPatch 的调用点在页面稳定后补上即可生效）。
- 可热修边界（`build-logic` 白名单）：`com/tideengine/mobile/data/`、
  `com/tideengine/mobile/update/`。Compose UI（`ui/`）与 WebView 桥接（`bridge/`）
  不插桩 —— Compose 可组合函数不能在入口提前 return，界面 bug 必须发整包。
- 补丁只能替换已存在的方法实现，不能新增类/字段；补丁与宿主 versionCode 强绑定。

热更新服务由独立服务器提供，Tide Engine 主仓已移除移动端 bootstrap、APK/补丁分发与
管理接口。本 App 通过 `tideUpdateBaseUrl`（`BuildConfig.UPDATE_BASE_URL`）配置热更新
服务根地址，接口与版本判定协议仍与 `hotupdate` 模块一致；未配置时启动检查会安全跳过，
手动检查提示「尚未配置更新服务」。

## 云端构建

传输加密核心已独立到 [hdppppppp/crypto](https://github.com/hdppppppp/crypto)，Rust 源码、JNI / N-API 绑定与 Cargo / NDK 缓存构建由该仓库统一维护。
本 App 的 `rust/` 只保存完整提交与 SHA-256 产物锁、下载工具。GitHub Actions 在构建前运行 `node rust/sync.mjs`，不在 App 仓库编译或复制维护 Rust。
GitHub CI 对产物按锁文件缓存，每次仍检查大小和摘要；生成的 JNI 库、Kotlin 声明与第三方许可不提交，许可随 APK 交付。
App 可使用服务端明确配置的 Noise 会话协议，默认 JWE 兼容；失败不会切换协议或明文重试。
Noise v1 两个握手报文分别为 48 字节，握手请求限时 10 秒。会话最长 30 分钟，提前 5 分钟更新，失效后等待在途请求释放句柄。业务 JWT、CAP 与权限继续由原 API 校验。配置响应限 4 KiB，握手响应限 2 KiB，加密报文限 32 MiB。临时明文和响应密钥字节数组在用后清理，字符串和库内副本无法保证立即擦除。

本次锁定 [crypto 构建 51913836874](https://github.com/hdppppppp/crypto/actions/runs/51913836874)。发布包支持 arm64-v8a、armeabi-v7a 和 x86_64。32 位 x86 缺少对应的 JNI 库，不打入发布包。云端 CI 在 `:androidApp:assembleRelease` 完成后运行 `node tools/verify-transport-apk.mjs`，使用 unzip、Android SDK Build Tools 36.0.0 和 Node.js 22 检查 APK 内的架构、库和许可摘要、16 KiB 对齐、调试标志及 R8 的 JNI 类名。
新增协议的云端互通验证不代表完成真机业务验收，生产启用仍须可信 HTTPS。

远程仓库：<https://github.com/hdppppppp/app>

| 触发方式 | 云端作业 | 可下载的 APK |
| --- | --- | --- |
| PR 或推送到 `main` | `build` | Debug |
| 手动运行，`protect=none` | `build` 和 `release` | Debug、签名 Release |
| 手动运行，`protect=canary` 或 `business` | `release` | 签名 Release、对应范围的加固包 |

签名和加固包由云端 `release` 作业使用 `apksigner` 校验。产物名称以
`tide-engine-android-debug-`、`tide-engine-android-release-` 或 `tide-engine-android-pvm2-` 开头，末尾为运行号。

### 构建缓存

- Gradle 用户目录缓存（依赖、构建缓存）和 Gradle 发行版由
  `gradle/actions/setup-gradle` 自动缓存；PR 上只读，避免缓存污染。
- `build` job 把 debug 版本固定为 `0.1.0-debug`（`VERSION_CODE=1`），`release`
  job 使用固定 `0.1.0`（`VERSION_CODE=1`），两个 job 都启用 configuration cache。
  configuration cache 由 `setup-gradle` 随 Gradle 用户目录一起保存/恢复，GitHub
  仓库需要配置 Secret `GRADLE_ENCRYPTION_KEY`（`openssl rand -base64 16` 生成，
  必须保持稳定，否则新 runner 无法解密旧条目）。debug 与 release 的配置缓存条目
  按内容哈希分别保存，互不覆盖；构建脚本、`gradle.properties`、
  `libs.versions.toml` 变化时 Gradle 会自动重建。
- CI release APK 内的版本号固定，artifact 名和加固产物文件名仍携带 run number。
  如需每次递增 APK 版本，应在独立发布流程中覆盖 `VERSION_CODE`/`VERSION_NAME`，
  这会按预期使缓存失效。
- XopProtector 的 packer jar 与 shell 文件按固定 commit 和工具链版本缓存；
  命中后跳过 NDK/CMake 安装和 XopProtector 的 Gradle 构建，只重新执行加固。
  加固步骤与 release 共用同一个 runner、workspace、JDK 和 Android SDK；仅在
  Xop 缓存未命中时才用 XopProtector 自带 wrapper 下载 Gradle 8.7 构建。
  修改 `XOP_REF`、NDK/CMake/Gradle 版本或缓存内容时，需同步递增 cache key 的
  `-v2` 后缀。
- 实测（2026-11-03，canary）：冷缓存 run `41627735106` 总耗时 8m21s；
  固定 `GRADLE_ENCRYPTION_KEY` 后 run `41633683023` 为 1m56s；固定 release
  版本并精简 SDK 后 run `41643383298` 为 1m34s；合并 release 与加固后
  run `41644703959`（Xop 缓存重建）为 4m06s，run `41645485800`（缓存命中）
  为 1m24s。debug 与 release 日志均出现 `Reusing configuration cache.`，
  `dexBuilderRelease` 命中构建缓存，XopProtector 缓存命中。

### PVM2 加固（手动）

手动触发时选择 `protect=business`（业务层全量）或 `protect=canary`（仅
`auth/`、`ApiClient`、`ApiException`），`release` job 会在签名 release APK
上执行 [XopProtector](https://github.com/xopJack/XopProtector) 的 DEX 加密、RASP
与 PVM2 真 VMP，产物单独上传（`tide-engine-android-pvm2-*`），不影响普通 release。

- VMP 范围：`auth/`、`api/ApiClient`、`api/ApiException`；`business` 另加 `data/`。
- 排除：`ui/`（Compose 热路径）、`api/dto/`（`@Serializable` serializer）、
  `MobileBootstrap` / `ServiceLocator` / `Application` / `Activity`（启动链与
  Manifest 组件）。
- `risk_profile=baseline` 不检测 root/模拟器；`strict` 开启检测。`rasp_action`
  为 0/1/2 时分别是记录/降级/阻断。
- 上游固定到 commit `e8a1526`（0.7.9 内容）。上游 `0.7.9` tag 实际指向前一提交，
  不要按 tag 拉取。
- 首次建议先跑 `protect=canary`，确认 `PVM2 admission` 的 success 数和
  `size_report` 后再切 `business`。
- 构建机预装的 NDK 27.3 / 29 / 30 会让 `findNdk27Plus` 选中 NDK 30，其未裁剪的
  `libc++_shared.so` 使每个 64 位 ABI 增加约 9MB；workflow 只保留 AGP 默认的
  25.1 和满足 16KB 对齐的 27.2，强制使用 27.2。

2026-11-01 的 CI 结果（`risk_profile=baseline`、`rasp_action=1`）：

- `canary`：PVM2 38/38（100%），按 `size_report` 输入 12.76MB → 输出 15.89MB
  （+3.12MB）。
- `business`：PVM2 85/92（92.4%），按 `size_report` 输入 12.76MB → 输出 15.96MB
  （+3.20MB）；7 个超过 PVM2 体积上限的方法回退为 DEX 加密，未进入 VMP：
  `AuthRepository.login/changePassword/updateAvatar`、
  `GameAccountRepository.updateSwitch`、`OperationLogRepository.list`、
  `TaskRepository.list/executions`。
- 同日在 Android 14（API 34，x86_64）模拟器安装 `business` APK：XopProtector shell
  正常替换 `TideApplication`、解密 3 个 DEX，登录页正常渲染；模拟器 System UI 在
  软件渲染下出现 ANR，未完成登录请求、任务和游戏容器验证。

**许可证**：XopProtector 使用 Apache License 2.0（`Apache-2.0`），其 shell 会嵌入
加固后的 APK。CI 会把上游 `LICENSE` 与 `NOTICE` 复制到产物目录；再分发加固 APK
时必须一并保留。第三方组件与固定提交见
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

已知限制：上游存在 KMP/Ktor 兼容问题（issue #25）；DEX 运行期解密会落盘
`code_cache`（issue #28）；暂不支持 Android 17。上线前必须在真机跑通登录、任务、
游戏容器全流程。

## 发布签名

签名仅由 GitHub Actions 的 `release` 作业执行。密钥、密码和 keystore 由云端注入，均不进仓库。

GitHub Actions Secrets：

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | PKCS12 keystore 的 base64（单行，无换行） |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名 `tide-engine` |
| `ANDROID_KEY_PASSWORD` | 密钥密码（与 keystore 密码相同） |

`build` 作业生成的未签名 Release 包仅供云端校验。签名所需的 Secrets 缺失时，在云端修复配置后重新运行，禁止转到本机签名。当前签名密钥备份在
`C:\Users\kiwi\.android\tide-engine-release.jks`（密码在同目录
`tide-engine-release.pass`），**必须离线备份**：丢失后无法覆盖安装升级。
