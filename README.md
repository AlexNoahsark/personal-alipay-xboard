# 个人支付宝监听（PersonalAlipay）

监听个人支付宝「收款到账」系统通知，解析金额，并通过带签名的 HTTPS 请求安全上传到你自己的 XBoard 服务器。

**只使用 Android 官方 `NotificationListenerService`**：不抓包、不 Hook、不 Root、不使用 AccessibilityService、不登录支付宝、不读取支付宝内部数据、不模拟任何操作。

> 本仓库同时包含配套的 XBoard 支付插件（`xboard-plugin/PersonalAlipay/`）。如果你要从零完整部署这套方案（服务器插件 + 手机 App），请看 **[DEPLOYMENT.md](DEPLOYMENT.md)**——里面记录了完整的服务器端配置步骤和实际踩过的坑。这份 README 只讲手机 App 本身。

## 项目结构

```text
app/src/main/java/com/xboard/personalalipay/
├── MainActivity.kt                    设置页 + 状态页
├── EventDetailActivity.kt             单条通知详情（调试用）
├── notification/
│   └── AlipayNotificationService.kt   监听支付宝通知，解析并保存
├── payment/
│   ├── PaymentParser.kt               金额解析（纯 Kotlin，可单测）
│   ├── PaymentEvent.kt                事件数据模型 / 状态枚举
├── network/
│   ├── ApiClient.kt                   HTTP 上传 / 测试连接
│   └── SignatureUtil.kt               HMAC-SHA256 签名 + SHA-256（可单测）
├── storage/
│   ├── PaymentEventEntity.kt          Room 实体
│   ├── PaymentEventDao.kt             Room DAO
│   ├── PaymentDatabase.kt             Room 数据库
│   └── SettingsRepository.kt          DataStore 设置存储
├── worker/
│   └── UploadPaymentWorker.kt         WorkManager 后台重试上传
└── ui/
    └── PaymentEventAdapter.kt         最近通知列表
```

## 工作原理

```text
支付宝产生「收款到账」系统通知
        ↓
AlipayNotificationService 读取通知文本（标题/正文/大文本/ticker）
        ↓
PaymentParser 解析金额（分，Long，禁止 Float/Double）
        ↓
生成稳定 event_id（SHA-256）
        ↓
先写入本地 Room 数据库（状态 PENDING）  ← 无论网络是否可用都不会丢失
        ↓
WorkManager 触发 UploadPaymentWorker
        ↓
HMAC-SHA256 签名 → POST /api/v1/personal-alipay/notify
        ↓
服务器返回 success → 本地标记 SUCCESS
服务器不可达 / 5xx → 保持 PENDING，WorkManager 指数退避自动重试
```

## 一、通过 GitHub Actions 构建 APK（无需本地 Android 环境）

本仓库已包含 [`.github/workflows/android.yml`](.github/workflows/android.yml)，也包含完整的 Gradle Wrapper（`gradlew` / `gradlew.bat` / `gradle/wrapper/*`），clone 后任何机器都能直接构建，不需要预先安装 Gradle。

```text
Push 代码到 GitHub
   ↓
Actions 标签页 → Android Build 工作流自动运行
   ↓
运行 ./gradlew test（单元测试）
   ↓
运行 ./gradlew assembleDebug（生成 Debug APK）
   ↓
Artifacts 区域下载 "PersonalAlipay-debug-apk"
```

具体步骤：

1. 在 GitHub 上创建一个新仓库，把本项目代码推送上去。
2. 打开仓库的 **Actions** 标签页，会看到 `Android Build` 工作流自动运行（push 时触发）。
3. 等待运行完成（通常几分钟）。
4. 点开这次运行，在下方 **Artifacts** 区域下载 `PersonalAlipay-debug-apk`，解压得到 `app-debug.apk`。

## 二、手机安装

1. 把下载的 `app-debug.apk` 传到手机上（微信传输、USB、云盘皆可）。
2. 在手机上点击 APK 安装（首次安装需要允许"安装未知来源应用"）。
3. 打开「个人支付宝监听」App。
4. 在**服务器地址**中填写你的 XBoard 服务器地址（必须以 `https://` 开头，例如 `https://your-domain.com`）。
5. 在**Webhook Secret**中填写与服务器约定好的密钥（用于签名校验，App 不会上传或显示这个密钥本身）。
6. 点击**保存设置**。
7. 在**通知监听权限**区域，如果显示"❌ 未开启"，点击**打开通知访问权限**，在系统设置里找到「个人支付宝监听」并开启。
8. 返回 App，确认显示"✅ 已开启"。
9. 确保支付宝本身没有关闭收款到账的通知提醒（支付宝 App 内 设置 → 消息通知 → 保持默认开启即可）。

## 三、真机测试

**强烈建议先用小额测试，不要直接用大额收款验证。**

1. 请朋友或用另一个账号，给你的支付宝转账 **0.01 元**，观察：
   - App 首页「最后支付宝通知」是否更新为收到通知的时间；
   - 「最后检测到账」是否显示 `¥0.01`；
   - 「最后上传」是否显示"成功"；
   - 「最近通知记录」列表中是否出现这条 0.01 元记录，点击可查看 `raw_text` / `event_id`，用于核对支付宝通知文案是否被正确解析。
2. 确认无误后，再测试 **0.02 元**，确认两条记录的 `event_id` 不同、金额分别正确。
3. 如果解析失败（金额未被识别），点开对应通知详情，把 `raw_text` 中显示的原始通知文本反馈出来，用于调整 `PaymentParser.kt` 中的关键词规则。
4. 也可以先点击首页的**测试服务器**按钮，确认 App 能连通你的 XBoard 服务器（这个请求不会被当作一笔到账，只用于连通性测试）。

## 四、需要 XBoard 后端提供的接口

### 1. 接收到账事件（必须）

```text
POST {SERVER_URL}/api/v1/personal-alipay/notify
Content-Type: application/json
X-Timestamp: <unix 秒级时间戳，与请求体 timestamp 字段相同>
X-Signature: <HMAC-SHA256 签名，见下方签名算法，小写十六进制>

{
  "amount": 2007,
  "timestamp": 1787032800,
  "event_id": "…64 位十六进制 SHA-256…",
  "raw_text": "支付宝成功收款20.07元"
}
```

- `amount` 单位为**分**（整数）。
- 服务器应使用与客户端相同的算法（见下）验证 `X-Signature`，防止请求被伪造。
- 服务器应对 `event_id` 做幂等处理：同一个 `event_id` 只应确认一次收款，重复请求应直接返回成功（可加 `duplicate: true` 标记）。

成功响应：

```json
{ "success": true }
```

或（幂等重复请求）：

```json
{ "success": true, "duplicate": true }
```

App 端处理规则：

- HTTP 2xx 且 `success: true`（含 `duplicate: true`）→ 本地标记为 `SUCCESS`，不再重试。
- HTTP `500/502/503/504`、网络错误、超时 → 保持 `PENDING`，由 WorkManager 指数退避自动重试。
- 其他非 2xx 响应 → 同样保持 `PENDING` 并重试（本地事件已持久化，重试是安全的）。

### 2. 签名算法（服务器需要实现同样的校验逻辑）

```text
payload = amount + "\n" + timestamp + "\n" + event_id
signature = lowercase_hex(HMAC_SHA256(payload, WEBHOOK_SECRET))
```

`amount` / `timestamp` 均以其十进制字符串形式参与拼接（不含引号）。服务器用同一个 `WEBHOOK_SECRET` 计算签名并与请求头 `X-Signature` 比较，不一致则拒绝请求。

### 3. 连通性测试接口（可选）

```text
POST {SERVER_URL}/api/v1/personal-alipay/ping
```

用于首页「测试服务器」按钮。如果服务器暂未实现该接口，App 会自动退化为仅测试 `SERVER_URL` 是否可以建立 HTTPS 连接（不会被当作支付事件处理）。

## 五、安全设计要点

- Webhook Secret 只保存在手机本地的 DataStore 私有文件中，从不打印到日志、从不上传。
- Release 构建通过 `res/xml/network_security_config.xml` 默认**禁止明文 HTTP**，只有 Debug 构建允许连接本地测试服务器（`src/debug/res/xml/network_security_config.xml`）。
- 不保存 XBoard 管理员 Token 或用户密码；不登录支付宝；不使用 Cookie；不读取支付宝任何内部数据。
- 金额全程以「分」为单位的 `Long` 整数处理，不使用 `Float` / `Double`，避免浮点误差。
- 事件先落库（Room，`PENDING` 状态）再尝试上传，网络失败/App 被杀/手机重启都不会丢失待上传事件；WorkManager 会在网络恢复、App 或系统重启后继续处理。

## 六、本地构建（如果你本地有 Android SDK / Android Studio）

```bash
./gradlew test
./gradlew assembleDebug
```

APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`

## 七、MVP 范围说明

第一版刻意保持简单，**不包含**：微信、商户管理、多账号、支付宝登录、二维码生成、复杂后台管理、广告、Analytics、Firebase、自动更新等。目标只有一个：可靠监听支付宝个人收款通知 → 解析金额 → 安全通知 XBoard。
