感谢您使用 HyperPGuard。

这一版修两处拦截问题，并把主页一句容易误解的提示挪了位置。签名与 2.1.0 相同，可直接覆盖安装。

## 修复

- **电信自动注册短信漏拦**（[#32](https://github.com/vivibibi30/hyperpguard/issues/32)）：`SmsManager.sendDataMessage` 原先只挂了五参数重载，而注册组件用的是带 `deliveryIntent` 的六参数版本，`getDeclaredMethod` 精确匹配后直接 `hook miss`。现在两种重载都挂，老 ROM 不受影响。
- **网络层拒绝可能被框架吞掉**（[#31](https://github.com/vivibibi30/hyperpguard/pull/31)，[@KANGKKKKKKK](https://github.com/KANGKKKKKKK)）：先前在调用前抛出异常来拒绝请求，libxposed 的默认异常处理可能丢掉该异常并继续执行原请求。现在五处网络 hook 注册都设为 `PASSTHROUGH`。同时 IPv6 判定改用只接受数字字面量的解析器，避免去查 `InetAddress` 时被自己拦截、误判本机地址。

## 界面

- **主页提示挪位置**（[#34](https://github.com/vivibibi30/hyperpguard/issues/34)，[@wmingvip-hub](https://github.com/wmingvip-hub)）：主页那句「开关打开 = 拦截该行为」与「记录未命中访问」「开关热重载」这两个功能开关语义冲突。现在这句挪到「组件拦截」页标题下——那一页的开关确实都是「开 = 拦截、关 = 放行」。

## 其它

- 自动化：CI 增加隐私扫描（扫已跟踪文件里的本机路径 / 凭据 / 私有标识），PR 构建改用一次性密钥，`actions/checkout` 升到 7
- 网络层新增 668 项断言，随构建一起跑

全部提交：https://github.com/vivibibi30/hyperpguard/compare/v2.1.0...v2.1.1
