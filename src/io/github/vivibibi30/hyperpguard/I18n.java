package io.github.vivibibi30.hyperpguard;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/**
 * 界面英文文案。
 *
 * 只做「整句查表」：中文是默认与唯一来源，查不到就原样返回，
 * 所以漏译只会退回中文，不会出现空字符串。设置页与常用对话框已覆盖，
 * 日志、诊断正文等长文本仍为中文。
 */
final class I18n {

    private static final Map<String, String> EN = new HashMap<>();
    private static Boolean english;

    private I18n() {
    }

    static boolean english() {
        if (english == null) {
            String lang = java.util.Locale.getDefault().getLanguage();
            english = lang != null && lang.startsWith("en");
        }
        return english;
    }

    static String t(String zh) {
        if (zh == null || zh.isEmpty() || !english()) return zh;
        String v = EN.get(zh);
        return v == null ? zh : v;
    }

    /** 带参数的翻译：中文模板与英文模板都用 %d / %s */
    static String text(String zh, Object... args) {
        if (!english()) return String.format(zh, args);
        String en = EN.get(zh);
        return String.format(en == null ? zh : en, args);
    }

    /** 把整棵界面树里的文本按表替换，用于程序化构建的界面 */
    static void apply(View root) {
        if (root == null || !english()) return;
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            CharSequence cs = tv.getText();
            if (cs != null) {
                String v = EN.get(cs.toString());
                if (v != null) tv.setText(v);
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) apply(g.getChildAt(i));
        }
    }

    static {
        // 分组
        EN.put("系统安全组件", "System security");
        EN.put("安全中心", "Security Center");
        EN.put("小米统计", "Xiaomi Analytics");
        EN.put("应用安装器", "Package installer");
        EN.put("应用商店", "App store");
        EN.put("小米服务框架", "Mi services");
        EN.put("运营商服务", "Carrier services");
        EN.put("移动 DM（RegService）", "Mobile DM (RegService)");
        EN.put("系统诊断（MiSight）", "Diagnostics (MiSight)");
        EN.put("小米可信服务", "Xiaomi Trust Service");
        EN.put("翻译组件", "Translation");

        // SystemHelper
        EN.put("上报", "Reporting");
        EN.put("拦截 dm.wo.com.cn 的设备 / SIM / 基站 / 应用列表上报",
                "dm.wo.com.cn — device / SIM / cell / installed apps");
        EN.put("整进程断网", "Block all traffic");
        EN.put("该进程所有外网请求一并拦截，只留本机回环（默认关闭）",
                "Off by default: only the report host and method hooks are blocked. When on, all outbound requests from this process are blocked, loopback only");
        EN.put("权限在开机激活时确认；本模块只拦上报，不回收已授予的权限",
                "Permissions are granted during setup; this module only blocks reporting and does not revoke granted permissions");

        // 通用子项
        EN.put("定位（GPS）", "Location (GPS)");
        EN.put("位置查询返回空（只对本应用）", "For this app only: location queries return empty");
        EN.put("基站信息", "Cell info");
        EN.put("基站查询返回空；不影响信号显示（只对本应用）",
                "For this app only: cell queries return empty; signal display unaffected");
        EN.put("Wi-Fi 扫描", "Wi-Fi scan");
        EN.put("扫描列表置空，SSID / BSSID 清空（只对本应用）",
                "For this app only: scan results emptied, SSID / BSSID cleared");
        EN.put("通讯录 / 通话读取", "Contacts / call log");
        EN.put("通讯录 / 通话 / 短信读取", "Contacts / calls / SMS");
        EN.put("通讯录 / 通话查询返回空（只对本应用）；来电识别会受影响",
                "For this app only: queries return empty; caller ID may be affected");

        // guardprovider
        EN.put("应用列表云查", "Cloud app-list check");
        EN.put("拦截 flash.sec.miui.com 云查；不动病毒库",
                "Blocks flash.sec.miui.com only; virus database untouched");
        EN.put("AI 通话预警云检测", "AI call warning check");
        EN.put("反诈配置拉取", "Anti-fraud config fetch");
        EN.put("云查上传（Flamingo）", "Cloud scan upload (Flamingo)");
        EN.put("拦截 virus-engine.sec.miui.com 的应用清单上传；本地病毒库照常",
                "virus-engine.sec.miui.com; app list is no longer uploaded, local virus database still works");
        EN.put("静默录屏", "Silent screen recording");
        EN.put("阻止 createVirtualDisplay 整屏录制；正常截屏不受影响",
                "Blocks createVirtualDisplay; normal screenshots unaffected");
        EN.put("隔离进程体检", "Isolated-process probe");
        EN.put("拦截对 ZygoteProbeService 的绑定；SELinux / UID 体检及其结果上报一并停用",
                "Blocks binding ZygoteProbeService; the SELinux / UID environment probe and its report stop running");
        EN.put("KernelSU 策略探测", "KernelSU policy probe");
        EN.put("拦截带 ksu 目标的 SELinux 策略查询并答「不允许」；其它策略查询照常",
                "SELinux policy queries targeting ksu answer \"denied\"; other policy queries pass through unchanged");
        EN.put("引擎日志上传", "Engine log upload");
        EN.put("拦截 logupdate.avlyun.sec.miui.com 日志回传；本地查毒与病毒库更新照常",
                "logupdate.avlyun.sec.miui.com; only log upload is affected, scanning and database updates still work");
        EN.put("AI 反诈逻辑在本组件的 AiGuardService 内，用于通话场景；SystemHelper 只做运营商侧上报",
                "AI anti-fraud runs in this component's AiGuardService for calls; SystemHelper only handles carrier-side reporting");

        // securitycenter
        EN.put("XSOF 行为查询", "XSOF behaviour queries");
        EN.put("第三方查不到截图 / 通话 / 屏幕共享记录",
                "Third parties can no longer read screenshots, calls or screen-share records");
        EN.put("病毒库云查", "Virus database cloud check");
        EN.put("拦截 virus-engine.sec.miui.com 的云端查毒",
                "virus-engine.sec.miui.com; cloud scanning stops when on");
        EN.put("XSOF 合作方鉴权", "XSOF partner auth");
        EN.put("拦截 framework.sec.miui.com；可能影响第三方调用",
                "framework.sec.miui.com; third-party calls may be affected");
        EN.put("月报与配置上报", "Monthly report and config");
        EN.put("拦截 data.sec.miui.com（含防窥 / 广告接口）",
                "data.sec.miui.com, includes anti-peek and ad endpoints");
        EN.put("防窥分类上报", "Anti-peek category upload");
        EN.put("拦截非系统应用包名数组上传；防窥识别可能变差",
                "Uploads non-system package names; anti-peek accuracy may drop");
        EN.put("志愿者传感器上报", "Volunteer sensor upload");
        EN.put("拦截 OAID + 经纬度 + 时间上报；非志愿者无影响",
                "OAID + coordinates + time; no effect for non-volunteers");
        EN.put("地震/报警/EPS 定位", "Quake / emergency / EPS location");
        EN.put("拦截定位查询；地震预警、紧急报警定位可能失效",
                "Earthquake warning and emergency location may stop working");
        EN.put("ADB 授权验证", "ADB auth check");
        EN.put("拦截 srv.sec.miui.com/data/adb；ADB 安装授权可能失败",
                "srv.sec.miui.com/data/adb; ADB install auth may fail");
        EN.put("行为库写入", "Behaviour DB writes");
        EN.put("拦截 screenshot / screen_share / voip_record 等 8 张表的写入",
                "Blocks writes to 8 tables including screenshot, screen_share and voip_record");
        EN.put("设备标识", "Device identifiers");
        EN.put("IMSI / ICCID / 手机号 / IMEI 返回空；剩余流量、套餐查询会失效",
                "IMSI / ICCID / phone number / IMEI; data-usage and plan queries may fail");
        EN.put("广告位与推送下发", "Ad slots and push config");
        EN.put("拦截 adv 广告位、网络助手推送、满意度问卷的配置拉取",
                "Ad slots, network assistant push and surveys; no config is fetched when on");

        // analytics
        EN.put("阻断 DoH 旁路", "Block DoH bypass");
        EN.put("拦截 dns.google 与 8.8.8.8 的 DoH 解析，防绕过域名规则",
                "dns.google and 8.8.8.8, prevents DNS-based rule bypass");

        // packageinstaller
        EN.put("AVL 上报", "AVL upload");
        EN.put("网络层 + 方法层拦截安装信息上传；病毒扫描结果可能缺失",
                "Network + method layer; install info is no longer uploaded, scan results may be missing");
        EN.put("安装活跃统计", "Install activity stats");
        EN.put("网络层 + 方法层拦截安装活跃上报；无功能影响",
                "Network + method layer; no install activity is reported, no functional impact");
        EN.put("安装页广告位", "Installer ad slots");
        EN.put("网络层 + 方法层拦截安装页推荐位配置拉取",
                "Network + method layer; the installer no longer fetches recommended-app config");
        EN.put("设备标识（OAID）", "Device ID (OAID)");
        EN.put("MSA SDK 返回空串；只影响广告归因，不影响安装",
                "MSA SDK receives an empty string; ad attribution only, installing still works");
        EN.put("云端配置下发", "Cloud config push");
        EN.put("阻断安装器云端参数（含「未查询到备案」提示），按内置默认值展示",
                "Blocks installer cloud parameters including the unregistered-app notice; built-in defaults are used instead");
        EN.put("风险校验查询", "Risk verification query");
        EN.put("拦截 verify / tz.sec.xiaomi.com；安装风险检测失效，包名与哈希不外发",
                "verify / tz.sec.xiaomi.com; install risk check is bypassed, package name and hash are no longer sent");
        EN.put("游戏防篡改检查", "Game integrity check");
        EN.put("拦截 game/interceptcheck；游戏安装的完整性校验失效",
                "game/interceptcheck; integrity check on game installation is bypassed");

        // market / xmsf
        EN.put("广告配置下发", "Ad config push");
        EN.put("使用统计上报", "Usage stats upload");
        EN.put("拦截 tracking.miui.com/track；不影响下载与安装",
                "tracking.miui.com/track; statistics only, downloads and installs unaffected");
        EN.put("拦截 tracking.miui.com/track；不影响推送与登录",
                "tracking.miui.com/track; statistics only, push and sign-in unaffected");
        EN.put("广告接口", "Ad API");

        // registration
        EN.put("设备注册（zzhc）", "Device registration (zzhc)");
        EN.put("拦截 IMEI / IMSI / ICCID 注册上报；VoLTE / 运营商功能可能异常",
                "IMEI/IMSI/ICCID; VoLTE and carrier features may break");
        EN.put("明文 CTEI 上报", "Plaintext CTEI upload");
        EN.put("拦截 http://typdm.tydevice.com 的 IMEI / MAC / BSSID 明文 GET",
                "http://typdm.tydevice.com — IMEI / MAC / BSSID sent in a plain GET");

        // misight
        EN.put("日志上传", "Log upload");
        EN.put("拦截 feedback.miui.com/misight/upload；主动反馈传不了日志包",
                "feedback.miui.com/misight/upload; manual feedback can no longer attach logs");
        EN.put("售后检测", "After-sales diagnostics");
        EN.put("拦截 port.sec.miui.com/mqsas；售后远程检测拿不到日志",
                "port.sec.miui.com/mqsas; remote after-sales diagnostics get no logs");
        EN.put("客服诊断", "Support diagnostics");
        EN.put("拦截 chat.kefu.mi.com/openapi/misight/diagnostic；在线客服远程诊断不可用",
                "chat.kefu.mi.com/openapi/misight/diagnostic; online support diagnostics unavailable");
        EN.put("事件日志上传", "Event log upload");
        EN.put("拦截 event-log.cnbj1.mi-fds.com；本地记录不受影响",
                "event-log.cnbj1.mi-fds.com; diagnostic events are no longer sent, local records unaffected");
        EN.put("触发条件是用户主动反馈或售后远程诊断；本地记录不等于已经上传",
                "Triggered only by user-initiated feedback or remote after-sales diagnostics; local records do not mean uploaded");

        // trustservice
        EN.put("屏蔽 MRM 认证链", "Block MRM auth chain");
        EN.put("断 MRM 认证链；会影响设备证书 / 查找设备", "Affects device certificate and Find Device");
        EN.put("设备证书/密钥上报", "Device cert / key upload");
        EN.put("拦截 find.api.micloud.xiaomi.net；查找设备、设备证书可能异常",
                "find.api.micloud.xiaomi.net; Find Device and device certificates may fail");

        // aiasst
        EN.put("语音识别上传", "Speech upload");
        EN.put("只断 /speech/ 路径；文字翻译照常",
                "Only the /speech/ path is blocked; text translation still works");

        // 界面骨架
        EN.put("开关打开 = 拦截该行为；开关关闭 = 放行", "On = block, off = allow");
        EN.put("总开关", "Master switch");
        EN.put("开关关闭后本模块在所有进程不生效", "When off, the module does nothing in any process");
        EN.put("路径特征", "Path matching");
        EN.put("按路径特征识别上报，是否生效", "Whether path-based report detection applies");
        EN.put("记录未命中访问", "Log unmatched hosts");
        EN.put("清空行为库", "Clear behaviour database");
        EN.put("清空行为库？", "Clear behaviour database?");
        EN.put("已清空，安全中心下次启动会重建空库", "Cleared; Security Center will rebuild an empty database on next start");
        EN.put("会停止安全中心进程，并删除它的行为库文件（含 -wal / -shm）。历史记录不可恢复；安全中心下次启动会重建一个空库。本模块的开关与拦截不受影响。",
                "Stops Security Center and deletes its behaviour database (including -wal / -shm). History cannot be recovered; an empty database is rebuilt on next start. Module switches and blocking are unaffected.");
        EN.put("把没命中规则的域名写进日志，排查漏拦时临时打开",
                "Writes hosts that matched no rule to the log; enable temporarily when hunting for missed rules");
        EN.put("行为库状态", "Behaviour DB status");
        EN.put("自定义规则", "Custom rules");
        EN.put("按域名、域名/路径 或 类名#方法 追加拦截，当前 " + "%d" + " 条",
                "Domain, domain/path or class#method rules — %d total");
        EN.put("隐藏桌面图标", "Hide launcher icon");
        EN.put("隐藏后从 LSPosed 模块页进入本界面", "Open this screen from the LSPosed module page after hiding");
        EN.put("查看日志", "View log");
        EN.put("分享日志", "Share log");
        EN.put("自检", "Self-check");
        EN.put("全部启用", "Enable all");
        EN.put("全部停用", "Disable all");
        EN.put("全部重启", "Restart all");
        EN.put("重启", "Restart");
        EN.put("使用说明", "Usage guide");
        EN.put("知道了", "OK");
        EN.put("添加", "Add");
        EN.put("清空", "Clear");
        EN.put("关闭", "Close");
        EN.put("取消", "Cancel");
        EN.put("免责声明", "Disclaimer");
        EN.put("我已阅读", "I have read it");
        EN.put("查看完整条款", "View full terms");
        EN.put("我知道了", "Got it");
        EN.put("复制", "Copy");
        EN.put("分享", "Share");
        EN.put("稍后", "Later");
        EN.put("打开发布页", "Open releases");
        EN.put("检查更新", "Check for updates");
        EN.put("刷新", "Refresh");
        EN.put("关于", "About");
        EN.put("通用", "General");
        EN.put("组件拦截", "Components");
        EN.put("统计埋点上报", "Usage stats upload");
        EN.put("拦截 tracking.*.miui.com / sdkconfig.*.xiaomi.com；不影响功能",
                "tracking.*.miui.com / sdkconfig.*.xiaomi.com; statistics only, no functional impact");
        EN.put("广告组件（MSA）", "Ads (MSA)");
        EN.put("广告使用画像", "Ad usage profile");
        EN.put("应用打开记录与最后使用时间按「少推广告」返回",
                "Reads whether apps were opened today and their last-used time; answers the fewer-ads side");
        EN.put("广告埋点上报", "Ad event tracking");
        EN.put("OneTrack 的 track / adTrack 返回空",
                "OneTrack track / adTrack methods return immediately");
        EN.put("开屏广告", "Splash ads");
        EN.put("requestSplashScreen 返回空 Intent；应用自己的启动页不受影响",
                "requestSplashScreen returns a null Intent; the app's own launch screen is untouched");
        EN.put("网络管理服务", "Network manager");
        EN.put("诊断统计上报", "Diagnostics upload");
        EN.put("拦截 OneTrack 埋点 + tracking.miui.com；网络设置与信号不受影响",
                "OneTrack + tracking.miui.com; statistics only, network settings unaffected");
        EN.put("AI 内容识别", "AI content recognition");
        EN.put("统计埋点", "Event tracking");
        EN.put("拦截 OneTrack 埋点 + tracking.miui.com；本地识别与模型推理照常",
                "OneTrack + tracking.miui.com; local recognition and inference stay intact");
        EN.put("删除", "Delete");
        EN.put("还没有规则", "No rules yet");
        EN.put("添加或删除后需要重启对应应用才生效", "Restart the target app after adding or removing a rule");
        EN.put("域名、域名/路径 或 类名#方法", "domain, domain/path or class#method");
        EN.put("环境自检", "Self-check");
        EN.put("全断网（推荐）", "Block all traffic (recommended)");
        EN.put("该进程所有外网请求一并拦截；云端换域名也不用管",
                "Every outbound request in this process is blocked; host changes do not matter");
        EN.put("发现新版本 v", "New version v");
        EN.put("拦截 fxltsbl.com 的 App 清单 / SIM 标识上报", "fxltsbl.com — installed apps / SIM identifiers");
        EN.put("微信输入法", "WeChat IME");
        EN.put("豆包输入法", "Doubao IME");
        EN.put("拦截灯塔 h.trace.qq.com 与配置 / 灰度下发；输入与候选不受影响",
                "Beacon h.trace.qq.com plus config/rollout delivery; effect: telemetry and rollout only, typing and candidates unaffected");
        EN.put("崩溃与性能上报", "Crash and performance reporting");
        EN.put("拦截 Bugly 崩溃上报与 rmonitor 性能监控；应用照常运行",
                "Bugly crash reports and rmonitor performance data; effect: only these two data types stop, the app keeps working");
        EN.put("云输入与词库", "Cloud input and dictionaries");
        EN.put("拦截微信云与 CDN；云联想、词库同步、皮肤下载不可用",
                "WeChat cloud and CDN; off by default: enabling it breaks cloud suggestions, dictionary sync and skin downloads");
        EN.put("拦截 AppLog 埋点域名；输入与候选不受影响",
                "AppLog telemetry hosts; effect: telemetry only, typing and candidates unaffected");
        EN.put("配置与校验", "Config and verification");
        EN.put("拦截配置、灰度与校验域名；配置下发可能失败",
                "Config, rollout and verification hosts; off by default: enabling it may break config delivery");
        EN.put("云输入服务", "Cloud input service");
        EN.put("拦截输入法服务端；云联想不可用",
                "IME backend; off by default: enabling it disables cloud suggestions");
        EN.put("搜狗输入法", "Sogou IME");
        EN.put("统计上报", "Usage stats");
        EN.put("拦截 kpi2 与 instantpb 埋点；输入、候选与词库不受影响",
                "kpi2 and instantpb endpoints; effect: statistics only, typing/candidates/user dictionary unaffected");
        EN.put("剪贴板采集", "Clipboard collection");
        EN.put("阻止 ClipboardLogHelper 记录剪贴板内容与长度；剪贴板历史可能不可用，复制粘贴本身不受影响",
                "ClipboardLogHelper records clipboard text and length; effect: clipboard history may stop working, copy/paste itself is unaffected");
        EN.put("小米输入法", "Mi IME");
        EN.put("拦截 OneTrack 埋点与 tracking / sdkconfig 域名；输入与联想不受影响；自研击键统计无稳定域名，未覆盖",
                "OneTrack methods + tracking/sdkconfig hosts; effect: tracking only, typing and suggestions unaffected. Keystroke stats have no stable host and are not covered");
        EN.put("百度输入法", "Baidu IME");
        EN.put("拦截 com.baidu.stats 的记录与上传；只影响统计",
                "com.baidu.stats record and upload entries; statistics only");
        EN.put("拦截 com.baidu.speech.utils.analysis 的 ASR 上传；语音输入仍可用",
                "com.baidu.speech.utils.analysis; off by default: when switched on, ASR audio stops being uploaded; voice input still works");
        EN.put("语音采集上传", "Voice data upload");
        EN.put("搜索", "Search");
        EN.put("没有匹配的开关", "No matching switches");
        EN.put("本机未安装该组件", "Not installed on this device");
        EN.put("本机未安装该组件，无需加入作用域", "This component is not installed on this device");
        EN.put("讯飞输入法", "iFlytek IME");
        EN.put("拦截 com.iflytek.statssdk 的记录与上传；只影响统计",
                "com.iflytek.statssdk record and upload entries; statistics only");
        EN.put("拦截设备 / SIM / 基站 / 应用列表上报；权限不回收。",
                "Blocks device / SIM / cell / app-list reports; granted permissions are not revoked.");
        EN.put("拦截应用列表云查、反诈配置拉取、病毒库上传，阻止静默录屏；本地查毒与截屏照常。",
                "Blocks cloud app-list lookup, anti-fraud config pull and virus-db upload, stops silent screen recording; local scanning and screenshots still work.");
        EN.put("拦截行为库写入、月报、防窥分类、广告位与统计上报；定位与通讯录查询返回空。",
                "Blocks behavior-DB writes, monthly reports, privacy classification, ad slots and analytics; location and contacts queries return empty.");
        EN.put("拦截 tracking / sdkconfig 埋点，可另开阻断 DoH 旁路；不影响功能。",
                "Blocks tracking / sdkconfig events; the DoH bypass block is a separate switch; no feature impact.");
        EN.put("拦截安装信息上报、推荐位配置与风险校验查询；安装照常。",
                "Blocks install info reporting, recommendation config and risk-check queries; installing still works.");
        EN.put("拦截广告配置下发与使用统计；下载安装照常。",
                "Blocks ad config push and usage stats; downloads and updates still work.");
        EN.put("拦截广告接口与统计上报；推送与登录照常。",
                "Blocks ad endpoints and stats; push and sign-in still work.");
        EN.put("拦截使用画像、埋点上报与开屏广告；应用自身启动页照常。",
                "Blocks usage profile, tracking and splash ads; the app's own splash screen still works.");
        EN.put("拦截诊断统计上报；网络设置与信号照常。",
                "Blocks diagnostics tracking; network settings and signal are unaffected.");
        EN.put("拦截内容识别埋点；本地识别与推理照常。",
                "Blocks content-recognition tracking; local recognition and inference still work.");
        EN.put("拦截统计上报与剪贴板采集；输入、候选与词库照常。",
                "Blocks stats reporting and clipboard capture; typing, candidates and the dictionary still work.");
        EN.put("拦截埋点上报；输入与联想照常。",
                "Blocks tracking; typing and suggestions still work.");
        EN.put("拦截统计上报与 ASR 语音上传；本地语音输入仍可用。",
                "Blocks stats reporting and ASR audio upload; on-device voice input still works.");
        EN.put("拦截统计记录与上传；输入照常。",
                "Blocks stats records and uploads; typing still works.");
        EN.put("拦截埋点与崩溃上报；云输入需另开对应开关。",
                "Blocks tracking and crash reports; cloud input has its own switch.");
        EN.put("拦截埋点上报；配置与云输入各有单独开关。",
                "Blocks tracking; config and cloud input have their own switches.");
        EN.put("拦截设备注册与明文 CTEI 上报；VoLTE 等运营商功能可能异常。",
                "Blocks device registration and plaintext CTEI reporting; VoLTE and some carrier features may break.");
        EN.put("拦截 App 清单与 SIM 标识上报；基站与 Wi-Fi 查询返回空。",
                "Blocks app-list and SIM identifier reporting; cell / Wi-Fi queries return empty.");
        EN.put("拦截反馈、售后、客服三类日志上传；本地记录照常。",
                "Blocks feedback, after-sales and support log uploads; local records remain.");
        EN.put("拦截认证链与设备证书上报；查找设备可能异常。",
                "Blocks attestation-chain and device-certificate reports; Find Device may break.");
        EN.put("只断 /speech/ 语音上传；文字翻译照常。",
                "Blocks only the /speech/ voice upload; text translation still works.");
        EN.put("拦截 detection-aigc.engine.miui.com",
                "blocks detection-aigc.engine.miui.com");
        EN.put("拦截 fraud-detection.engine.miui.com",
                "blocks fraud-detection.engine.miui.com");
        EN.put("拦截 sdkconfig.ad.xiaomi.com",
                "blocks sdkconfig.ad.xiaomi.com");
        EN.put("拦截 adv.sec.miui.com",
                "blocks adv.sec.miui.com");
        EN.put("拦截 tracking / om.tracking / sdkconfig 三个埋点域名",
                "blocks tracking / om.tracking / sdkconfig reporting");

        // 联想 ZUXOS
        EN.put("联想设备体验（TabletUE）", "Lenovo device experience (TabletUE)");
        EN.put("联想日志（ZuiXlog）", "Lenovo logs (ZuiXlog)");
        EN.put("联想设备标识（ZuiDeviceid）", "Lenovo device IDs (ZuiDeviceid)");
        EN.put("拦截 Reaper 的 trackEvent 系列；事件不入队、不落盘，也不在联网后补发",
                "blocks the Reaper trackEvent series; events never queue, persist or resend");
        EN.put("对外接口", "Exported interface");
        EN.put("阻止其他应用往 UxProvider 写记录；本组件自己的读取照常",
                "blocks writes into UxProvider from other apps; its own reads still work");
        EN.put("本地队列", "Local queue");
        EN.put("upload_info 表不再写入；待上报的事件直接丢弃",
                "stops writes to the upload_info table; pending events are dropped");
        EN.put("上报出口", "Reporting endpoint");
        EN.put("拦截 uefsr / osfsr.lenovomm.com 与 gr.lenovomm.com/reaper/；同域其他接口不受影响",
                "blocks uefsr / osfsr.lenovomm.com and gr.lenovomm.com/reaper/; other paths on the same domains still work");
        EN.put("设备标识与已装应用", "Device IDs and installed apps");
        EN.put("IMEI / MAC / 序列号 / Android ID 与已装应用列表返回空或固定值（只对本应用）",
                "IMEI / MAC / serial / Android ID and the installed-app list return empty or fixed values (this app only)");
        EN.put("使用记录", "Usage history");
        EN.put("本组件的应用使用统计查询返回空；系统「使用时长」显示不受影响",
                "usage-stat queries inside this component return empty; the system usage screen is unaffected");
        EN.put("拦截体验计划的采集与上报；系统设置里的体验计划开关照常。",
                "Blocks experience-program collection and reporting; the system switch still works.");
        EN.put("拦截内嵌 Reaper 的 trackEvent 系列；本地日志照常",
                "blocks the bundled Reaper trackEvent series; local logs still work");
        EN.put("阻止 content://my.xlog/xlog 的写入；其他组件写不进事件库",
                "blocks writes to content://my.xlog/xlog; other components cannot enqueue events");
        EN.put("拦截 osfsr.lenovomm.com 与 gr.lenovomm.com/reaper/",
                "blocks osfsr.lenovomm.com and gr.lenovomm.com/reaper/");
        EN.put("使用行为采集", "Usage collection");
        EN.put("停用 UsageCollectorService 的采集入口；系统「使用时长」类统计会缺数据（默认关闭）",
                "stops the UsageCollectorService entry points; system usage-time stats lose data (off by default)");
        EN.put("拦截使用行为的采集与上报；采集入口另需单独打开。",
                "Blocks usage collection and reporting; the collection switch is separate.");
        EN.put("标识上报", "Identifier reporting");
        EN.put("只拦 /zui/v1/imeimapping 这一条 IMEI / OAID 上报；同域其他接口照常",
                "blocks only the /zui/v1/imeimapping IMEI / OAID upload; other paths on that host still work");
        EN.put("跨应用取标识", "Cross-app ID lookup");
        EN.put("Binder 返回的 OAID 置空；调用方可能反复请求或报错（默认关闭）",
                "returns an empty OAID over Binder; callers may retry or fail (off by default)");
        EN.put("拦截 IMEI / OAID 映射上报；标识查询另需单独打开。",
                "Blocks IMEI / OAID mapping uploads; the ID lookup switch is separate.");
    }
}
