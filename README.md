# AdSkipPro

安卓开屏广告自动跳过。无障碍服务实现，无 root、无第三方 SDK。

这个仓库同时是客户端的**更新源**，两个文件都直接控制线上行为，改完即生效：

| 文件 | 作用 | 客户端行为 |
|---|---|---|
| `version.json` | 版本公告 | 每次启动静默比对，有新版本弹窗提示 |
| `rules.json` | 跳过规则包 | 每次启动静默比对 `version`，不同就下载覆盖 |

两个地址在代码里写死，用户不可修改：

```
https://raw.githubusercontent.com/MAGMA0706/AdSkipPro/main/version.json
https://raw.githubusercontent.com/MAGMA0706/AdSkipPro/main/rules.json
```

## 发版

1. 改 `version.json`：`version` 写新版本号（如 `2.3`），`notes` 写更新说明，`url` 填下载地址。
2. 把 APK 传到 Releases 页面，`url` 指向该 Release 即可。
3. 已装旧版的用户下次打开 App 会收到提示。

## 改规则

直接编辑 `rules.json`：

- 顶部的 `version` 改成新的日期（如 `2026.12.20`），客户端据此判断要不要更新。
- `apps` 数组每项：`pkg` 包名、`name` 显示名、`rules` 规则列表。
- 规则类型：`EXACT` 精确、`CONTAINS` 包含、`REGEX` 正则、`ID` 控件 id、`COUNTDOWN` 倒计时角标。

改完提交即可，用户下次启动自动生效，**不用发新版 APK**。
