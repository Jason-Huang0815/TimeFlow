# 顺时 Android 4.0.1 参赛源码 · 四驱战车

## 原创自研与开源组件说明

本项目声明，33 个原生 Java 生产类与单文件离线 WebView 前端均为 100% 原创自研，采用零重框架实现。原生代码位于 `work/android-src/java/`，界面、内联 SVG、样式和交互位于 `work/android-src/assets/index.html`。APK 的外部第三方运行时库依赖为零。生产代码直接使用 Android 提供的 WebView、Keystore、网络接口及平台自带的 `org.json`。

仅主机端 Java 单元测试使用开源组件 `org.json:json:20240303`。构建脚本单独从生产源码生成 DEX，测试类和测试 JAR 均不打入 APK。用户选择接入的 AI、天气、地图和 RSS 是网络服务。

## 三分钟现场演示

1. 打开「胶囊与设置 → 设置与工具 → 高级与排障」，点击「一键开启演示沙盒」。首页报告卡可查看 25 条仿真学习样本训练出的耗时区间、临近截止原因与雨天带伞提示。
2. 在「课表与链」查看教学楼 A/B 座聚合、橙色高峰连线及校园跑 3/10 进度。在「AI 管家」点击红点，体验地点别名确认。物理实验配套和周日 21 点洗衣拥堵规律均由本地规则产生。上述演示无需联网或配置密钥。
3. 返回设置导出实验 CSV，再点击「还原我的真实数据」。CSV 为带 BOM 的 UTF-8，含 benchmark_logs、模型摘要和月度统计。dataset 列的 simulation 表示仿真，local 表示本机记录。local_ms 为本地处理毫秒数，ai_tokens 为接口返回的用量，空字段表示缺测。

沙盒在切换前原样保存真实状态，恢复时一次提交原始数据并删除独立备份。两份状态的合计存储预算为 490,000 字节。接近上限时只把演示修改保存在内存，进程重启会重新生成匿名场景，原始备份一直保留到还原。

## 4.0.1 使用变化

首页恢复分时内联 SVG。「课表与链」可切换待办备忘、本周课表和校园路线。周报、信息胶囊和语录位于「胶囊与画像」。管家可在本机识别“精力调到6分”“切换到考试周”“设07:25闹钟”，确认后执行。提案中的相邻安排来自当前课表，最终以提交时的冲突检查为准。

保留原有状态格式。地点更名时迁移双向路线，重新指定坐标时清除过期路线。提醒取通勤报价和手填提前量中较长的一项。

## 3.12.0 使用变化

- 已排入时间轴的普通待办可选择「缓一缓」，从两分钟小步骤起步、延后寻找空档、改到次日或退回备忘。
- 普通待办到点后可在「调整预留时间」反馈用时。选择另找空档会生成关联的续做任务，完成后合并结算前后用时。计次预约仍按目标时段和原结账规则处理。
- AI 管家可为明确日期、唯一匹配的课程给出单次取消确认卡，也可为习惯、简称和课程楼栋给出记忆确认卡。建立待办时可采用同类任务的历史用时，缺少记录时默认预留 90 分钟。

## 3.13.1 构建与小组件

- 构建优先使用本机完整的 Android Build Tools，找不到时回退到工作区的 34.0.1。可用 `SHUNSHI_BUILD_TOOLS` 指定工具目录，用 `JAVA_HOME` 指定 JDK。
- 桌面添加小组件时可显示静态预览与功能说明。`work/make-widget-preview.ps1` 可重新生成示例图。

## 复核本次提交

在 Windows 的源码包根目录运行以下命令。构建需要 Python 3.9+ 和 JDK 17 或 21，网页回归需要 Node.js 22+ 和 Microsoft Edge。首次准备 SDK 运行 `python work/bootstrap_android.py`。请将 Maven Central 发布的 `org.json:json:20240303` 放到 `work/test-libs/json-20240303.jar`（SHA-256 为 `3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed`）。

```powershell
python work/verify_java.py
python work/verify_competition.py
node work/verify-schedule.cjs
node work/verify-ai-order.cjs
node work/verify-map.cjs
node work/verify-widget.cjs
node work/verify-native-ui.cjs
node work/verify-browser.cjs
python work/build_android.py
```

当前工程的签名 APK 位于 `outputs/shunshi-4.0.1.apk`（versionCode 74），同目录附 SHA-256 校验文件。从干净源码重新构建会生成独立测试签名。下列历史记录用于追溯，当前参赛包按上方步骤复核。

## 版本沿革

v3.0 自动迁移 v1/v2 数据。在日程卡打卡开始后采集真实耗时与精力，到点未完成的日程在应用顶部和既有桌面组件进入结账状态。饭点 11:30–13:00、17:30–19:00 和 23:00–07:00 保留给休息。忘记打勾及突发中断不会进入耗时训练。复习在第 1、2、4、7 天各安排三类卡，可反馈后重排。

设置可授权一次粗略校区定位。应用以约 150 分钟为间隔缓存天气，系统空闲时重拟合本地模型。高德 Web 服务 Key 可选，由 Android Keystore 加密；无 Key 或接口不可用时继续使用本地路线估算。只有勾选分享复习反馈时，才随该次百炼请求发送匿名计数。

使用工作区现有签名运行 `python work/build_android.py` 生成 v3 APK。主机逻辑自检包括 `cn.shunshi.personal.LocalMlEngineTest`、原生规则和百炼模拟测试。浏览器自检覆盖四选一、天气提示、校园 SVG 和复习反馈。

v2.0 从应用的私有存储迁移日程，保留任务 ID、备注和重复字段。实验课完成或到达结束时刻时，系统解锁同链的手写报告。安卓界面接入本地存储和百炼聊天、识图及文字胶囊，旧版的 AI 排程、录入和连接测试原生接口仍可调用。

安卓页面维护在 `work/android-src/assets/index.html`。把 `hero.webp` 和 `morning.webp` 放入 `work/android-src/assets/img/` 后重新打包即可替换插画。缺少素材时显示内联 SVG。外层工作区的 `index.html` 保留验收原型。

覆盖安装 0.7.0 时，构建目录须使用原版 `work/signing/` 中的签名材料。缺少原材料时，构建脚本会生成新签名用于独立安装验证。

这是个人试用版 Android 应用，适配目标为 OPPO K10 5G（PGJM10）、ColorOS 14.0。最低安装 API 26，目标 API 34。用户已确认 0.2.0 的日程、桌面下一项、卡片完成同步、单条通知和百炼 AI 可以正常使用。0.3.0 增加备注、完成项清理及通知展开信息；0.3.2 增加七天两小时占用格；0.4.0 增加每天至每八周的固定日程重复；0.4.1 增加重复日程按本次或本次及之后修改；0.4.2 在下一项、桌面卡片和通知显示备注。新交互还未在手机上确认。设备重启、时区变化和长时间待机尚未单独实测。

0.1.1 将主页面入口从 loadDataWithBaseURL 改为固定的 `https://appassets.androidplatform.net/assets/index.html`。LocalPage 精确匹配该地址，并以 200、text/html 响应安装包内的 index.html；其他地址仍拒绝。没有增加网络权限或允许任意文件读取。新的 LocalPageTest 对实际 HTML 响应及拒绝路径进行回归检查；界面测试也改用同一个 HTTPS 页面地址和请求响应模拟。

0.1.2 针对 OPPO 上组件不可见和点击添加无反馈，增加 WidgetPinController：检查 requestPinAppWidget 返回值，使用显式、不可变 PendingIntent 接收确认，观察实际绑定数，并在等待超时后提供反馈。诊断入口显示本应用的组件声明与系统登记状态、桌面支持情况、当前绑定数、原生布局加载结果和默认桌面名称。仅在组件未登记时显式启用已有组件以触发包状态刷新，不禁用或删除已绑定的组件。增加精确的 HOME intent 可见性查询，不枚举全部安装应用。用户回传组件注册与本机布局正常，但自动添加没有确认；随后通过手动插件入口添加并验证可用。未确认该桌面的自动添加路径已恢复。

用户后续已通过桌面插件入口添加组件，确认下一项和完成同步正常，并在允许锁屏、横幅后看到提醒。0.1.3 修正两条通知重复显示：同一个 ID 100、原有 task-reminders 分类承载安静展示和到期提醒；每次刷新取消旧版 ID 101。安静刷新通过 group-alert behavior 抑制子通知提醒，不创建汇总通知；到点更新同一 ID 时允许提醒。不修改既有分类的权限和重要性，分类被禁用时不消费提醒记录。NotificationPlan 负责无副作用的单项展示与新提醒决策，NotificationPlanTest 覆盖重复刷新、完成切换、同时到期、时间调整和权限变化等 12 项行为。用户随后明确反馈“只剩一条通知且正常”。

当前架构使用离线 WebView 界面和 Java 原生层。主数据在应用私有 SharedPreferences 中，界面与桌面组件共用同一份 JSON。界面通过受限原生接口保存数据、导出文件、打开系统授权和日历编辑页面。0.2.0 增加 INTERNET 权限，仅由原生 HttpsURLConnection 调用用户配置的百炼官方兼容接口；WebView 仍禁止联网与外部导航，CSP 禁止网络、子框架和外部脚本。0.3.0 在原有任务 JSON 上增加可选 `note` 字段；旧任务无需迁移，备注上限 1000 字。

0.2.0 新增 BailianEndpoint、AiCredentials、BailianHttp 与 AiController。用户可编辑模型 ID 和 Base URL，默认用户提供的北京 DashScope URL 与 deepseek-v4.1-flash。默认 Key 仅在进程内；可选 Android Keystore AES-GCM 加密保存，凭证单独存储，不进入导出数据或网页接口。网络请求不跟随重定向，有超时、响应大小上限和单并发控制，不自动重试。连接测试也需要用户点击。

AI 只返回候选普通任务 ID 的完整排列、理由与建议；ai-order-core.js 校验集合与数量，本地排程引擎按可选顺序计算时间，硬约束继续由本地控制。取消、错误、无效任务集合或任务版本过期均不能自动应用。AI 输出进入 HTML 前转义，建议正文使用 textContent。没有真实凭证，当前只完成模拟服务及浏览器接口测试；原生密钥存储与实际百炼调用待手机验证。

## 0.6.0 自然语言录入

移除配置快捷地址与模型补全。requestAiAdd 接收描述和本地时间，使用独立 JSON 录入提示；ai-ui.js 校验字段、当地日期、重复范围，将草稿填入既有任务编辑器，只有用户提交才调用原保存流程。每次支持一项，缺少信息时显示补充问题，取消和迟到回复不会新增任务。

## 0.5.0 通用接口更新

BailianEndpoint / BailianHttp 保留历史类名，但允许用户显式配置任意合规 HTTPS Chat Completions 基础地址、路径、端口或完整请求地址。仍禁止 URL 用户信息、query、fragment、明文 HTTP、证书绕过和请求跳转。支持 Bearer token 字符，无 `sk-` 前缀假设。

AiRequestOptions 保存 JSON 模式、长度字段和思考参数选择。OpenAI 官方默认 max_completion_tokens，其他地址默认 max_tokens；通用接口默认不发送 response_format 或 enable_thinking。原百炼配置默认行为保留。每次仅一条请求，不自动重试、更换模型或读取模型列表。

AiCredentials 保留原 SharedPreferences 名及 Keystore alias，旧凭证可继续读取。保存到不同基础地址（包括不同路径）时 requireFreshKey 拒绝复用留空的旧 Key；配置和加密密文在同一次 commit 中保存。Key 不回传网页界面。configVersion 使旧测试结果在配置改变后失效。

测试连接使用虚拟任务及相同的排程 JSON 提示和参数，检查唯一任务 ID。响应可接受正文字符串、完整 JSON 代码围栏或 text 部件数组，拒绝截断、拒绝回复、非 JSON、尾随说明和错误结构。生产任务集合及版本仍由 AiSchedule 校验，确认后应用。

原生配置窗口和 Android Keystore 保留行为未在设备上验证；开发侧没有真实凭证，没有真实 API 调用。新配置步骤见 `outputs/AI接口配置说明.md`。

## 目录

- `work/android-src/`：Manifest、Java 源代码、安卓资源、生成后的离线界面。
- `outputs/顺时-交互原型.html`：历史交互原型。
- `work/prepare_android_ui.py`：检查待打包的安卓页面并创建本地插画目录。
- `work/prepare_ai_ui.py`、`work/ai-order-core.js`、`work/ai-ui.js`：加入通用 AI 配置入口与 AI 预览流程。
- `work/bootstrap_android.py`：从 Android 官方下载 API 34 平台与 Build Tools 34.0.1，校验官方仓库元数据中的校验和，保存在工作目录。
- `work/build_android.py`：资源、Java/DEX 编译，生成签名并输出 APK。
- `work/verify-schedule.cjs`、`work/TaskRulesTest.java`、`work/LocalPageTest.java`、`work/NotificationPlanTest.java`、`work/verify-native-ui.cjs`：排程、页面加载、通知生命周期与界面验证。
- `outputs/OPPO安装与试用说明.md`：功能范围和必须补充的真机验证。
- `outputs/百炼AI配置与试用说明.md`：0.2.0 配置、数据范围与账号测试步骤。

## Windows 构建

需要已安装并在 PATH 中的 JDK 17（包含 java、javac、keytool）、Python 3，以及首次下载工具时的网络访问。在本压缩包解压后的根目录运行：

```powershell
python work/bootstrap_android.py
python work/build_android.py
```

无需安装完整 Android Studio 或 Gradle。构建脚本使用 Android 官方提供的 AAPT2、D8、zipalign 和 apksigner。下载的 SDK 许可证会保存在 `work/toolchain/ANDROID-SDK-LICENSE.txt`。

源代码包不包含 SDK 二进制、个人数据或签名私钥。首次构建会创建本地签名材料；请保留 `work/signing/` 以便后续升级。使用新的签名无法直接覆盖安装原有签名的 APK。此聊天中交付 APK 的签名材料保存在原开发工作目录。

## 验证

```powershell
node work/verify-schedule.cjs
New-Item -ItemType Directory -Path work/native-test-classes -Force
javac -encoding UTF-8 -cp work/test-libs/json-20240303.jar -d work/native-test-classes work/android-src/java/cn/shunshi/personal/TaskRules.java work/android-src/java/cn/shunshi/personal/StateV2.java work/android-src/java/cn/shunshi/personal/LocalMlEngine.java work/android-src/java/cn/shunshi/personal/TaskIntelligence.java work/android-src/java/cn/shunshi/personal/CampusRules.java work/TaskRulesTest.java work/LocalMlEngineTest.java
java -cp "work/native-test-classes;work/test-libs/json-20240303.jar" TaskRulesTest
java -cp "work/native-test-classes;work/test-libs/json-20240303.jar" cn.shunshi.personal.LocalMlEngineTest
node work/verify-native-ui.cjs
```

界面验证使用本机 Microsoft Edge 的无界面模式和本地调试连接；它模拟 JavaScript 原生接口，不能证明 Android API 的运行行为。APK 构建成功也不能替代设备测试。

AI 纯逻辑验证：运行 `node work/verify-ai-order.cjs`。BailianHttpTest.java 在主机使用 org.json:json:20240303 验证请求协议和模拟 HTTPS；该测试库不进入 APK。可以从 Maven Central 下载到 work/test-libs/json-20240303.jar 后，将 BailianEndpoint.java、AiRequestOptions.java、BailianHttp.java 和 BailianHttpTest.java 编译到独立测试目录，使用该 JAR 执行。生产 APK 使用 Android 平台提供的 org.json。

## 安卓行为

应用提供通知授权与精确闹钟设置入口，检查权限后选择精确或非精确 AlarmManager 调度。任务开始前五分钟尝试提醒，任务开始和结束时也安排下一次组件刷新；使用 BOOT_COMPLETED、TIME_SET、TIMEZONE_CHANGED、MY_PACKAGE_REPLACED 恢复调度。系统休眠、权限撤销、强行停止、厂商后台限制及桌面宿主行为可能影响实际效果。

桌面组件和通知完成操作按任务 ID 幂等标记完成，并广播给打开的界面以更新本地状态。完成通知只用于当前任务，普通通知能否保留取决于系统与用户设置。

日历功能目前通过 ACTION_INSERT 打开日历编辑界面，用户决定是否保存；没有申请日历读写权限，也没有读取手机忙碌时段。备份与日历文件通过 Storage Access Framework 选择位置导出。当前尚无备份导入入口。

## 官方参考

- [桌面组件](https://developer.android.com/develop/ui/views/appwidgets)
- [系统提醒](https://developer.android.com/develop/background-work/services/alarms)
- [Android 14 精确闹钟权限](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms)
- [WebView 原生接口](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges)
- [AAPT2](https://developer.android.com/tools/aapt2)、[D8](https://developer.android.com/tools/d8)

通用接口模拟检查（需要 `work/test-libs/json-20240303.jar`，测试依赖不进入 APK 或源码包）：

```powershell
New-Item -ItemType Directory -Path work/compatible-test-classes -Force
javac -encoding UTF-8 --release 8 -cp work/test-libs/json-20240303.jar -d work/compatible-test-classes work/android-src/java/cn/shunshi/personal/BailianEndpoint.java work/android-src/java/cn/shunshi/personal/AiRequestOptions.java work/android-src/java/cn/shunshi/personal/BailianHttp.java work/android-src/java/cn/shunshi/personal/StrictJson.java work/BailianHttpTest.java
java -cp "work/compatible-test-classes;work/test-libs/json-20240303.jar" BailianHttpTest
```

通用请求参数依据：[OpenAI Chat Completions](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create)。

## 0.7.0 心情与反馈重排

应用首页新增心情卡片，可记录心情、1–5级精力和最多500字想法，保留最近100条；弹窗展示最近10条，可清空，记录随本机日程备份导出。此卡片位于应用内，不是新增安卓桌面小组件。

排程窗口每次默认不勾选分享心情，勾选后仅发送最近24小时内最新一条。记录心情本身不会发起 AI 请求。AI 预览中可填写“我现在不想动”等反馈，点击结合反馈重新安排，再检查分享选项并生成新的预览。AI 接收反馈及上一版候选顺序；已有任务和固定日程不会因反馈直接改写。新预览仍需确认应用。

AI 目前建议执行顺序，时间由本地规则安排。不会自动新增休息、删除任务或改变固定时间；无法靠排序满足的需求会在建议中说明。每次重排可能产生模型调用费用。

已通过模拟界面检查：本机心情保存、默认不分享、勾选后发送最新记录、传递上一版顺序与反馈，以及原有预览确认、取消与自然语言录入流程。安装包完成编译与签名校验，真实模型的建议质量与 OPPO 新界面尚待手机验证。
