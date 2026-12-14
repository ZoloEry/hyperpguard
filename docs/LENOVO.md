# 联想 ZUXOS 适配说明

本文件记录 HyperPGuard 对联想系统组件的适配范围、取证依据与验证方法。判据摘要同时写在 [RULES.md](RULES.md)，这里放细节和「没做成的部分」。

## 一、适配对象

取证的设备是 **Lenovo TB324ZC**，系统 **ZUXOS 2.0.10.262**，build 号 `TB324ZC_CN_OPEN_USER_Q00029.0_A16_ZUXOS_2.0.10.262_ST_260919`，Android 16。
系统预装包共 356 个，其中与采集／上报直接相关的三个组件都在 `/system/priv-app`：

| 包名 | 版本 | APK | 角色 |
|---|---|---|---|
| `com.lenovo.ue.device` | 8.6.238-gc29e1a2-PRC | `/system/priv-app/TabletUE/TabletUE.apk` | 用户体验计划（UE）采集与上报，自带联想 Reaper 统计 SDK |
| `com.zui.xlog` | 1.2.0.0072 | `/system/priv-app/ZuiXlog/ZuiXlog.apk` | 使用行为采集，事件库 `xlog.db`，内嵌同一套 Reaper |
| `com.zui.deviceidservice` | 1.0.7 | `/system/priv-app/ZuiDeviceidService/ZuiDeviceidService.apk` | 设备标识服务，IMEI↔OAID 映射上报，Binder 对外发标识 |

三者都默认启用（`enabled=0` 是系统应用的默认状态，不是禁用），也都没有 `stopped`。

## 二、取证方法

1. `pm list packages -s` + `dumpsys package <pkg>` 确认包存在、版本、sharedUser、provider／service 的 exported 与 permission。
2. `pm path` 取 APK，复制到 `/data/local/tmp/recon/`（只读副本，不动原包）。
3. jadx 反编译到 `/tmp/zrecon/<pkg>/sources/`，同时用 Python 解 `classes.dex` 的 `string_ids`／`type_ids`／`proto_ids`／`method_ids` 得到完整方法描述符，两份交叉核对。
4. 域名字符串按「常量原文 + 引用它的宿主方法」记录，不按域名后缀反推用途。
5. 表名与 DDL 取自 DEX 里的 `CREATE TABLE` 常量，不按库名猜。

**没有做的**：抓包、进程调度跟踪。域名与表名是「代码具备的结构」，不是「此刻正在上传」的证据；注入与网络层已在真机验证，见文末实测记录。

## 三、四层落点

### 网络出口（`HookEntry` 的 handler 里注册 `NetGuard.Rule`）

| 域名 | 路径前缀 | 用途 |
|---|---|---|
| `uefsr.lenovomm.com` | — | TabletUE 的 FSR 上报出口（`r.b`） |
| `osfsr.lenovomm.com` | — | FSR 上报出口（`e.f`、`o.b`、`o.d`） |
| `gr.lenovomm.com` | `/reaper/server/` | Reaper 批量上报，`…/game?appKey=` 与 `…/gameCompress?appKey=` 都在这个前缀下 |
| `cloud-service.lenovomm.com` | `/zui/v1/imeimapping` | IMEI↔OAID 映射。同域还有其它接口，只断这一条 |

未纳入的域名：`push-rest.zui.com`（推送）、`uss.lenovomm.com`（账号）、`adapi.lenovomm.com`（乐商店开发者信息）、`sdac.lenovo.com`（激活统计）。这些一断就是功能不可用或范围说不清，默认不碰。

### 方法层

`ReaperHooks`——联想 Reaper SDK 的统一收口，被 TabletUE 与 ZuiXlog 两个包共用一份实现：

- 定位：`com.lenovo.lps.reaper.sdk.AnalyticsTracker` 里 `trackEvent` 开头的 void 方法，共 11 个重载。
- 为什么不写死签名：两个 APK 内嵌的 SDK 版本不同，第三个参数一个是混淆类 `b.d`、一个是 `api.ParamMap`；按「前缀 + void + 非 abstract/native」匹配，版本升级加个重载也能挂上。
- 只拦 void：`getInstance`、`countEvent`、`isPermitReportData` 这类查询保持原样，免得组件把 SDK 当成「没初始化」走异常分支。

`LenovoHooks`——对外接口、本地队列与服务入口：

| 方法 | 返回值 | 理由 |
|---|---|---|
| `UxProvider#insert(Uri, ContentValues)` | `null` | 与它自己拒绝写入的分支一致 |
| `XlogDBProvider#insert` / `bulkInsert` | `null` / `0` | 同上 |
| `UsageCollectorService#C(Intent)`、`p`、`q` | `null`（void） | 采集入口；默认关 |
| `DeviceidService$d#d()` | `""` | Binder 跨进程取 OAID；默认关 |

### 本地存储

`upload_info` 表（TabletUE 的上报队列，DDL 来自 DEX）：

```sql
CREATE table IF NOT EXISTS upload_info (
  row_id INTEGER PRIMARY KEY AUTOINCREMENT,
  tag TEXT NOT NULL, permanent INTEGER NOT NULL,
  time BIGINT NOT NULL, count INTEGER NOT NULL, events TEXT NOT NULL
);
```

拦的是 `SQLiteDatabase` 的 `insert`／`insertOrThrow`／`insertWithOnConflict`／`replace`／`replaceOrThrow`，首参表名精确匹配，返回 `-1`。
`xlog.db` 的 `xlog`／`logs` 两张表没有走这条路：表名太通用，容易连带拦到同进程其它库的同名表，所以 ZuiXlog 只从 provider 与采集入口两头收。

### 隐私 API

TabletUE 复用已有的 `PrivacyApis`：设备标识（IMEI／MAC／序列号／Android ID）与已装应用列表、使用记录查询。
这个组件本身就是采集方（`r.a` 的 `g()/k()/o()` 分别取 DeviceId／MAC／Serial），拦它不影响用户自己的查询。

## 四、默认值与理由

| 开关 | 默认 | 理由 |
|---|---|---|
| 组的三个总开关 | 开 | 用户装上就是为了拦 |
| Reaper 埋点（两包） | 开 | 纯埋点，事件不入队即不落盘 |
| UxProvider / XlogDBProvider | 开 | 对外写入接口，拦了只是别的应用写不进去 |
| `upload_info` | 开 | 待上报队列，拦了等于丢弃 |
| FSR / Reaper 域名 | 开 | 只覆盖上报路径 |
| TabletUE 设备标识与已装应用 | 开 | 采集方拿不到标识，功能不受影响 |
| TabletUE 使用记录 | 开 | 只影响本进程 |
| `UsageCollectorService` 采集 | **关** | 关掉后系统「使用时长」类统计会缺数据 |
| Binder 取标识（OAID） | **关** | 返回空串可能让调用方反复请求或报错 |

## 五、没做成 / 待验证

1. **Reaper 的汇聚点没有覆盖**：TabletUE 里 `com.lenovo.lps.reaper.sdk.b#L(...)`／`#M(...)` 是 `AnalyticsTracker` 的下游，直接调 `b.L` 的路径（如果有）不会被拦。当前只从公共 API 入口收，够用但不算完整。
2. **ZuiXlog 的 `xlog.db` 直写路径未覆盖**：`DeamonService`、`XlogDbService` 里是否绕过 provider 直接 `SQLiteDatabase.insert` 没查清，没敢按表名拦。
3. **OAID 的 zui 分支未定性**：`DeviceidService` 里存在「普通 OAID 被关掉时，识别为 zui 应用返回另一份 OAID」的分支（`Settings.Global` 的 `zui_deviceid_oaid_enabled`，默认 1），但 `E(callingPackage)` 的判别标准没核对到，所以没有做「只给非 zui 应用返回空」这种精细策略。
4. **乐商店、浏览器没做**：`com.lenovo.leos.appstore` 当前 `suspended` + `stopped`，`com.zui.browser` 当前 `stopped`，拿不到运行期证据，规则先不写。
5. **`com.zui.safecenter`、`com.lenovo.lsf.device` 没做**：前者属安全中心类，四层落点要对齐小米的 securitycenter 才有意义；后者的 `my.upsreport` provider 用 `com.lenovo.lsf.device.UPS_SDK` 保护，且 `protectionLevel=0`（normal），值得单独审，但顾虑是推送依赖。
6. **TabletUE 自己还有一条「体验计划开关」判定**：代码读 `Settings.Global` 的 `privacy_help_improve_products`，`special` 分支不经过它。也就是说系统设置里把关掉之后仍有 `/special` 路径，这一点模块没法替用户判断，只能靠本适配把 `/special` 一起拦掉。

## 六、验证步骤

```sh
# 1. 装机后确认作用域（三个包都要勾上）
adb shell dumpsys package com.zui.xlog | head -3

# 2. 让进程重新注入（覆盖安装后旧进程不会自动补）
adb shell am force-stop com.lenovo.ue.device
adb shell am force-stop com.zui.xlog
# deviceidservice 是常驻服务，停几秒会被系统拉起

# 3. 看日志
adb logcat -s HyperPGuard | grep -E "attach lenovo|attach zui|reaper |db ue|hook ok|hook miss|X\(host"

# 期望：
#   attach lenovo.ue.device
#   reaper ue hooked=11
#   db ue upload_info methods=5
#   attach zui.xlog / reaper xlog hooked=11
#   attach zui.deviceidservice
# 命中时报 X(host) 或 X(host+path)
```

关闭某一项后，对应日志应当停止出现，功能侧回到原样；组开关关掉后连 `attach` 都不再打。

## 七、回滚

所有改动集中在 5 个文件，逐个回退即可，没有状态迁移：

```
META-INF/xposed/scope.list            删三行包名
Config.java                           删 K_G_LENOVO_* / K_LUE_* / K_LXLOG_* / K_LDID_* 与对应 DEFAULTS
HookEntry.java                        删 handlers 三行与三个 h_ 方法
MainActivity.java                     删 GROUPS 里三个 Group
I18n.java                             删「联想 ZUXOS」一节
ReaperHooks.java / LenovoHooks.java   整文件删除
```

配置里已经写进 `Settings.Global` 的键留着无副作用：`Config.on()` 读不到就回退 `DEFAULTS`，键被删掉后对应代码不再存在。

## 八、实测记录（2026-12-14）

在本文开头那台 TB324ZC 上装了自签构建（2.1.3 / vc85），作用域勾选三个包后逐个杀掉进程重开，`logcat -s HyperPGuard` 结果：

```
# com.lenovo.ue.device
attach lenovo.ue.device
hook ok android.app.ApplicationPackageManager#getInstalledPackages / getInstalledApplications
hook ok android.app.usage.UsageStatsManager#queryEvents / queryUsageStats
telephony ids hooked=10   mac hooked=1   serial hooked=1   android_id hooked=1
reaper ue hooked=11
hook ok com.lenovo.ue.device.provider.UxProvider#insert
db ue upload_info methods=5

# com.zui.xlog
attach zui.xlog
hook ok com.zui.xlog.provider.XlogDBProvider#insert / bulkInsert
reaper xlog hooked=11

# com.zui.deviceidservice
attach zui.deviceidservice
zui.deviceidservice X(host+path) cloud-service.lenovomm.com/zui/v1/imeimapping
```

设备标识服务自己的日志确认请求被断：

```
E ZuiDeviceid-CommonUtils: NuploadImeiAndOaidToServer error.blocked by HyperPGuard: cloud-service.lenovomm.com
D ZuiDeviceid-MainService: upload IMEI to server failed:blocked by HyperPGuard: cloud-service.lenovomm.com
```

- Reaper 的 11 个重载在两个包里都挂上了，说明按前缀匹配确实跨版本有效。
- `miui.telephony.*` 两条 miss 正常：联想系统没有小米的 telephony 扩展类。
- `UsageCollectorService` 与 OAID 返回两项默认关闭，实测未开，日志里没有对应条目。
