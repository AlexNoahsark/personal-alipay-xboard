# PersonalAlipay 插件

个人支付宝收款码支付方式：向用户展示商家的个人支付宝收款码和一个精确到分的应付金额，商家手机上运行配套的 PersonalAlipay Android App（通过官方 NotificationListenerService 监听支付宝"收款到账"通知），检测到到账后自动调用本插件的 Webhook 确认订单。

## 安装

1. 将本目录整体复制到 XBoard 的 `plugins/PersonalAlipay`（Docker 部署时通常是宿主机的 `/opt/xboard/plugins/PersonalAlipay`，需要挂载到容器的 `/www/plugins`）。
2. 把您自己的支付宝个人收款码图片放到 `plugins/PersonalAlipay/assets/qrcode.jpg`（本仓库不包含这个文件，因为它是您的个人收款码，不应该提交到公开仓库）。也可以不放这个文件，改用第 3 步的图床链接方式。
3. 登录 XBoard 管理后台 → 插件管理，找到「PersonalAlipay」→ 安装 → 启用。
   - 如果后台没有直接的"安装/启用"入口，也可以通过 `php artisan tinker` 手动执行：
     ```php
     $pm = app(\App\Services\Plugin\PluginManager::class);
     $pm->install('personal_alipay');
     $pm->enable('personal_alipay');
     ```
4. 管理后台 → 支付方式 → 添加支付方式 → 选择「个人支付宝转账」，填写：
   - **Webhook Secret**：自定义一串随机字符串，需要和手机 App「设置」页填写的完全一致。
   - **个人收款码图片地址**：
     - 方式一（推荐，无需额外图床）：如果第 2 步已经放好了 `assets/qrcode.jpg`，直接填 `https://你的域名/api/v1/personal-alipay/qrcode.jpg`；
     - 方式二：填任意图床或站点素材库里的图片直链。
   - **尾款随机范围（分）**：默认 99，一般无需修改。
5. 保存后即可在用户下单时选择「个人支付宝转账」支付方式。

## ⚠️ 重要：站点必须已经配置好正确的 HTTPS 域名

XBoard 生成网关地址、支付跳转链接时，用的是**当前这次请求实际访问的域名**（而不是固定写死的配置），所以：

- 请务必通过您真实的 HTTPS 域名访问 XBoard 后台和站点，**不要用服务器裸 IP** 访问，否则生成的收款跳转链接会是 `http://IP/...`，App 端因安全策略会拒绝明文连接，浏览器也可能因为没有对应的证书而报 403/连接失败。
- 除了 `.env` 里的 `APP_URL`，XBoard 数据库里还单独存了一份 `app_url` / `subscribe_url`（`v2_settings` 表），这两处都要改成正确的 HTTPS 域名，改完记得清缓存并重载：
  ```bash
  docker exec <xboard容器名> php artisan tinker --execute='DB::table("v2_settings")->where("name","app_url")->update(["value"=>"https://你的域名"]); DB::table("v2_settings")->where("name","subscribe_url")->update(["value"=>"https://你的域名"]);'
  docker exec <xboard容器名> php artisan cache:clear
  docker exec <xboard容器名> php artisan octane:reload
  ```
- 域名可以直接放在 Cloudflare 等提供免费边缘 HTTPS 的 CDN 后面（橙色云朵/proxied 开启），不需要在服务器上单独申请证书；只要域名能正常用 `https://` 访问站点即可。

## 工作原理

1. 用户下单并选择本支付方式时，`Plugin::pay()` 在应付金额基础上随机追加 1~N 分，生成一个当前唯一的"尾款金额"，并跳转到插件自带的收款页（二维码 + 金额 + 订单号）。
2. 商家的支付宝收到转账后，手机上的 PersonalAlipay App 读取到账通知，解析出金额（分），计算 HMAC-SHA256 签名后 POST 到 `/api/v1/personal-alipay/notify`。
3. 插件校验签名，按金额匹配到对应的待支付订单，调用 `OrderService::paid()` 自动确认订单（与官方支付网关走相同的确认流程）。
4. 收款页通过轮询 `/api/v1/personal-alipay/status/{trade_no}` 自动感知订单状态变化。

## 安全说明

- `/api/v1/personal-alipay/notify` 必须携带正确的 `X-Signature`（HMAC-SHA256，密钥为上面配置的 Webhook Secret）才会被处理，签名不匹配一律拒绝。
- 同一个 `event_id` 只会被确认一次（幂等），重复上传会直接返回 `duplicate: true`。
- 金额未匹配到任何待支付订单时（例如收到与订单无关的个人转账），会原样返回成功，避免 App 端无意义地无限重试。
