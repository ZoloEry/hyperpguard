# 规则说明

每条规则的判定标准：**能从代码确认用途、不承载业务功能、不在关键路径上**。三条都满足才默认开启。

## 默认开启

| 应用 | 规则 | 依据 |
|---|---|---|
| MSA | `com.miui.systemAdSolution` 方法层 | 广告使用画像按「今天已打开 = true / 最后使用 = -1」返回；OneTrack 的 `track*` / `adTrack*` 返回空。类名跨版本会漂移，按修饰符 + 参数 + 返回类型 + 包名组合判定 |
| MSA | `requestSplashScreen` 系列 | 开屏广告：类名前缀 `com.miui.app.splashad.` / `com.miui.systemAdSolution.splashscreen.`，方法名以 `requestSplashScreen` 开头、返回 `Intent`、两个参数。返回空表示「没有可展示的广告」，系统按无广告分支进入应用，应用自身启动页不受影响。实测 2026.08 版本命中 2 个方法 |
| wmsvc | OneTrack 方法层 + `tracking.*.miui.com` `sdkconfig.*.xiaomi.com` | 网络管理服务的诊断埋点。327 个类的小 dex 里内嵌 OneTrack 2.0.9，`track*` / `adTrack*` 返回空；只停埋点，不影响网络设置与信号 |
| aicr | OneTrack 方法层 + 同上域名 | AI 内容识别组件内嵌 OneTrack；本地识别与模型推理不经过埋点 |
| 搜狗输入法 | `kpi2.android.shouji.sogou.com` `instantpb.android.shouji.sogou.com` | 搜狗自有统计链路，两个域名都来自 dex 常量；与 OneTrack 无关，只影响埋点 |
| 搜狗输入法 | `com.sohu.inputmethod.clipboard.ClipboardLogHelper` 的 static void 方法 | 剪贴板内容与长度的记录／回传入口，类名是保留下来的语义名；输入、候选与词库不经过该类 |
| 小米输入法 | OneTrack 方法层 + 同上域名 | 内嵌 OneTrack；击键统计（`duration_s` / `key_cnt` / `action_list`）据第三方静态分析经 `OneTrack#track` 发出，由 OneTrack 方法层覆盖（本仓库未独立复现该调用链） |
| 百度输入法 | `com.baidu.stats.*`、`com.baidu.speech.utils.analysis.*` 的 void 方法 | 百度统计 SDK 的记录与上传入口，以及语音识别的 ASR 采集上传；只停埋点，语音输入本身不受影响 |
| 讯飞输入法 | `com.iflytek.statssdk.*` 的 void 方法 | 讯飞统计 SDK 的记录与上传入口 |
| 微信输入法 | `h.trace.qq.com`、`*.bugly.*`、`*.rmonitor.qq.com`、`rdelivery/rconfig/release` | 灯塔埋点、Bugly 崩溃与 rmonitor 性能上报、配置与灰度下发；云输入与词库（`wetype.wxqcloud` / CDN）默认不拦 |
| 豆包输入法 | `mon`/`log.zijieapi.com`、`i.snssdk.com`、AppLog | 字节 AppLog 埋点与监控；配置校验（`rc`/`vcs`/`scc`/`rmc`）与云输入（`ime.doubao.com`）默认不拦 |
| SystemHelper | `dm.wo.com.cn` | 唯一已知上报地址 `http://dm.wo.com.cn:18080/register`（明文 HTTP、应用层加密封装），硬编码在 `c.d.a.b.d` 常量中；组件为运营商设备管理 / 网络优化用途，非恶意软件 |
| guardprovider | `flash.sec.miui.com` | 应用特征上传接口 |
| guardprovider | `detection-aigc.engine.miui.com` | AI 通话预警云检测 |
| guardprovider | `fraud-detection.engine.miui.com` | 反诈配置拉取 |
| guardprovider | 隔离进程体检（3.1.11+） | `GuardApplication` 用 `Context#bindIsolatedService` 绑定 `com.miui.guardprovider.zygoteprobe.internal.ZygoteProbeService`（清单里 `useAppZygote + isolatedProcess`，bind-instance 名 `zygoteprobe`），在 app zygote 预加载里核对 SELinux 状态、UID 与进程域。隔离进程与 app zygote 都不在注入范围，故拦**绑定**本身：`android.content.ContextWrapper` / `android.app.ContextImpl` 的 `bindIsolatedService(Intent,int,String,Executor,ServiceConnection)` 中，intent 组件类名以 `ZygoteProbeService` 结尾时返回 false，探针、结果消费与后续上报一并停用，其余绑定走 `proceed()`。判据只用组件类名后缀，不写死混淆类名 |
| guardprovider | KernelSU 策略探测（3.1.11+） | `android.os.SELinux#checkSELinuxAccess(String,String,String,String) -> boolean`，探测方拿 `u:r:ksu:s0` 当 targetContext 查询 binder call 规则，true 即判为 KernelSU。hook 后仅当参数里出现 `:ksu:` \/ 结尾 `:ksu` 时返回 false（答「不允许」），其它策略查询 `proceed()` 保持原语义。候选要求**唯一**，否则跳过并记 `gp sepolicy skip cands=N` |
| analytics | `*.miui.com` `*.xiaomi.com` `*.xiaomi.net` | 整域拦截，覆盖 tracking / om.tracking / 区域与备份域 / sdkconfig |
| analytics | `dns.google` `8.8.8.8` `8.8.4.4` | 6.33.0 国际版 DoH + IP 缓存重试通道 |
| securitycenter | `virus-engine.sec.miui.com` | 默认关闭：风险应用云查 |
| securitycenter | `framework.sec.miui.com` | 默认关闭：XSOF 合作方鉴权 |
| securitycenter | XSOF 行为库写入 | 结构判据：`SQLiteOpenHelper` 子类 + 实现的同包接口，再取「void、参数 1~2 个、首参落在混淆后单段短包（jo \/ ko \/ io \/ Qa）」的方法，**不限定 public**，命中 ≥4 个才 hook。类名与 bean 包每版都换（12.8.6 `Ra.k`+`Qa.*`、13.6.6-261013 `jo.k`+`io.*`、13.6.6-261028 `ko.k`+`jo.*`），所以不写死包名；261028 上真实写方法 `ko.k#A1(Ljo\/g;)V` 是 private final，把 Runnable post 到 Handler 异步落库，旧判据只认同包 bean 会全漏 |
| securitycenter | `data.sec.miui.com` | 默认关闭：月报、防窥/广告等配置接口 |
| securitycenter | `flash.sec.miui.com/user/cat` | 默认关闭：上传非系统应用包名数组（防窥分类） |
| securitycenter | `api.sec.miui.com/earthquake/volunteer/sensor/upload` | 默认开启：志愿者传感器，OAID + 经纬度 |
| securitycenter | `api.sec.miui.com/LBS/`、`/earthquake/`、`srv.sec.miui.com/earthquake/`、`gateway-papa.cloud.weizhi.com`、`eps.caict.ac.cn` | 默认关闭：地震预警 / 报警定位 / EPS |
| securitycenter | `srv.sec.miui.com/data/adb` | 默认关闭：ADB 授权验证 |
| guardprovider | `virus-engine.sec.miui.com` | 默认关闭：Flamingo 云查上传应用清单 |
| trustservice | `find.api.micloud.xiaomi.net` | 默认关闭：设备证书 / 密钥上报 |
| registration | `typdm.tydevice.com` | 默认开启：明文 HTTP 上传 CTEI / IMEI / MAC |
| registration | `zzhc.vnet.cn` | 默认关闭：设备注册（IMEI / IMSI / ICCID） |
| securitycenter | `fraud-detection.engine.miui.com` | 反诈配置 |
| securitycenter | `tracking.*.miui.com`、`sdkconfig.*.xiaomi.com` 共 10 条 | OneTrack 统计埋点；host 为裸域名（CN/RU/INTL/IN/IN/EU 五套），无路径依赖 |
| securitycenter | `flash.sec.miui.com` + `/detect/` | 检测接口 |
| packageinstaller | `api.installer.xiaomi.com` + `/avl/upload` | 上传接口 |
| packageinstaller | `api.installer.xiaomi.com` + `/statistics/appactive` | 活跃统计埋点 |
| packageinstaller | `api.installer.xiaomi.com` + `/info/layout` | 返回 `AdModel`，广告位配置 |
| market | `sdkconfig.ad.xiaomi.com` | 广告 SDK 配置 |
| xmsf | `adv.sec.miui.com` | 广告接口 |

## 默认关闭（会影响功能）

| 应用 | 规则 | 影响 |
|---|---|---|
| trustservice | `deviceapi.micloud.xiaomi.net` + MRM 屏蔽 | 远程认证、设备证书、查找设备 |
| 翻译组件 | `xiaomixiaoai.com` + `/speech/` | 语音识别；文字翻译不受影响 |

## 联想 ZUXOS（TabletUE / ZuiXlog / ZuiDeviceid）

取证机型：Lenovo TB324ZC，ZUXOS 2.0.10.262（`TB324ZC_CN_OPEN_USER_Q00029.0_A16_ZUXOS_2.0.10.262_ST_260919`），Android 16。
三个组件都在 `/system/priv-app` 下，均为默认启用的系统应用。下表判据全部来自这三个 APK 的 manifest、DEX 常量与 smali 分支，没有抓包与运行时验证；详细证据与未覆盖项见 [LENOVO.md](LENOVO.md)。

| 应用 | 规则 | 依据 |
|---|---|---|
| TabletUE | Reaper 方法层 | `com.lenovo.lps.reaper.sdk.AnalyticsTracker` 的 `trackEvent*` 全系列（11 个重载，含 `trackEventBegin/Duration/End`、`trackEventBySync`）返回前直接丢弃。判据是「方法名前缀 + void + 非 abstract」，不写死参数类型：同一份 SDK 在 TabletUE 里参数是混淆类 `b.d`，在 ZuiXlog 里是 `api.ParamMap`，写死会漏 |
| TabletUE | `content://com.lenovo.ue.device.provider/*` | `UxProvider#insert(Uri, ContentValues)` 返回 null（与它自己拒绝写入的分支一致）。manifest 里该 provider `exported=true`，权限 `com.lenovo.permission.ACCESS_USER_EXPERIENCE`；`/special` 分支还不经过 `privacy_help_improve_products` 开关 |
| TabletUE | `upload_info` 表 | 上报队列的落表方法 `com.lenovo.ue.device.database.e#c(SQLiteDatabase, ContentValues)` 走 `SQLiteDatabase.insert("upload_info", ...)`；按表名精确匹配拦 `insert`/`insertOrThrow`/`insertWithOnConflict`/`replace`/`replaceOrThrow`，返回 `-1`。表名取自 DEX 里的 DDL，不与其它库重名 |
| TabletUE | `uefsr.lenovomm.com`、`osfsr.lenovomm.com`、`gr.lenovomm.com` + `/reaper/server/` | FSR 是联想的反馈／服务报告出口，Reaper 上报走 `gr.lenovomm.com/reaper/server/{game,gameCompress}?appKey=`。`gr.lenovomm.com` 只断 `/reaper/server/` 前缀，同域其它接口不受影响 |
| TabletUE | 设备标识与已装应用 | 复用隐私 API 层：`TelephonyManager#getDeviceId`、`WifiInfo#getMacAddress`、`Build#getSerial`、`Settings.Secure` 的 `android_id`、`getInstalledPackages/Applications`。本组件是采集方（`r.a` 的 `g()/k()/o()` 分别取 DeviceId／MAC／Serial），不是在替用户查东西 |
| TabletUE | 使用记录 | `UsageStatsManager#queryEvents/queryUsageStats` 返回空；只影响本进程，系统「使用时长」显示不受影响 |
| ZuiXlog | Reaper 方法层 | 内嵌同一套 Reaper（参数类 `api.ParamMap`）；判据同上，按前缀匹配所以两包共用一份实现 |
| ZuiXlog | `content://my.xlog/xlog` | `XlogDBProvider#insert` 返回 null、`bulkInsert` 返回 0。manifest 对该 provider 声明了 `com.zui.xlog.service`（protectionLevel 0x3），代码内未见二次校验 |
| ZuiXlog | `osfsr.lenovomm.com`、`gr.lenovomm.com` + `/reaper/server/` | 与 TabletUE 同一套上报出口 |
| ZuiXlog | `UsageCollectorService` 采集入口 | **默认关闭**：`C(Intent)`（动作分发）与 `p`/`q`（两条采集落库路径）置空。关掉后系统「使用时长」类统计会缺数据 |
| ZuiDeviceid | `cloud-service.lenovomm.com` + `/zui/v1/imeimapping` | IMEI↔OAID 映射上报（`a#O(...)`）。同域还有 light／商店等接口，只断这一条路径 |
| ZuiDeviceid | Binder 取标识 | **默认关闭**：`DeviceidService$d#d()`（onTransact code=1）返回空串。该服务对 `com.zui.permission.GET_UDID` 有检查，OAID 未检查；返回空可能让调用方反复请求或报错 |

明确不拦：`push-rest.zui.com`（推送）、`uss.lenovomm.com`（账号）、乐商店的 `RemoteSilentInstallService`（静默安装）、`com.zui.browser` 的全部规则——前者一断就是推送／账号不可用，后两者当前 `suspended`／`stopped`，等有独立的验证环境再谈。

## 明确不拦

| 目标 | 原因 |
|---|---|
| `virus-engine.sec.miui.com` | 病毒库下载，拦了查杀能力下降 |
| `api.installer.xiaomi.com/interceptcheck` | 游戏安装安全拦截，属功能接口 |
| `find.api.micloud.xiaomi.net` | 设备证书（`PubCertRevise`），影响查找设备 |
| `account.*.xiaomi.com` / `account.*.xiaomixiaoai.com` | 登录与账号，拦了会导致应用不可用 |
| 安装器下载域名 | 应用下载安装主流程 |

## 设计约束

1. **域名规则必须使用完整子域**。使用 `xxx.com` 这类通配会连带拦掉同域下的功能接口，`sec.miui.com` 的教训即在此。
2. **路径规则使用精确前缀匹配**（`startsWith`），不做全路径 `contains`，避免跨进程误伤。
3. **方法层与域名层互不依赖**。方法层失配只影响自身，域名层继续工作；反之亦然。
4. **失败时倾向拦截**。读取不到配置、规则为空时按"拦截"处理，避免静默放行。
5. **可观测**。每次拦截、每次 hook 成功/失配都会落一条日志，便于定位是哪一层在起作用。

## 扩展新规则

1. 打开「记录未拦截访问」跑一段时间，收集目标进程实际访问的域名（日志中带 `?` 前缀）
2. 在该 APK 中确认域名的全部子域，排除功能接口
3. 在 `HookEntry` 对应分支增加 `Rule("host")` 或 `Rule("host", "/path")`
4. 在 `Config` 增加开关常量，在 `MainActivity` 增加对应条目
5. 重新构建，在目标应用上验证 `X(host)` / `X(host+path)` 日志（grep 用 `grep -F 'X(host'`）

若某接口同时承担上报与功能，优先按路径拆分，不要整域拦截。
