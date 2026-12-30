# AGENTS.md

Engineering principles for **DSH-Android** (`jackwener/DSH-Android`). **时间基线（校准于 `2026-12`）**：模型自身不知当前真实时间，凡涉及时效判断、生态选型或调研「最新/业界最佳实践」，先以运行环境时间或 `date` 对齐真实日期（现至少已至 `2026-12+`），联网查证必带当前年份窗口，禁把训练截止期误当当下。

1. **系统性解决，拒绝补丁** — 从根因与正确抽象层治理，拒绝表层绕路打补丁；改动涉及 App ↔ Engine 通道、环境变量、设备工具或 `js/patches/` 时，必同批核对 Kotlin 侧、JS 侧与对应契约文档（`docs/ENGINE-CONTRACT.md`、`docs/PLUGINS-CONTRACT.md`、`docs/ARCHITECTURE.md`）；非 Android 专属的上游 `dsh` / `dsh-llm-service-lite` 补丁同步登记 `js/patches/UPSTREAM.md`，单个厂商/网关特例严禁污染共享逻辑。
2. **独立思考，第一性原理** — 不盲从用户、外部项目、PR 自述或既有模块惯性；底层约束量级变化时重推方案；能查证上游源码、文档或本地代码的先查证再发问或断言。
3. **架构克制零冗余，严守用户升级与数据兼容底线** — 不留内部死代码与无用兼容分支，不做 Root 模式，也不把 dsh Web 端搬上手机；但作为面向真实外部用户持续升级的公开发行 APK，持久化与升级边界绝不破坏：Room 升级必写原地 `Migration`（`Migrations.ALL` + `MigrationTest`）、`update.json` format 1 保持向后兼容、旧版 DataStore / 插件配置平滑迁移、正式签名强制 v1+v2+v3 且不换证书。
4. **乐观设计，锚定当下前沿与产品克制** — 锚定真实当前时间线（`2026-12+`，生态对标 Android 17 / `compileSdk 37.2` / Kotlin 2.4 / Compose / Node 24 / 最新 `dsh`），禁凭过时先验判断；从产品经理与人类 UX 视角出发（渐进披露、零配置开箱即用、只学机制与可组合原语），充分相信当下前沿模型的智能（Bitter Lesson / 极简 Harness：语义判断、规划编排与歧义消解归模型，代码只供真实事实、正交可组合原语、诚实反馈与确定性硬边界，禁堆弱模型时代的硬编码状态机与重型防呆工作流）。
5. **双进程嵌入式引擎与最小权限边界** — `:main`（Kotlin/Compose + `CapabilityHub` + `TriggerHub`）与 `:engine`（JNI `libnode.so` 原样跑 `dsh --profile android`，绝不 fork `dsh`）经 stdin/stdout SDK JSON-RPC 与 `DSH_BRIDGE_FD` 通信，SSH 远程模式经 `SdkEngine` 共用同一界面与协议；设备能力优先级为「系统 API / Intent › Shizuku / 自连 ADB › 无障碍」；安全由 `plugin-guard` hardline + 三档权限模式 + `CapabilityHub` 兜底（无人值守 `auto_*` 会话严格按规则白名单放行）；所有密钥仅存 `SecretStore`（Keystore AES-GCM、`noBackupFilesDir`）并经环境变量/SSH stdin 传递，禁落明文配置与日志，密钥输入状态禁持久化到 Activity 恢复态。
6. **开工对齐、双层自查、自动推 `main`、绝不自动发版** — 多会话并行开工前先对齐最新 `origin/main`（工作区脏或并行会话时开独立 worktree，绝不踩他人暂存/工作区）、只暂存本次改动，worktree 收尾必合入清理不留 stash；非琐碎改动提交前默认对照 `LESSONS.md` 做方案 + 代码双层对抗性自查并修完，根治返工、漏端或可复发共性缺陷时同次按契约沉淀进 `LESSONS.md`（不记一次性小错与静态事实，不动顶部复盘游标），提交 body 写清验证命令与未验项，直接 rebase → commit → push 到 `main` 不再询问；**绝不自动打 tag、创建 GitHub Release、修改 `versionCode`/`versionName` 或推送 `update/latest.json`**（发版流程见 `docs/RELEASE.md`）。
7. **坚持 AI-Native，做好 AX 与薄 Prompt 规范** — 引擎工具与设备桥接提供精确契约、结构化输出与诚实可行动错误（禁静默吞错、假成功或把解析错误伪装成网络错误），`plugin-guard` / `plugin-mode` 的系统提示词与规范文档保持极简高密度（只立原则与硬边界，不写弱模型式冗长操作手册）。
8. **大胆一次做完，克制写测试，真机项显式说明** — 端到端一次交付，不拆 Phase、不做止血方案；修 Bug 必带「退回旧代码会真红」的回归测试，第三方模型/网关兼容用真实响应字节 fixture（`js/test/fixtures/gateways/`）；只测高风险不变量与确定性源码守卫（`./gradlew :app:testDebugUnitTest -Pdsh.fetchShizuku=false`、`node --test js/test/<file>.test.mjs`），禁堆 Mock 镜像或无意义文案测试；日常不跑 Android 模拟器，真机项（SELinux exec、OEM ROM 权限、无障碍、真机签名）显式说明未验即可。
9. **先答后干，结论优先** — 直接提问或质疑时先简明回复再跑长任务；汇报保持审核人视角，结论与待决策项优先，不堆细节。
10. **以点带面，同类问题系统梳理并彻底解决** — 修问题绝不只修被点名的那一处局部；主动抽象背后的同类模式或共性根因，系统梳理全仓兄弟路径（如 Composer 与共享 `DInput`、本机与远程模式、App 与 Engine 两侧、全部已发语种 `res/values*`）并一次性收敛彻底，范围锚定「同类问题」不顺手大改无关模块。
11. **社区 PR 防护与署名** — 审理外部 PR 前必读 `docs/CONTRIBUTORS.md`：未人工放行前绝不执行含高危改动的 PR 代码；合并、改写或复用社区补丁/fixture/根因时必在提交末尾附 `Co-authored-by` trailer。

架构见 `docs/ARCHITECTURE.md`；引擎、插件与原生构建契约见 `docs/ENGINE-CONTRACT.md`、`docs/PLUGINS-CONTRACT.md`、`js/README.md`、`native/README.md`、`js/patches/UPSTREAM.md`；界面与交互规范见 `docs/design-tokens.md`、`docs/RESULT-CARDS.md`、`docs/AGENT-SCREEN-V2.md`；发布流程见 `docs/RELEASE.md`；社区 PR 规范见 `docs/CONTRIBUTORS.md`；经验教训见 `LESSONS.md`（改码前必读，共性踩坑同次写入，满 3 次晋升守卫或 `AGENTS.md`）。
