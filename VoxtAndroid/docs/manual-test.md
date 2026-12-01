# Voxt Android 发布验收

关联 [M3 / Issue #4](https://github.com/Shengshenlan/sglang-omni/issues/4)。本清单是执行门禁，不代表已通过；每项记录设备、系统、APK SHA-256、构建提交、时间和证据。参考 macOS `Voxt/docs/manual-test.md` 的「做 / 应看到 / 不对时看」格式。完整验证预计 90–120 分钟，另计下载和 ≥3 分钟语音测试。

## 0. 环境与发布产物

### 0.1 构建、自动回归与权限

- **做**：在已有 JDK 17、Gradle 8.11.1、Android SDK 35 的验证机运行 `cd VoxtAndroid`、`gradle assembleDebug testDebugUnitTest lintDebug`。执行 M1 提供的固定音频离线回归。记录四项独立结果、报告链接和 APK 的 `shasum -a 256`。检查合并后的 manifest（可用 `apkanalyzer manifest permissions <apk>`）。至少准备一台 arm64 真机，并补充 Android 9 / 15、低内存设备和 x86_64 模拟器覆盖。
- **应看到**：构建、JUnit、lint、固定音频回归分别通过；合并 manifest 只有 RECORD_AUDIO 和需要远端 AI/下载时的 INTERNET，无定位、通讯录、外部全盘存储、后台录音等权限；`allowBackup=false`；导出组件仅为必要 launcher 和受 BIND_INPUT_METHOD 保护的 IME。
- **不对时看**：Gradle HTML 测试报告、lint 报告、合并 manifest、固定音频基线结果。缺失步骤写「未测」，不能以单元测试代替设备操作。

### 0.2 安装包大小与许可证

- **做**：构建单 ABI 的按需模型版和内置轻量模型版，分别记录 APK 实际字节数、ABI、资源和 native 库清单；检查 sherpa-onnx 与模型来源/许可证告知。
- **应看到**：按需版基础 APK ≤30 MB，内置小模型单 ABI APK ≤80 MB；不把多个 ABI 或可选大标点模型打入基础 APK；Apache-2.0 等上游告知完整。模型目录中的 SHA-256 与固定版本一致。
- **不对时看**：APK Analyzer、prepare.sh、打包过滤配置、NOTICE/LICENSES。可选 FP32 标点约285 MiB，不能默认加载或绕过内存门禁。

## 1. 首装、三步引导与视觉

### 1.1 首次启动与权限拒绝恢复

- **做**：在专用测试设备清除旧安装数据后安装 APK。首次打开首页，先拒绝麦克风，再点授权；测试永久拒绝后从系统应用权限恢复，并返回首页。
- **应看到**：三步状态真实显示：①麦克风授权，②系统启用 Voxt，③选择 Voxt 且完成试说。拒绝时不能开始录音，不崩溃；系统恢复后状态无需重启刷新。首次启动/浏览页面不触发模型下载或外网请求。
- **不对时看**：运行时 RECORD_AUDIO 状态、OnboardingStatusChecker、Activity resume/focus 刷新、脱敏的 MIC_PERMISSION_DENIED。永久拒绝需提供系统权限入口，不能无限重复无效弹窗。

### 1.2 输入法启用、选择与试说

- **做**：点输入法设置，开启 Voxt，返回；点选择键盘并选 Voxt；点首页试用框，说一句话并插入。随后到系统关闭/切换 Voxt，再返回。仅用其他键盘手动打字也试一次。
- **应看到**：每步跟随系统真实状态；仅启用不算已选择；仅选择、手打或粘贴不算完成语音试说。成功通过 Voxt 提交到试用框才记录试说完成，重新启动后保留；关闭/切换输入法后相应状态回退。
- **不对时看**：`Settings.Secure.DEFAULT_INPUT_METHOD`、enabledInputMethodList、M1 成功提交事件与目标 package、持久化 sampleDictationCompleted 标志。不要根据文本框非空推测语音成功。

### 1.3 六页、深浅色、字体和旋转

- **做**：依次打开首页、模型管理、AI 服务、历史、词典、设置；在系统切换浅色/深色，字体设为100%/150%/200%，横竖屏切换；分别打开 IME 与系统键盘，测试手势/三键导航、刘海和分屏。使用 TalkBack 遍历按钮与输入框。
- **应看到**：窄屏抽屉、宽屏常驻导航；内容可滚动，无按钮遮挡、重复安全区或导航栏重叠；字号随系统缩放，不用固定文本高度截断；返回导航位置稳定。API Key 不进入保存状态或截图测试工件，页面退出不保留新输入 Key。IME 同样符合这些条件。
- **不对时看**：Compose Layout Inspector 的 bounds、padding、WindowInsets 消费和语义树；Android 原生页面没有 DOM，截图仅用于展示，布局数值用 Layout Inspector 核对。记录最小宽高、fontScale 和目标控件 bounds。

## 2. 离线听写与模型生命周期

### 2.1 飞行模式流式听写

- **做**：确认默认模型已安装校验；关闭云端 AI、开启飞行模式并关闭 Wi-Fi。在备忘录和首页试用框说短句、数字、英文缩写、中文，测试开始/停止/取消、退格、插入、切换键盘。重新启动 app 后再测。
- **应看到**：流式部分结果持续更新，停止后最终结果可插入正确光标位置；取消不插入，不保存误记录；无网络错误阻断离线听写；重新启动可恢复已激活模型。
- **不对时看**：M1 recognizer 状态、模型激活指针、tokens 文件、AudioRecord 格式、ASR_* 错误码；不要把语音内容写入 Logcat。

### 2.2 ≥3 分钟持续讲话与组合取消

- **做**：离线连续说话至少180秒，中间包含短暂停顿；记录流式输出时间、停止时间和最终提交时间。再做录音中旋转、切换 App、隐藏输入法、锁屏、来电/音频焦点丢失、撤销麦克风权限和快速连续开始/停止。
- **应看到**：超过30秒不会截断整段，最终内容无重复拼接；音频缓存有界；切换焦点或失去权限按产品策略停止且不向旧编辑器提交；取消后无迟到结果；恢复后能重新录音。麦克风释放按6.2测量。
- **不对时看**：音频队列长度、session/generation 取消标识、焦点回调、流式端点判断、ASR native 内存。记录具体组合路径，不用单一开始/停止测试替代。

### 2.3 模型下载、暂停、续传和安全校验

- **做**：连接受控网络，手动下载可选模型；中途暂停、断网、杀进程、重开，点继续；用测试 HTTP transport/受控 HTTPS 服务返回错误内容、错误 Content-Range、忽略 Range 的200响应、超长/短包、HTTP降级重定向、磁盘满。禁止替换生产 catalog 哈希绕过校验。
- **应看到**：用户点击前0请求；进度准确；取消/中断保留部分文件，重开可继续；200整包覆盖旧部分；校验失败删除损坏临时文件，旧已激活模型仍可用；下载齐全且所有文件通过SHA-256后才原子出现在 installed；非法 Range/HTTPS降级不激活，错误可重试。磁盘满不破坏旧模型。
- **不对时看**：ModelManagerTest、app 私有目录 partial/installed、Range/Content-Range（不包含凭据的元数据）、MODEL_CHECKSUM_MISMATCH。错误码以外响应正文不得入日志。

### 2.4 切换、删除、空间与录音互斥

- **做**：安装两个可用 ASR 模型；空闲时切换并重启确认；尝试删除当前模型，切换后再删除；删除部分下载；在录音中请求切换/删除。单独切换标点模型并确认ASR不受影响。
- **应看到**：ASR与标点分别保存激活状态；启用前再次校验；当前激活模型不能删除，加载中的 recognizer 先安全释放；录音中切换/删除被拒绝或等会话结束；显示空间与实际文件对应。删除APK内置模型的复制件不会虚报释放APK资源大小。
- **不对时看**：active-asr/active-punctuation、M1 model lease/会话锁、installed/partial字节数、磁盘统计刷新。ModelManager 的文件锁不能代替 recognizer 生命周期互斥。

## 3. 五类 App 兼容性矩阵

每行重复「打开编辑器 → 录音 → 流式预览 → 停止 → 插入 → 移动光标 → 再听写 → 刷新/重新打开确认」，至少覆盖中文+数字+标点，记录 App版本与结果。只输入合成测试内容。

| App / 编辑器 | 必测字段 | 插入与光标 | 重复提交/丢字 | 取消/切焦点 | 结果证据 |
|---|---|---|---|---|---|
| 微信 | 聊天输入框、搜索 | 待测 | 待测 | 待测 | |
| 飞书或钉钉 | 消息、文档输入框 | 待测 | 待测 | 待测 | |
| 备忘录 | 标题、多行正文 | 待测 | 待测 | 待测 | |
| Chrome | 地址栏、网页 input、textarea、contenteditable | 待测 | 待测 | 待测 | |
| 系统/应用搜索 | 单行搜索、提交动作 | 待测 | 待测 | 待测 | |

- **做**：按表操作；Chrome额外测页面切换、刷新、HTTPS表单和输入法提交动作，聊天App测试不发送消息只编辑草稿；录音期间切到另一个编辑器。
- **应看到**：文字只进入当前获授权目标；不自动发送聊天消息；多行/单行/搜索输入正确处理；焦点变化取消旧session，不重复插入；返回其他键盘正常。
- **不对时看**：EditorInfo.inputType、imeOptions、InputConnection存活与generation校验、目标App版本。附目标状态截图和时间，不附真实用户对话。

## 4. 远端 AI 与降级

### 4.1 配置、加密保存和三种操作

- **做**：用专门测试账号设置HTTPS兼容服务、模型和Key；保存、测试连接、重开应用；分别执行润色、翻译、改写，并检查原文与结果；替换Key、留空保存、移除Key。检查HTTP URL、带userinfo/查询凭据URL、无效模型和401响应。
- **应看到**：仅主动连接测试/处理动作出网；首次启用有清晰文字发送说明；Key使用M2安全存储，UI不回显，留空保留、移除后不可调用；三种操作语义不同，结果可预览，不覆盖无关编辑器；不接受明文HTTP或URL内凭据；失败提示安全错误码。
- **不对时看**：M2 KeyStore/加密存储、请求目标白名单或HTTPS校验、LLM_AUTH_FAILED；检查备份、应用文件与日志是否含Key。不要把服务响应原文当诊断错误详情导出。

### 4.2 弱网、断网、超时与取消竞态

- **做**：限速/丢包；请求开始后断网、超时、401、429、5xx、损坏流；处理中取消/切焦点/开始新会话；关闭AI后飞行模式听写；从历史重试失败记录。
- **应看到**：离线ASR仍可用；AI失败提供原文保留/插入路径与重试，不静默丢字；仅当前session更新界面，取消后不插入迟到回复；不会无限自动重试或后台联网；关闭AI后不再触发AI请求。
- **不对时看**：网络超时、SSE解析、重试上限、M2 request/session token、LLM_*错误码、流取消资源释放。记录原文是否仍可恢复。

## 5. 历史与个人词典

### 5.1 历史搜索、导出和一键重试

- **做**：开启历史，完成普通、AI成功、AI失败听写各一条；搜索原文/结果，重开后核对；对失败条目点重新处理；导出历史，取消一次保存后再保存；删除单条和清除全部；关闭历史后再听写。
- **应看到**：历史持久化正确，搜索覆盖原文与结果；重试使用原始输入和显式处理模式、不重复写入原目标App；导出前说明包含用户文本，取消不创建残留文件；关闭保存不新增，已有数据须显式删除；全部清除同时删除关联录音。
- **不对时看**：M2 repository/事务、重试参数与去重、Storage Access Framework URI授权、文件内容和私有音频目录。历史导出允许文本；诊断导出绝不允许文本，两者不可复用payload。

### 5.2 个人词典与组合路径

- **做**：添加专有名词与替换规则（含中文、英文大小写、空白、重复词、超长输入），搜索、删除、重开；离线听写包含该词；再走AI润色、翻译与历史重试组合。
- **应看到**：新增规则持久化并影响后续识别提示/文本处理；重复和非法词有明确反馈；不跨词边界误替换、不产生循环替换；删除后新会话不再应用；组合路径按照同一词典策略，原文仍可核对。
- **不对时看**：M2 dictionary归一化/应用顺序、ASR热词支持能力、历史重试是否携带当前规则；不能只检查词典列表显示而声称识别生效。

## 6. 安全、资源与隐私红线

### 6.1 密码框/敏感输入拦截

- **做**：在受控应用测试 textPassword、textVisiblePassword、numberPassword、webPassword、Chrome password字段与无有效InputConnection场景；录音中从普通框切到密码框，再切回。
- **应看到**：密码字段不启动录音、不发送云端请求、不保存历史；切入时已有录音取消，不插入缓存内容；提示不朗读或回显密码；返回普通框需新的显式录音动作。
- **不对时看**：M1 inputType variation位掩码、onStartInput/onFinishInput、PASSWORD_FIELD_BLOCKED，以及网络/历史是否有副作用。

### 6.2 麦克风释放 ≤100ms

- **做**：在AudioRecord stop/release处与取消入口记录单调时钟时间戳（仅事件码/时间，禁止音频文本），分别测停止、取消、隐藏IME、切App、锁屏、权限撤销、录音异常。用Perfetto或测试时钟采样验证，重复20次。
- **应看到**：从停止/取消事件到实际AudioRecord停止与释放≤100ms；网络、推理、UI线程任务不阻塞释放；Android录音指示随系统刷新消失，其他录音App可立即取得麦克风。
- **不对时看**：Recording/引擎的释放线程、线程join/锁竞争、阻塞read、音频焦点；系统绿色点消失时间不能单独作为100ms证据。记录最大值与测量工具。

### 6.3 内存预算和后台卸载

- **做**：同一正式构建上用 `adb shell dumpsys meminfo dev.voxt.android` 与 profiler记录总PSS（含native）：冷启动空闲、默认模型连续听写180秒峰值、退后台卸载后；明确记录后台卸载等待时限和设备RAM，连续10轮。可选标点单独测，检查前后台切换和低内存回收。
- **应看到**：空闲≤60MB，默认识别峰值≤250MB，退后台卸载后≤80MB；模型释放后native内存回落，不逐轮上涨；回前台可重新加载且权限/输入状态正确。可选大模型若突破门禁，不得列为低内存设备默认配置。
- **不对时看**：native ONNX session释放、音频队列、历史列表、下载缓冲、隐藏Activity引用和模型热驻留策略。保留每个阶段原始meminfo，不能只报Java堆。

### 6.4 离线0外网请求抓包

- **做**：使用专用设备与按UID过滤的VPN抓包/受控网络网关。保持网络可用以发现意外出网，关闭云端AI且不点击模型下载；从冷启动开始，浏览六页、离线听写、历史/词典操作、退后台/回前台至少10分钟；另开飞行模式复测功能。最后显式下载/AI请求作为抓包正控制。
- **应看到**：目标应用0外网请求、0 DNS、0遥测/更新检查；没有网络时所有离线功能仍可用；正控制能够捕获预期HTTPS流量，证明捕获有效。系统自身流量需按UID分离，不混作应用流量。
- **不对时看**：ModelManager所有网络入口、M2连接测试与自动重试、依赖初始化/遥测；保存pcap、过滤规则、时间窗、UID和正控制结果。

### 6.5 日志与诊断严格脱敏

- **做**：输入独特合成标记作为语音原文、LLM回复与测试Key，触发401/超时/校验失败；导出诊断并收集Logcat、应用日志/崩溃报告，搜索上述标记、Bearer/sk-及敏感请求头；打开/关闭历史与音频保存后重复。
- **应看到**：诊断含Android版本/API、ABI、app版本、已知模型元数据、IME权限状态、最近最多30个已知错误码；不含语音/回复/Key/请求头/服务URL/任意exception message；未知错误变UNKNOWN_ERROR。隐私开关不允许关闭诊断脱敏。
- **不对时看**：DiagnosticRedactorTest、DiagnosticExporter、M1/M2全部日志调用点（包括第三方HTTP logging interceptor和native日志）。仅给Exporter加过滤不能证明全应用Logcat安全。

## 7. 执行结果与发布判定

| 门禁 | 状态（通过/失败/未测） | 命令/设备/证据 | 问题编号 |
|---|---|---|---|
| assembleDebug / testDebugUnitTest / lintDebug | 未测 | | |
| 固定音频离线回归 | 未测 | | |
| 首装和三步引导 / 视觉适配 | 未测 | | |
| 离线短句与≥180秒长语音 | 未测 | | |
| 五App矩阵 | 未测 | | |
| AI与弱网组合路径 | 未测 | | |
| 模型校验/续传/切换/删除 | 未测 | | |
| 历史/词典/导出/重试 | 未测 | | |
| 密码拦截 / 麦克风≤100ms | 未测 | | |
| PSS≤60 / ≤250 / ≤80 MB | 未测 | | |
| 0外网请求抓包 / 日志脱敏 | 未测 | | |
| APK≤30 / ≤80 MB / 许可证 | 未测 | | |

发布前所有必测项均需可核对证据。失败写步骤号、复现组合、预期/实际、时间及脱敏诊断；未测明确原因与补测负责人。CI运行成功不覆盖设备兼容性、权限、真实麦克风和隐私抓包。

## 集成说明（供负责构建与仓库接线的工程师）

- UI新增入口为 `dev.voxt.android.ui.VoxtMainActivity`，需要将launcher从SetupActivity切换，并把IME设置入口指向新Activity；保留M1要求的 `request_microphone` intent处理。Activity当前提供系统权限、输入法设置/选择、SAF诊断导出；业务功能须接入下项接口后才启用。
- Application实现 `VoxtUiOwner` 并返回稳定的 `VoxtUiBinding`；其StateFlow投影M1/M2真实仓库至VoxtUiState，设置repositoriesConnected=true。dispatch处理下载/取消/激活/删除、AI安全保存与测试、历史导出/重试、词典和隐私开关，结果写回状态/notice。dispatch不得在主线程做磁盘、网络或SHA-256工作；不能吞异常或假装成功。
- OnboardingStatusChecker读取真实系统状态。M1仅在Voxt试用编辑器成功提交语音结果后持久化sampleDictationCompleted；手打或任意文本变化不得设置完成。窗口focus/resume刷新系统状态，权限回调立即刷新。
- ModelManager使用app私有files目录；创建/查询不联网。DownloadModel针对bundled模型调用importBundled并从assets/model读取，其他模型仅在用户动作后调用downloadFromUserAction。按需APK变体应将catalog的bundled标志设false。所有安装文件固定版本且逐文件SHA-256校验，activate持久化按kind分开的指针；传给ASR的是modelDirectory内模型/tokens路径，不是归档文件。M1负责录音时禁止切换，并释放旧recognizer后再切换/删除；下载单独使用I/O线程并节流UI进度更新。
- 默认ASR模型来源固定HF提交763e4e5169ede1a08c65ee03b20ee6adb797ad0a；FP32标点固定提交432aeba669265e7aeb06b9359753419683b38597。ONNX哈希取自HF LFS SHA-256，tokens文件从固定提交下载计算。ASR模型卡及标点原模型卡声明Apache-2.0。不要在应用启动联网刷新catalog。标点需要单独接M1支持且先通过内存预算，不能默认热加载。
- 构建需Kotlin Android与Compose compiler插件（与项目Kotlin版本一致）、Compose BOM、Material3、foundation/ui、activity-compose、lifecycle-runtime-compose/lifecycle-runtime-ktx、coroutines-android和JUnit4 4.13.2；启用buildFeatures.compose，统一Java/Kotlin JVM target。M3没有修改共享build.gradle、manifest或CI；这些是集成负责人必须完成的项目。可参考Kotlin 2.1.21、Compose BOM 2025.05.01、activity-compose 1.10.1、lifecycle 2.9.0；最终以构建机解析与实际编译为准。
- API Key输入使用PasswordVisualTransformation且不使用rememberSaveable。SaveAiService.toString已脱敏，但dispatch和仓库仍不得日志输出任何action对象/状态/文本。仅通过DiagnosticRedactor输出已知错误码；任意消息整体丢弃。诊断导出不调用历史导出，不带用户文本，最近错误来自recentErrorCodes。
