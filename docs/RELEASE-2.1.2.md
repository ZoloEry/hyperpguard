感谢您使用 HyperPGuard。

这一版把日志页收拾干净了，另外在没有 root 授权时不再把一段异常甩到界面上。签名与 2.1.1 相同，可直接覆盖安装。

## 修复

- **没有 root 授权时的提示**：su 被拒（KernelSU / Magisk 里没允许）时，原先会直接把 `java.io.IOException: ... error=13` 抛到界面上。现在统一提示「没有 root 授权：请在 KernelSU / Magisk 里允许 HyperPGuard 后重试」，自检只提示一次并跳过需要 root 的部分，日志页标题也不再显示误导的「1 行」。

## 日志

- **只显示本模块自己的输出**：原先用 `grep` 在全量缓冲里匹配 `HyperPGuard: ` 与 `blocked by HyperPGuard`，后者会把目标应用 catch 到拦截异常后自己打印的行（tag 是对方的，例如 `E/RMonitor_upload`）一并收进来。现在按 tag 精确过滤，日志页和分享出去的内容都只有模块自己的记录。
- **移除设置页的「清理日志缓冲」**：logcat 没有按 tag 清理的能力，这个按钮实际清的是整个系统缓冲，包括其他应用的日志。模块本身不落盘，日志只存在于系统缓冲中（亮屏使用约几分钟滚动一次），删掉这个按钮比留着解释更省事。

## 界面

- 组件拦截页的提示挪到标题下，去掉多余的「通用」标签
- 主页与设置页标题下补 22dp 留白，三个页面首个卡片顶端对齐

## 其它

- 日志读取去掉 `grep` 管道，改由 logcat 侧按 tag 过滤，并滤掉 `--------- beginning of main` 这类缓冲标题行

全部提交：https://github.com/vivibibi30/hyperpguard/compare/v2.1.1...v2.1.2
