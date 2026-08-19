# 部署指南：个人支付宝收款 + XBoard 自动确认订单

这份文档面向"想把这套方案完整部署一遍"的人，记录了实际用到的全部文件、在 XBoard 服务器上做过的每一步配置，以及踩过的坑。跟 [README.md](README.md)（面向普通用户，只讲怎么装 App）不同，这份是面向"部署者/开发者"的操作手册。

## 整体架构

```text
支付宝个人账户（商家自己的账号）
        │ 收到转账后，支付宝 App 推送系统通知："成功收款 X.XX 元"
        ▼
PersonalAlipay Android App（跑在商家自己的手机上）
        │ NotificationListenerService 读取通知 → PaymentParser 解析金额（分）
        │ 生成 event_id（SHA-256）→ 先存本地 Room 数据库（PENDING）
        │ WorkManager 触发上传：HMAC-SHA256 签名 → HTTPS POST
        ▼
https://你的域名/api/v1/personal-alipay/notify   ← XBoard 服务器上的 PersonalAlipay 插件
        │ 校验签名 → 按金额匹配到唯一的待支付订单
        │ 调用 XBoard 核心 OrderService::paid()（和官方支付网关走同一套确认逻辑）
        ▼
订单标记为已支付，用户的订阅/套餐自动开通
```

下单时的另一条路径：用户在 XBoard 前台选择「个人支付宝转账」支付方式 → 插件在应付金额基础上随机加 1~99 分生成一个当前唯一的"尾款金额" → 跳转到插件自带的收款页，展示二维码 + 精确金额，用户扫码转账。

## 本仓库包含哪些文件

```text
app/                                    Android App 源码（见 README.md）
xboard-plugin/PersonalAlipay/           XBoard 支付插件源码
├── config.json                         插件元信息（名称/代码/版本）
├── Plugin.php                          支付网关主类：注册支付方式、生成尾款金额、跳转收款页
├── Controllers/PersonalAlipayController.php
│                                        实现 notify / ping / checkout / status / qrcode 五个 HTTP 接口
├── routes/api.php                      固定路径路由（与 App 里写死的 URL 完全对应）
├── database/migrations/                自建的 personal_alipay_charges 表（记录每笔订单的尾款金额）
├── assets/qrcode.jpg                   收款码图片（仓库里不包含，需要自己放，见下文）
└── README.md                           插件自己的安装说明（更技术向）
```

## 前提条件

- 一台已经跑起来的 XBoard（本方案基于 [cedar2025/xboard](https://github.com/cedar2025/Xboard) 的 Docker 部署版本，PHP 8.2 + Laravel + Octane，插件系统支持自定义路由）。
- 一个已经解析到该服务器的域名，并且能用 **HTTPS** 正常访问（用 Cloudflare 之类的 CDN 代理即可免去自己申请证书；也可以自己配 Caddy/nginx + Let's Encrypt）。**不要用服务器裸 IP** —— 原因见下文"重要坑"。
- 一台常年在线、登录着商家个人支付宝账号的 Android 手机。

## 第一步：部署 XBoard 插件

以 Docker 部署（插件目录挂载在宿主机 `/opt/xboard/plugins`）为例：

1. 把 `xboard-plugin/PersonalAlipay/` 整个目录复制到宿主机的 `/opt/xboard/plugins/PersonalAlipay/`（保持目录结构不变）。
2. 把商家自己的支付宝个人收款码图片放到 `/opt/xboard/plugins/PersonalAlipay/assets/qrcode.jpg`（这一步必须自己做，仓库里没有这张图，因为它是私人收款码）。
3. 安装并启用插件。优先在 XBoard 管理后台的"插件管理"页面点安装/启用；如果后台没有这个入口，也可以直接在容器里跑：
   ```bash
   docker exec <xboard容器名> php artisan tinker --execute='
     $pm = app(\App\Services\Plugin\PluginManager::class);
     $pm->install("personal_alipay");
     $pm->enable("personal_alipay");
   '
   ```
   这一步会自动跑插件自带的数据库迁移，建出 `personal_alipay_charges` 表。
4. 验证插件路由已经生效（返回 `{"success":true}` 说明正常）：
   ```bash
   curl -X POST https://你的域名/api/v1/personal-alipay/ping
   ```
   如果改动了插件文件但接口没反应，通常是 Octane worker 还在用旧代码，跑一下：
   ```bash
   docker exec <xboard容器名> php artisan octane:reload
   ```

## 第二步：在 XBoard 后台配置支付方式

后台 → 支付方式 → 添加支付方式 → 选择「个人支付宝转账」，填写：

| 字段 | 填什么 |
| --- | --- |
| Webhook Secret | 自己起一串随机字符串，等下要和手机 App 里填的完全一致 |
| 个人收款码图片地址 | 如果第一步放好了 `assets/qrcode.jpg`，直接填 `https://你的域名/api/v1/personal-alipay/qrcode.jpg`；否则填任意图床链接 |
| 尾款随机范围（分） | 默认 99，一般不用改 |

保存。

## 第三步：构建并安装 Android APK

- 仓库里已经带了 GitHub Actions 工作流（`.github/workflows/android.yml`），push 到 GitHub 后，Actions 会自动跑 `./gradlew test` + `./gradlew assembleDebug`，在 Artifacts 里下载 `PersonalAlipay-debug-apk`。
- 也可以本地 `./gradlew assembleDebug`（需要 JDK 17 + Android SDK，`compileSdk 34`）。

安装到手机后，打开 App，填：

- **服务器地址**：`https://你的域名`（App 会自动在后面拼接 `/api/v1/personal-alipay/notify` 和 `/ping`，正好对应插件的固定路由，不需要额外配置）
- **Webhook Secret**：和第二步后台填的完全一致
- 保存设置 → 开启通知访问权限 → 点"测试服务器"确认能连通

## ⚠️ 重要坑：一定要用真实域名访问 XBoard，别用裸 IP

XBoard 生成"网关地址""支付跳转链接"这些 URL 时，用的是**当前这次请求实际访问时用的域名/IP**（`url()`、`source_base_url()` 都是这个逻辑），不是写死的固定配置。如果你通过服务器裸 IP（比如 `http://1.2.3.4`）访问后台或下单，生成出来的所有链接也会是这个 IP —— 手机 App 因为安全策略会直接拒绝明文 HTTP 连接，浏览器也可能因为裸 IP 没有对应证书而连接失败或 403。

需要检查两个地方，两个都要改成正确的 HTTPS 域名：

1. `.env` 里的 `APP_URL`
2. 数据库里单独存的一份（`v2_settings` 表的 `app_url` / `subscribe_url` 两条记录）——这是本方案部署过程中实际踩到的坑，两处不同步，改了 `.env` 但后台显示的网关地址还是旧的 IP：
   ```bash
   docker exec <xboard容器名> php artisan tinker --execute='
     DB::table("v2_settings")->where("name","app_url")->update(["value"=>"https://你的域名"]);
     DB::table("v2_settings")->where("name","subscribe_url")->update(["value"=>"https://你的域名"]);
   '
   docker exec <xboard容器名> php artisan cache:clear
   docker exec <xboard容器名> php artisan octane:reload
   ```

改完之后，**以后访问后台和站点都只用 `https://你的域名`**，不要再用裸 IP。

## 第四步：真机测试

1. 后台下一笔小额（比如几毛钱级别）测试订单，选择「个人支付宝转账」，确认能正常打开收款页（二维码 + 精确金额 + 订单号）。
2. 用另一个账号按页面上显示的精确金额转账给商家的支付宝。
3. 观察手机 App 首页：最后支付宝通知时间、检测到的金额、上传状态是否正常更新为"成功"。
4. 回到 XBoard 后台确认订单状态变成已支付、用户套餐已开通。
5. 通过后再测试真实场景下的正常价位订单。

## 需要 XBoard 后端提供 / 已经内置的接口一览

| 路径 | 方法 | 说明 |
| --- | --- | --- |
| `/api/v1/personal-alipay/notify` | POST | App 上传到账事件，HMAC 签名校验，按金额匹配订单并确认支付 |
| `/api/v1/personal-alipay/ping` | POST | App"测试服务器"按钮用的连通性检查 |
| `/api/v1/personal-alipay/checkout/{trade_no}` | GET | 用户下单后跳转的收款页（二维码 + 金额） |
| `/api/v1/personal-alipay/status/{trade_no}` | GET | 收款页轮询订单支付状态 |
| `/api/v1/personal-alipay/qrcode.jpg` | GET | 自托管的收款码图片（可选，见第一步） |

这五个接口全部由 `xboard-plugin/PersonalAlipay/` 提供，不需要对 XBoard 核心代码做任何修改。
